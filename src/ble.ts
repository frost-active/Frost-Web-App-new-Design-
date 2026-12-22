import { DEVICE_MESSAGES, DeviceReplyError } from './deviceMessages';

export const DEFAULT_DEVICE_NAME = 'ESP32_RTC';
export const DEVICE_NAME_PREFIXES = ['FROST', 'ESP32_RTC'] as const;
// This is the characteristic UUID used by the ESP32 firmware.
export const CHAR_UUID = '4af12345-6789-abcd-ef12-3456789abcde';
// The Python client discovers the service implicitly. Web Bluetooth needs its
// actual service UUID explicitly to grant access to the characteristic.
export const SERVICE_UUID = (import.meta.env?.VITE_FROST_SERVICE_UUID || '').trim().toLowerCase();

export const JSON_CHUNK_SIZE = 40;
export const WRITE_DELAY_MS = 80;
export const STATUS_DELAY_MS = 150;

/** How long pairing may take: the system may show a request the user has to accept. */
export const PAIRING_TIMEOUT_MS = 45000;
const PAIRING_POLL_MS = 500;
const PAIRING_RESEND_MS = 4000;
/** Aura applies a new configuration in the background and may wait up to 10 s for its main loop. */
export const APPLY_TIMEOUT_MS = 15000;
const APPLY_POLL_MS = 250;
const BUSY_RETRIES = 3;
const BUSY_RETRY_MS = 400;

const NOT_ENCRYPTED = 'ERROR:NOT_ENCRYPTED';
const LINK_ENCRYPTED = 'OK:ENCRYPTED';

export const CMD_JSON_BEGIN = 'JSON_BEGIN';
export const CMD_JSON_CHUNK_PREFIX = 'JSON_CHUNK:';
export const CMD_JSON_END = 'JSON_END';
export const CMD_DEVICE_MAC_GET = 'MAC:GET';
export const CMD_OTA_INFO = 'OTA:INFO';

type BluetoothCharacteristic = {
  uuid: string;
  writeValueWithoutResponse(value: BufferSource): Promise<void>;
  readValue(): Promise<DataView>;
};

type BluetoothService = {
  uuid: string;
  getCharacteristics(): Promise<BluetoothCharacteristic[]>;
};

type BluetoothDevice = {
  id: string;
  name?: string;
  gatt?: {
    connected: boolean;
    connect(): Promise<BluetoothRemoteGATTServer>;
  };
  addEventListener(type: 'gattserverdisconnected', listener: () => void): void;
};

type BluetoothRemoteGATTServer = {
  connected: boolean;
  getPrimaryServices(): Promise<BluetoothService[]>;
};

type BluetoothNavigator = Navigator & {
  bluetooth?: {
    requestDevice(options: {
      filters?: Array<{ namePrefix: string }>;
      acceptAllDevices?: boolean;
      optionalServices?: string[];
    }): Promise<BluetoothDevice>;
  };
};

const sleep = (milliseconds: number) => new Promise((resolve) => setTimeout(resolve, milliseconds));

function textBytes(value: string): Uint8Array<ArrayBuffer> {
  const encoded = new TextEncoder().encode(value);
  const bytes = new Uint8Array<ArrayBuffer>(new ArrayBuffer(encoded.byteLength));
  bytes.set(encoded);
  return bytes;
}

function bytesText(value: DataView): string {
  return new TextDecoder('utf-8', { fatal: false }).decode(value).trim();
}

export class FrostBleClient {
  private characteristic: BluetoothCharacteristic | null = null;
  private server: BluetoothRemoteGATTServer | null = null;
  private queue: Promise<unknown> = Promise.resolve();
  /** Called when Aura asks to be paired, so the app can tell the user what is happening. */
  onPairing: (() => void) | null = null;

  constructor(private readonly device: BluetoothDevice) {}

  get name(): string {
    return this.device.name || DEFAULT_DEVICE_NAME;
  }

  get isConnected(): boolean {
    return this.server?.connected === true;
  }

  async connect(): Promise<void> {
    if (!this.device.gatt) throw new Error("This browser can't connect to Aura. Use Chrome or Edge.");
    this.server = await this.device.gatt.connect();
    try {
      const services = await this.server.getPrimaryServices();
      for (const service of services) {
        const characteristics = await service.getCharacteristics();
        const match = characteristics.find((candidate) => candidate.uuid.toLowerCase() === CHAR_UUID);
        if (match) {
          this.characteristic = match;
          break;
        }
      }
    } catch (error) {
      console.error('The FROST GATT service could not be read. Check VITE_FROST_SERVICE_UUID.', error);
      await this.disconnect();
      throw new Error("Aura was found, but the connection couldn't be completed. Try again.");
    }
    if (!this.characteristic) {
      console.error(`Characteristic ${CHAR_UUID} was not found on ${this.name}. Check the firmware UUID.`);
      await this.disconnect();
      throw new Error("This device doesn't look like a FROST Aura. Choose your Aura from the list.");
    }
  }

  async disconnect(): Promise<void> {
    this.characteristic = null;
    if (this.server?.connected) {
      const disconnect = (this.server as BluetoothRemoteGATTServer & { disconnect?: () => void }).disconnect;
      disconnect?.call(this.server);
    }
    this.server = null;
  }

  /** Runs one device exchange at a time: Aura has a single reply slot, so two overlapping commands would read each other's reply. */
  private exclusive<T>(exchange: () => Promise<T>): Promise<T> {
    const result = this.queue.then(exchange);
    this.queue = result.catch(() => undefined);
    return result;
  }

  private async write(command: string): Promise<void> {
    if (!this.isConnected || !this.characteristic) throw new Error(DEVICE_MESSAGES.notConnected);
    await this.characteristic.writeValueWithoutResponse(textBytes(command));
    await sleep(WRITE_DELAY_MS);
  }

  private async read(): Promise<string> {
    if (!this.isConnected || !this.characteristic) throw new Error(DEVICE_MESSAGES.notConnected);
    await sleep(STATUS_DELAY_MS);
    return bytesText(await this.characteristic.readValue());
  }

  /**
   * Sends a command and reads its reply. Aura refuses a command that changes something until the link is paired
   * (encrypted); it then asks the phone or computer to pair, so wait for that and send the refused command again.
   */
  private async ask(command: string): Promise<string> {
    await this.write(command);
    let status = await this.read();
    if (status === NOT_ENCRYPTED) status = await this.pairAndResend(command);
    for (let attempt = 0; attempt < BUSY_RETRIES && status === 'ERROR:BUSY'; attempt += 1) {
      await sleep(BUSY_RETRY_MS);
      await this.write(command);
      status = await this.read();
    }
    return status;
  }

  /** Resending is safe: Aura did not run the refused command, and each resend asks for pairing again. */
  private async pairAndResend(command: string): Promise<string> {
    this.onPairing?.();
    const deadline = Date.now() + PAIRING_TIMEOUT_MS;
    while (Date.now() < deadline) {
      const resendAt = Date.now() + PAIRING_RESEND_MS;
      while (Date.now() < resendAt) {
        await sleep(PAIRING_POLL_MS);
        try {
          if (await this.read() === LINK_ENCRYPTED) break;
        } catch (error) {
          if (!this.isConnected) throw error;   // a read may fail while the system is pairing; a lost link is final
        }
      }
      try {
        await this.write(command);
        const status = await this.read();
        if (status !== NOT_ENCRYPTED && status !== LINK_ENCRYPTED) return status;
      } catch (error) {
        if (!this.isConnected) throw error;
      }
    }
    throw new DeviceReplyError(NOT_ENCRYPTED);
  }

  async readStatus(): Promise<string> {
    return this.exclusive(() => this.read());
  }

  async sendAndRead(command: string): Promise<string> {
    return this.exclusive(() => this.ask(command));
  }

  async syncCurrentTime(now: Date = new Date()): Promise<string> {
    const pad = (value: number) => String(value).padStart(2, '0');
    const command = `SET ${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`;
    const status = await this.sendAndRead(command);
    if (status.startsWith('ERROR:')) throw new DeviceReplyError(status);
    return status;
  }

  async readMacAddress(): Promise<string> {
    const status = await this.sendAndRead(CMD_DEVICE_MAC_GET);
    const prefix = 'DEVICE_MAC:';
    if (!status.startsWith(prefix)) throw new DeviceReplyError(status, "Aura didn't share its details. Disconnect and connect again.");
    return status.slice(prefix.length).trim();
  }

  async otaInfo(): Promise<string> {
    return this.sendAndRead(CMD_OTA_INFO);
  }

  async sendJsonConfiguration(configuration: unknown): Promise<string> {
    return this.exclusive(async () => {
      const json = JSON.stringify(configuration);
      const beginStatus = await this.ask(CMD_JSON_BEGIN);
      if (beginStatus !== 'OK:JSON_BEGIN' && beginStatus !== 'OK') throw new DeviceReplyError(beginStatus);
      for (let start = 0; start < json.length; start += JSON_CHUNK_SIZE) {
        await this.write(`${CMD_JSON_CHUNK_PREFIX}${json.slice(start, start + JSON_CHUNK_SIZE)}`);
      }
      await this.write(CMD_JSON_END);
      return this.waitUntilApplied();
    });
  }

  /** Newer firmware first answers OK:JSON_QUEUED and reports the result once the configuration is really in use. */
  private async waitUntilApplied(): Promise<string> {
    const deadline = Date.now() + APPLY_TIMEOUT_MS;
    for (;;) {
      const status = await this.read();
      if (status === 'OK:JSON_APPLIED') return status;
      if (status.startsWith('ERROR:')) throw new DeviceReplyError(status);
      if (Date.now() >= deadline) throw new DeviceReplyError(status, DEVICE_MESSAGES.noAnswer);
      await sleep(APPLY_POLL_MS);
    }
  }
}

export async function requestFrostDevice(): Promise<FrostBleClient> {
  const bluetooth = (navigator as BluetoothNavigator).bluetooth;
  if (!bluetooth) throw new Error("This browser can't connect to Aura. Use Chrome or Edge on a computer or Android phone.");
  const device = await bluetooth.requestDevice({
    filters: DEVICE_NAME_PREFIXES.map((namePrefix) => ({ namePrefix })),
    ...(SERVICE_UUID ? { optionalServices: [SERVICE_UUID] } : {}),
  });
  const client = new FrostBleClient(device);
  await client.connect();
  return client;
}