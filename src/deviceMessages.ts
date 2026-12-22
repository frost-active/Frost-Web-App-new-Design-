/* Everything the app says about Aura, in plain words (FR-APP-02).
   The device answers with short codes such as "ERROR:BUSY"; none of those may reach the screen. */

export const DEVICE_MESSAGES = {
  connected: 'Successfully connected',
  habitsUpdated: 'Device updated for habits',
  bottleSaved: 'Bottle saved',
  soundsSaved: 'New sounds saved',
  needsAttention: 'Aura needs attention',
  pairing: 'Pairing with Aura… accept the request if your phone or computer shows one.',
  pairingFailed: "Aura isn't paired with this phone or computer yet. Open its Bluetooth settings, remove Aura if it is listed, pair it again, then try once more.",
  notConnected: 'Connect your FROST Aura first.',
  noAnswer: "Aura didn't answer in time. Keep it close and try again.",
} as const;

const STATUS_TEXT: Record<string, string> = {
  'ERROR:NOT_ENCRYPTED': DEVICE_MESSAGES.pairingFailed,
  'ERROR:BUSY': 'Aura is busy right now. Try again in a moment.',
  'ERROR:JSON_WORKER_BUSY': 'Aura is still saving your last changes. Try again in a moment.',
  'ERROR:JSON_PARSE_FAILED': "Aura couldn't use these habits. Check your habits and sync again.",
  'ERROR:SET time failed': "Aura's clock couldn't be set. Reconnect to try again.",
  'ERROR:RTC_READ_FAILED': "Aura's clock couldn't be read. Restart Aura and try again.",
  'ERROR:OTA_BUSY': 'Aura is already busy with an update.',
  'ERROR:OTA_NOT_ACTIVE': 'No update is running.',
  'ERROR:WIFI_FORMAT': 'Check the Wi-Fi name and password, then try again.',
  'ERROR:WIFI_SAVE': "Aura couldn't save the Wi-Fi details. Try again.",
  'ERROR:VOLUME_RANGE': 'Choose a volume between 0 and 30.',
  'ERROR:BOTTLE_LEARN_ALREADY_QUEUED': 'Bottle setup is already starting. Follow the steps on Aura.',
  'ERROR:UNKNOWN_COMMAND': "This Aura doesn't support that yet. Update Aura and try again.",
};

/** Plain words for a reply that means something went wrong. */
export function plainDeviceError(status: string): string {
  const code = status.trim();
  if (STATUS_TEXT[code]) return STATUS_TEXT[code];
  if (code.startsWith('ERROR:VOLUME')) return "Aura couldn't change the volume. Try again.";
  if (code.startsWith('ERROR:JSON') || code.startsWith('ERROR:EMPTY_JSON') || code.startsWith('ERROR:NO_JSON')) return "Aura couldn't save your habits. Try again.";
  if (code.startsWith('ERROR:STATS') || code.startsWith('ERROR:HISTORY')) return "Aura's history isn't ready yet. Try again in a moment.";
  return "Aura couldn't do that. Try again.";
}

/** An error reply from the device. `message` is safe to show; `status` keeps the original reply for the console. */
export class DeviceReplyError extends Error {
  constructor(readonly status: string, message: string = plainDeviceError(status)) {
    super(message);
    this.name = 'DeviceReplyError';
  }
}

/** The message of an error this app wrote itself; browser and network errors are technical, so those get `fallback`. */
export function userMessage(error: unknown, fallback: string): string {
  return error instanceof Error && (error.name === 'Error' || error.name === 'DeviceReplyError') && error.message ? error.message : fallback;
}

/* ---- "Aura needs attention" -------------------------------------------------------------------- */

/* Problems that last until someone acts. Passing notices ("Bottle moving") and developer-only codes are left out,
   as are 6 (time not set: connecting sets it) and 30 (no bottle yet: the Bottle card already asks for it). */
const PROBLEMS: Record<number, string> = {
  1: 'The scale is not working. Restart Aura; if it happens again, contact support.',
  2: 'The clock is not working. Restart Aura; if it happens again, contact support.',
  3: 'The speaker is not answering. Restart Aura; if it happens again, contact support.',
  4: 'Wi-Fi is not working. Restart Aura; if it happens again, contact support.',
  5: 'Bluetooth is not working properly. Restart Aura; if it happens again, contact support.',
  7: "The clock battery is empty. Replace Aura's coin cell.",
  8: 'The sound card cannot be read. Take the SD card out and put it back.',
  10: 'The dock sensor is blocked. Clean the small window on the dock.',
  11: 'Aura has a memory fault. Contact support.',
  13: 'The power supply is unsteady. Try another USB cable or charger.',
  15: 'The speaker is stuck. Restart Aura; if it happens again, contact support.',
  21: 'Aura keeps restarting. Update it, or contact support.',
  22: 'Aura is low on memory. It will restart by itself when idle.',
  24: 'Aura lost its settings. Sync your habits again.',
  26: "Aura can't save its history. If it happens again, contact support.",
  34: 'Something is on the dock. Clear it and put your bottle back.',
  35: 'The scale has drifted. Set up your bottle again.',
};

/** Active problem numbers from the reply to ERRORS:GET, for example "OK:ERRORS:active=03,30;log=…". */
export function parseActiveProblems(reply: string): number[] {
  const list = /^OK:ERRORS:active=([\d,]*)/.exec(reply.trim())?.[1];
  return list ? list.split(',').map(Number).filter((code) => code > 0) : [];
}

/** The attention message for the most important active problem, or null when there is nothing to do. */
export function attentionMessage(codes: number[]): string | null {
  const code = [...codes].sort((a, b) => a - b).find((candidate) => PROBLEMS[candidate]);
  return code === undefined ? null : `${DEVICE_MESSAGES.needsAttention}. ${PROBLEMS[code]}`;
}

/* ---- bottle setup -------------------------------------------------------------------------------- */

export type BottleReply = { state: number; valid: boolean; signature: string };

/** "BOTTLE:state=3,valid=1,empty=210.0,full=710.0,capacity=500" */
export function parseBottleReply(reply: string): BottleReply | null {
  const match = /^BOTTLE:state=(\d+),valid=([01]),(.*)$/.exec(reply.trim());
  return match ? { state: Number(match[1]), valid: match[2] === '1', signature: match[3] } : null;
}

export const BOTTLE_COMPLETE = 8;
export const BOTTLE_CANCELLED = 9;
export const BOTTLE_FAILED = 10;

/** What the user should do at each step of bottle setup. */
export function bottleStepText(state: number): string {
  switch (state) {
    case 1: return 'Take your bottle off Aura.';
    case 2: return 'Keep Aura clear for a moment…';
    case 3: return 'Put your empty bottle on Aura.';
    case 4: return 'Weighing the empty bottle. Keep it still…';
    case 5: return 'Take the bottle off and fill it.';
    case 6: return 'Put the full bottle back on Aura.';
    case 7: return 'Weighing the full bottle. Keep it still…';
    default: return 'Getting ready…';
  }
}

/* ---- new sounds ---------------------------------------------------------------------------------- */

export type SoundsStatus =
  | { step: 'idle' | 'preparing' | 'saving' | 'finishing' | 'finished' }
  | { step: 'ready'; network: string; password: string; address: string }
  | { step: 'saved'; file: string }
  /** closed: Aura has given up and closed its Wi-Fi; otherwise only this file was refused and the user can try another */
  | { step: 'failed'; message: string; closed: boolean };

const SOUND_PROBLEMS: Record<string, string> = {
  SD_MOUNT: 'Aura could not read its SD card.',
  WIFI_AP: 'Aura could not open its own Wi-Fi.',
  SERVER: 'Aura could not get ready to receive sounds.',
  OTA_BUSY: 'Aura is busy with an update.',
  BUSY: 'Aura is busy with something else.',
};
const FILE_PROBLEMS: Record<string, string> = {
  BAD_NAME: 'Name each file with a number from 1000.mp3 to 9999.mp3.',
  NOT_MP3: 'Only MP3 files work.',
  FILE_SIZE: 'The file is empty or too big.',
  INCOMPLETE: 'The file did not arrive completely.',
  SD_OPEN: 'Aura could not write to its SD card.',
  SD_WRITE: 'Aura could not write to its SD card.',
  SD_RENAME: 'Aura could not write to its SD card.',
};

export function parseSoundsStatus(reply: string): SoundsStatus {
  const text = reply.trim();
  if (text.startsWith('AUDIO_UPLOAD_READY')) {
    const field = (name: string) => new RegExp(`\\b${name}=(\\S+)`).exec(text)?.[1] ?? '';
    return { step: 'ready', network: field('ssid'), password: field('pass'), address: `http://${field('ip') || '192.168.4.1'}/` };
  }
  if (text.startsWith('AUDIO_UPLOAD_OK:')) return { step: 'saved', file: text.slice('AUDIO_UPLOAD_OK:'.length).split(' ')[0] };
  if (text.startsWith('AUDIO_UPLOAD_ERROR:')) {
    const code = text.slice('AUDIO_UPLOAD_ERROR:'.length).split(/[ :]/)[0];
    const reason = SOUND_PROBLEMS[code] ?? FILE_PROBLEMS[code];
    return { step: 'failed', message: `Couldn't save the sounds, please try again.${reason ? ` ${reason}` : ''}`, closed: code in SOUND_PROBLEMS };
  }
  if (text.startsWith('AUDIO_UPLOAD_STARTED')) return { step: 'preparing' };
  if (text.startsWith('AUDIO_UPLOAD_BUSY')) return { step: 'saving' };
  if (text.startsWith('AUDIO_UPLOAD_STOPPING')) return { step: 'finishing' };
  if (text.startsWith('AUDIO_UPLOAD_STOPPED')) return { step: 'finished' };
  return { step: 'idle' };
}
