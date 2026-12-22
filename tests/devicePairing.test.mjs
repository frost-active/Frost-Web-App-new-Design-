import assert from 'node:assert/strict';
import test from 'node:test';
import { CHAR_UUID, FrostBleClient } from '../src/ble.ts';
import { attentionMessage, parseActiveProblems, parseSoundsStatus, plainDeviceError, userMessage } from '../src/deviceMessages.ts';
import { readAttention, runBottleSetup, runSoundsUpload } from '../src/DeviceTasks.ts';

/** Follows main/bluetooth.cpp on Frost_Spiritual: one reply slot, async results wait until a command reply has been read. */
function fakeAura({ requirePairing = true, pairAfterReads = 2, queued = true, applyResult = 'OK:JSON_APPLIED', busy = 0 } = {}) {
  const aura = { log: [], json: '', encrypted: !requirePairing, slot: 'OK:CONNECTED', pending: [], unread: false, readsWhilePairing: 0, pairingAsked: 0 };
  const reply = (text) => { aura.slot = text; aura.unread = true; };
  const later = (text) => { if (aura.unread) aura.pending.push(text); else aura.slot = text; };
  let receiving = false;
  let busyLeft = busy;
  const run = (text) => {
    if (!aura.encrypted && !receiving && !['MAC:GET', 'OTA:INFO', 'ERRORS:GET'].includes(text)) {
      aura.pairingAsked += 1;
      return reply('ERROR:NOT_ENCRYPTED');
    }
    if (busyLeft > 0) { busyLeft -= 1; return reply('ERROR:BUSY'); }
    if (text === 'MAC:GET') return reply('DEVICE_MAC:AA:BB');
    if (text === 'JSON_BEGIN') { receiving = true; aura.json = ''; return reply('OK:JSON_BEGIN'); }
    if (text.startsWith('JSON_CHUNK:')) { aura.json += text.slice(11); return reply('OK:JSON_CHUNK'); }
    if (text === 'JSON_END') { receiving = false; if (!queued) return reply(applyResult); reply('OK:JSON_QUEUED'); return later(applyResult); }
    if (text.startsWith('SET ')) return reply('OK:TIME_SET');
    return reply('OK');
  };
  const characteristic = {
    uuid: CHAR_UUID,
    async writeValueWithoutResponse(value) { const text = new TextDecoder().decode(value); aura.log.push(text); run(text); },
    async readValue() {
      const text = aura.slot;
      aura.unread = false;
      if (aura.pending.length) aura.slot = aura.pending.shift();
      if (aura.pairingAsked && !aura.encrypted) {
        aura.readsWhilePairing += 1;
        if (aura.readsWhilePairing >= pairAfterReads) { aura.encrypted = true; later('OK:ENCRYPTED'); }
      }
      return new DataView(new TextEncoder().encode(text).buffer);
    },
  };
  const server = { connected: true, getPrimaryServices: async () => [{ uuid: 'x', getCharacteristics: async () => [characteristic] }] };
  aura.server = server;
  aura.device = { id: '1', name: 'FROST-AURA-0002', gatt: { connected: true, connect: async () => server }, addEventListener() {} };
  return aura;
}
const connect = async (aura) => { const client = new FrostBleClient(aura.device); await client.connect(); return client; };

test('a refused change waits for pairing and is sent again', async () => {
  const aura = fakeAura();
  const client = await connect(aura);
  let told = 0;
  client.onPairing = () => { told += 1; };
  assert.equal(await client.readMacAddress(), 'AA:BB');
  assert.equal(told, 0, 'reading does not need pairing');
  assert.equal(await client.syncCurrentTime(new Date(2026, 11, 22, 9, 5, 3)), 'OK:TIME_SET');
  assert.equal(told, 1);
  assert.deepEqual(aura.log, ['MAC:GET', 'SET 2026-12-22 09:05:03', 'SET 2026-12-22 09:05:03']);
});

test('habits count as sent only after Aura has applied them', async () => {
  const aura = fakeAura();
  const client = await connect(aura);
  const configuration = { reminders: { a: 'x'.repeat(90) } };
  assert.equal(await client.sendJsonConfiguration(configuration), 'OK:JSON_APPLIED');
  assert.deepEqual(JSON.parse(aura.json), configuration);
  assert.equal(aura.log.filter((line) => line === 'JSON_BEGIN').length, 2, 'refused once, then sent again');
});

test('older firmware without pairing and without the queued reply still works', async () => {
  const client = await connect(fakeAura({ requirePairing: false, queued: false }));
  assert.equal(await client.sendJsonConfiguration({ a: 1 }), 'OK:JSON_APPLIED');
});

test('habits Aura rejects give a plain message', async () => {
  const client = await connect(fakeAura({ requirePairing: false, applyResult: 'ERROR:JSON_PARSE_FAILED' }));
  await assert.rejects(client.sendJsonConfiguration({ a: 1 }), (error) => error.status === 'ERROR:JSON_PARSE_FAILED' && !/JSON|ERROR/.test(error.message));
});

test('a busy Aura is asked again, and overlapping commands keep their own replies', async () => {
  const client = await connect(fakeAura({ requirePairing: false, busy: 2 }));
  const [time, mac] = await Promise.all([client.syncCurrentTime(), client.readMacAddress()]);
  assert.equal(time, 'OK:TIME_SET');
  assert.equal(mac, 'AA:BB');
});

test('losing the link while pairing ends at once', async () => {
  const aura = fakeAura({ pairAfterReads: 1000 });
  const client = await connect(aura);
  setTimeout(() => { aura.server.connected = false; }, 900);
  await assert.rejects(client.syncCurrentTime(), /Connect your FROST Aura first/);
});

test('no device code ever reaches the user', () => {
  for (const status of ['ERROR:NOT_ENCRYPTED', 'ERROR:JSON_BEGIN_REQUIRED', 'ERROR:DEVICE_MAC', 'ERROR:SOMETHING_NEW', 'ERROR:VOLUME_SET']) {
    assert.doesNotMatch(plainDeviceError(status), /ERROR|_|JSON|BLE|GATT/);
  }
  const browserError = new DOMException('GATT operation failed for unknown reason.', 'NotSupportedError');
  assert.equal(userMessage(browserError, 'Try again.'), 'Try again.');
});

test('attention names the most important lasting problem only', async () => {
  assert.deepEqual(parseActiveProblems('OK:ERRORS:active=03,30;log=03@1766400000'), [3, 30]);
  assert.deepEqual(parseActiveProblems('OK:ERRORS:active=;log='), []);
  assert.deepEqual(parseActiveProblems('ERROR:UNKNOWN_COMMAND'), []);
  assert.match(attentionMessage([8, 3]), /^Aura needs attention\. The speaker/);
  assert.equal(attentionMessage([30, 36, 40]), null);
  assert.equal(await readAttention({ isConnected: true, sendAndRead: async () => 'ERROR:UNKNOWN_COMMAND' }), null);
});

/** Answers the start command and then the scripted replies; the last one repeats. */
function scripted(startCommand, startReply, statusCommand, replies) {
  let started = false;
  return {
    isConnected: true,
    async sendAndRead(text) {
      if (text === startCommand) { started = true; return startReply; }
      assert.equal(text, statusCommand);
      if (!started) return replies[0];
      return replies.length > 1 ? (replies.splice(0, 1), replies[0]) : replies[0];
    },
  };
}
const bottle = (state, values = 'empty=0.0,full=0.0,capacity=0', valid = 0) => `BOTTLE:state=${state},valid=${valid},${values}`;

test('the bottle is saved only when setup has finished', async () => {
  const steps = [];
  await runBottleSetup(scripted('BOTTLE:LEARN_START', 'OK:BOTTLE_LEARN_QUEUED', 'BOTTLE:STATUS', [bottle(0), bottle(0), bottle(1), bottle(1), bottle(3), bottle(6), bottle(8)]), (text) => steps.push(text), 1);
  assert.deepEqual(steps, ['Take your bottle off Aura.', 'Put your empty bottle on Aura.', 'Put the full bottle back on Aura.']);
});

test('a finish between two reads is recognised by the new values, a cancel is not', async () => {
  const old = 'empty=200.0,full=700.0,capacity=500';
  await runBottleSetup(scripted('BOTTLE:LEARN_START', 'OK', 'BOTTLE:STATUS', [bottle(0, old, 1), bottle(7, old, 1), bottle(0, 'empty=210.0,full=960.0,capacity=750', 1)]), () => {}, 1);
  await assert.rejects(runBottleSetup(scripted('BOTTLE:LEARN_START', 'OK', 'BOTTLE:STATUS', [bottle(0, old, 1), bottle(7, old, 1), bottle(0, old, 1)]), () => {}, 1), /didn't finish/);
  await assert.rejects(runBottleSetup(scripted('BOTTLE:LEARN_START', 'OK', 'BOTTLE:STATUS', [bottle(0), bottle(1), bottle(9)]), () => {}, 1), /cancelled/);
});

const ready = 'AUDIO_UPLOAD_READY mode=ap ssid=FROST_Audio_D94E pass=secret12 ip=192.168.4.1 port=80 token=abc';

test('new sounds: a refused file can be sent again, and saved files are counted', async () => {
  const seen = [];
  const saved = await runSoundsUpload(scripted('AUDIO:UPLOAD_START', 'AUDIO_UPLOAD_STARTED', 'AUDIO:UPLOAD_STATUS', [
    'AUDIO_UPLOAD_IDLE', 'AUDIO_UPLOAD_STOPPED', ready, 'AUDIO_UPLOAD_ERROR:BAD_NAME use 1000.mp3 .. 9999.mp3', 'AUDIO_UPLOAD_BUSY', 'AUDIO_UPLOAD_OK:1000.mp3 bytes=5', 'AUDIO_UPLOAD_STOPPING', 'AUDIO_UPLOAD_STOPPED',
  ]), (status) => seen.push(status.step), 1);
  assert.equal(saved, 1);
  assert.deepEqual(seen, ['preparing', 'ready', 'failed', 'saving', 'saved', 'finishing', 'finished']);
  assert.deepEqual(parseSoundsStatus(ready), { step: 'ready', network: 'FROST_Audio_D94E', password: 'secret12', address: 'http://192.168.4.1/' });
});

test('new sounds: a card Aura cannot read ends with the reason', async () => {
  await assert.rejects(runSoundsUpload(scripted('AUDIO:UPLOAD_START', 'AUDIO_UPLOAD_STARTED', 'AUDIO:UPLOAD_STATUS', ['x', 'AUDIO_UPLOAD_ERROR:SD_MOUNT']), () => {}, 1),
    /Couldn't save the sounds, please try again\. Aura could not read its SD card\./);
});
