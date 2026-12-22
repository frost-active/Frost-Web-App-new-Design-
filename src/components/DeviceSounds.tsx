import { useState } from 'react';
import { userMessage, type SoundsStatus } from '../deviceMessages';

type Props = {
  isDeviceConnected: boolean;
  /** runs until Aura has closed its Wi-Fi again; rejects with a message that can be shown */
  onAdd: (onStatus: (status: SoundsStatus) => void) => Promise<void>;
  onFinish: () => void;
};

/** Add sounds: Aura opens its own Wi-Fi, and the user sends the files on the page Aura shows there. */
export default function DeviceSounds({ isDeviceConnected, onAdd, onFinish }: Props) {
  const [running, setRunning] = useState(false);
  const [access, setAccess] = useState<Extract<SoundsStatus, { step: 'ready' }> | null>(null);
  const [text, setText] = useState('');
  const [error, setError] = useState('');

  const handleStatus = (status: SoundsStatus) => {
    setError('');
    if (status.step === 'preparing') setText('Getting Aura ready for new sounds…');
    if (status.step === 'ready') { setAccess(status); setText(''); }
    if (status.step === 'saving') setText('Sending sounds… keep this page open.');
    if (status.step === 'saved') setText('New sounds saved. Add another file, or finish.');
    if (status.step === 'finishing') { setAccess(null); setText('Finishing. Aura is getting its sound back…'); }
    if (status.step === 'failed') { setText(''); setError(status.message); }
  };

  const start = async () => {
    setRunning(true); setError(''); setAccess(null);
    setText('Getting Aura ready for new sounds…');
    try {
      await onAdd(handleStatus);
    } catch (cause) {
      setError(userMessage(cause, "Couldn't save the sounds, please try again."));
    } finally {
      setRunning(false); setAccess(null); setText('');
    }
  };

  return (
    <article className="card">
      <h2>Sounds</h2>
      <p className="device-sounds-lead">Add your own MP3 files to Aura. Reminders wait while you do this.</p>
      {!running && <button className="btn pri" type="button" disabled={!isDeviceConnected} onClick={() => void start()}>Add new sounds</button>}
      {running && <div className="device-sounds-step">
        {access && <ol>
          <li>Name each file with a number from 1000.mp3 to 9999.mp3.</li>
          <li>Join the Wi-Fi network <strong>{access.network}</strong>{access.password && <> with the password <strong>{access.password}</strong></>}. Stay on it even if it says there is no internet.</li>
          <li><a href={access.address} target="_blank" rel="noopener noreferrer">Open Aura's page</a> and send your files one at a time.</li>
        </ol>}
        {text && <p role="status" aria-live="polite">{text}</p>}
        {access && <button className="btn sm" type="button" onClick={onFinish}>Finish</button>}
      </div>}
      {error && <p className="device-sounds-error" role="alert">{error}</p>}
      {!isDeviceConnected && !running && <p className="device-bottle-controls-help">Connect your FROST Aura to add sounds.</p>}
    </article>
  );
}
