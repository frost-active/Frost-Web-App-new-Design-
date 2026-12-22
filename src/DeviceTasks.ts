import {
  attentionMessage, BOTTLE_CANCELLED, BOTTLE_COMPLETE, BOTTLE_FAILED, bottleStepText, DEVICE_MESSAGES, DeviceReplyError,
  parseActiveProblems, parseBottleReply, parseSoundsStatus, type SoundsStatus,
} from './deviceMessages';

/** The part of FrostBleClient these tasks need. */
export type DeviceLink = { readonly isConnected: boolean; sendAndRead(command: string): Promise<string> };

const sleep = (milliseconds: number) => new Promise<void>((resolve) => { setTimeout(resolve, milliseconds); });

async function command(link: DeviceLink, text: string): Promise<string> {
  const status = await link.sendAndRead(text);
  if (status.startsWith('ERROR:')) throw new DeviceReplyError(status);
  return status;
}

/** Asks Aura for its active problems. Older firmware without this command counts as "nothing to report". */
export async function readAttention(link: DeviceLink): Promise<string | null> {
  return attentionMessage(parseActiveProblems(await link.sendAndRead('ERRORS:GET')));
}

/* Aura gives up on a step after 3 minutes and there are 4 steps to wait for. */
const BOTTLE_TIMEOUT_MS = 15 * 60 * 1000;

/**
 * Starts bottle setup and follows it to the end. Resolves only when Aura has really saved the bottle;
 * `onStep` gets the instruction to show for each step.
 */
export async function runBottleSetup(link: DeviceLink, onStep: (text: string) => void, pollMs = 1000): Promise<void> {
  const before = parseBottleReply(await link.sendAndRead('BOTTLE:STATUS'));
  await command(link, 'BOTTLE:LEARN_START');
  const deadline = Date.now() + BOTTLE_TIMEOUT_MS;
  let started = false;
  let idleReads = 0;
  let lastText = '';
  while (Date.now() < deadline) {
    await sleep(pollMs);
    if (!link.isConnected) throw new Error('Aura disconnected. Finish the steps on Aura, then connect again.');
    const reply = parseBottleReply(await link.sendAndRead('BOTTLE:STATUS'));
    if (!reply) continue;
    if (reply.state === BOTTLE_COMPLETE) return;
    if (reply.state === BOTTLE_CANCELLED) throw new Error('Bottle setup was cancelled. Your bottle was not changed.');
    if (reply.state === BOTTLE_FAILED) throw new Error("Bottle setup didn't finish. Place Aura on a level surface and try again.");
    if (reply.state === 0) {
      // Back to idle between two reads: the saved values tell whether it finished. Before it starts, allow a few reads.
      idleReads += 1;
      if (!started && idleReads < 5) continue;
      if (started && reply.valid && reply.signature !== before?.signature) return;
      throw new Error("Bottle setup didn't finish. Try again.");
    }
    started = true;
    const text = bottleStepText(reply.state);
    if (text !== lastText) { lastText = text; onStep(text); }
  }
  throw new Error("Bottle setup didn't finish. Try again.");
}

/**
 * Lets the user add sounds: Aura opens its own Wi-Fi and the files are sent on the page Aura serves there.
 * Reports every change, and resolves with the number of saved files once Aura has closed its Wi-Fi again.
 */
export async function runSoundsUpload(link: DeviceLink, onStatus: (status: SoundsStatus) => void, pollMs = 1500): Promise<number> {
  const first = parseSoundsStatus(await command(link, 'AUDIO:UPLOAD_START'));
  if (first.step === 'failed') throw new Error(first.message);
  onStatus({ step: 'preparing' });
  let last = '';
  let saved = 0;
  let begun = false;
  let idleReads = 0;
  for (;;) {
    await sleep(pollMs);
    if (!link.isConnected) throw new Error("Aura disconnected, so the app can't tell if the sounds were saved. Connect again to check.");
    const reply = await link.sendAndRead('AUDIO:UPLOAD_STATUS');
    const status = parseSoundsStatus(reply);
    if (status.step === 'idle' || (status.step === 'finished' && !begun)) {
      // Before Aura has begun, the status of an earlier upload may still be there.
      idleReads += 1;
      if (begun || idleReads >= 10) throw new Error("Couldn't save the sounds, please try again.");
      continue;
    }
    begun = true;
    if (reply === last) continue;
    last = reply;
    if (status.step === 'saved') saved += 1;
    onStatus(status);
    if (status.step === 'finished') return saved;
    if (status.step === 'failed' && status.closed) throw new Error(status.message);
  }
}

export const soundsSavedMessage = (saved: number): string =>
  saved > 0 ? DEVICE_MESSAGES.soundsSaved : 'No sounds were added.';
