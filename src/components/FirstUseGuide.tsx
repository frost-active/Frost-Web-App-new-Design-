import { useEffect, useRef, useState } from 'react';
import { TEMPLATES } from './configure/store';

/** The address printed as a QR code on the manual and the sticker. It always opens the guide, also for a returning user. */
export const GUIDE_PATH = '/start';

const doneKey = (uid: string) => `frost-guide-done:${uid}`;
const atGuidePath = () => window.location.pathname.replace(/\/+$/, '') === GUIDE_PATH;

export function shouldOfferGuide(uid: string, hasSyncedBefore: boolean): boolean {
  if (atGuidePath()) return true;
  if (hasSyncedBefore) return false;
  try { return window.localStorage.getItem(doneKey(uid)) !== '1'; } catch { return false; }
}

function rememberDone(uid: string): void {
  try { window.localStorage.setItem(doneKey(uid), '1'); } catch { /* storage is blocked: the guide shows again next time */ }
  if (atGuidePath()) window.history.replaceState({}, '', '/');
}

const HOW_IT_WORKS = [
  { title: 'Welcome to FROST Aura', body: 'Aura sits on your desk, holds your bottle and reminds you of the habits you choose. It already works on its own; this app makes it yours.' },
  { title: 'Answer with a sip', body: 'When a reminder appears, take a sip or tap Done in the app. Aura weighs your bottle each time you put it back and adds up what you drink.' },
  { title: 'Your day, your rules', body: 'Pick your habits and their times here, then send them to Aura. It keeps to your day even when your phone is away.' },
];
const CONNECT_STEP = HOW_IT_WORKS.length;
const HABITS_STEP = CONNECT_STEP + 1;
const LAST_STEP = HABITS_STEP + 1;

type Props = {
  uid: string;
  connected: boolean;
  onAddHabits: (names: string[]) => void;
  onDone: () => void;
};

/** First use (FR-APP-01): how it works, connect over Bluetooth, choose habits. Every screen can be skipped. */
export default function FirstUseGuide({ uid, connected, onAddHabits, onDone }: Props) {
  const [step, setStep] = useState(0);
  const [chosen, setChosen] = useState<string[]>(['Hydration']);
  const titleRef = useRef<HTMLHeadingElement>(null);

  useEffect(() => { titleRef.current?.focus(); }, [step]);

  const finish = () => { rememberDone(uid); onDone(); };
  const toggle = (name: string) => setChosen((current) => current.includes(name) ? current.filter((item) => item !== name) : [...current, name]);
  const addHabits = () => { onAddHabits(chosen); setStep(LAST_STEP); };
  const sendToAura = () => { finish(); window.dispatchEvent(new CustomEvent('frost-sync-request')); };

  const intro = HOW_IT_WORKS[step];
  return (
    <div className="guide-backdrop">
      <section className="guide" role="dialog" aria-modal="true" aria-labelledby="guideTitle">
        <div className="guide-top">
          <div className="guide-dots" aria-label={`Step ${step + 1} of ${LAST_STEP + 1}`} role="img">
            {Array.from({ length: LAST_STEP + 1 }, (_, index) => <i key={index} className={index === step ? 'on' : ''} />)}
          </div>
          {step < LAST_STEP && <button className="btn sm" type="button" onClick={step < CONNECT_STEP ? () => setStep(CONNECT_STEP) : finish}>
            {step < CONNECT_STEP ? 'Skip' : 'Set up later'}
          </button>}
        </div>

        {intro && <>
          <h2 id="guideTitle" ref={titleRef} tabIndex={-1}>{intro.title}</h2>
          <p>{intro.body}</p>
          <div className="guide-actions"><button className="btn pri" type="button" onClick={() => setStep(step + 1)}>Next</button></div>
        </>}

        {step === CONNECT_STEP && <>
          <h2 id="guideTitle" ref={titleRef} tabIndex={-1}>Connect to Aura</h2>
          <p>Plug Aura in and keep it close. Choose it from the list your browser shows, and accept the pairing request if one appears. There is no code to type.</p>
          {connected && <p className="guide-note" role="status">Successfully connected</p>}
          <div className="guide-actions">
            {connected
              ? <button className="btn pri" type="button" onClick={() => setStep(HABITS_STEP)}>Next</button>
              : <>
                <button className="btn" type="button" onClick={() => setStep(HABITS_STEP)}>Not now</button>
                <button className="btn pri" type="button" onClick={() => window.dispatchEvent(new CustomEvent('frost-connect-request'))}>Connect</button>
              </>}
          </div>
        </>}

        {step === HABITS_STEP && <>
          <h2 id="guideTitle" ref={titleRef} tabIndex={-1}>What should Aura remind you of?</h2>
          <p>Pick what you need. You can change the times and add more later.</p>
          <div className="guide-habits">
            {TEMPLATES.map((template) => <label key={template.name}>
              <input type="checkbox" checked={chosen.includes(template.name)} onChange={() => toggle(template.name)} />
              {template.name}
            </label>)}
          </div>
          <div className="guide-actions"><button className="btn pri" type="button" disabled={!chosen.length} onClick={addHabits}>Add habits</button></div>
        </>}

        {step === LAST_STEP && <>
          <h2 id="guideTitle" ref={titleRef} tabIndex={-1}>Your habits are ready</h2>
          <p>{connected
            ? 'Send them to Aura now, or look at the times first and press Sync Now when you are happy.'
            : 'Check the times, then connect Aura and press Sync Now to send them.'}</p>
          <div className="guide-actions">
            <button className={connected ? 'btn' : 'btn pri'} type="button" onClick={finish}>See my day</button>
            {connected && <button className="btn pri" type="button" onClick={sendToAura}>Send to Aura</button>}
          </div>
        </>}
      </section>
    </div>
  );
}
