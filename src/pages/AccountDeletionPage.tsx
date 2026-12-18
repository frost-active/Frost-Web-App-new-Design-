import { useEffect, useState, type FormEvent } from 'react';
import {
  EmailAuthProvider,
  reauthenticateWithCredential,
  signInWithEmailAndPassword,
  signInWithPopup,
  signOut,
  type User,
} from 'firebase/auth';
import { httpsCallable } from 'firebase/functions';
import { firebaseAuth, firebaseFunctions, googleProvider } from '../firebase';

type Step = 'credentials' | 'confirm' | 'success';

export default function AccountDeletionPage() {
  const [step, setStep] = useState<Step>('credentials');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirmation, setConfirmation] = useState('');
  const [verifiedUid, setVerifiedUid] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (window.location.pathname !== '/delete-account') {
      window.history.replaceState({}, '', '/delete-account');
    }
  }, []);

  const acceptVerifiedUser = (user: User, requestedEmail: string) => {
    if (user.email?.trim().toLowerCase() !== requestedEmail.trim().toLowerCase()) {
      throw new Error('Sign in with the account matching the email address you entered.');
    }
    setVerifiedUid(user.uid);
    setStep('confirm');
    setConfirmation('');
    setError('');
    setPassword('');
  };

  const verifyEmailPassword = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setBusy(true);
    setError('');
    try {
      const currentUser = firebaseAuth.currentUser;
      if (currentUser?.email?.toLowerCase() === email.trim().toLowerCase()
        && currentUser.providerData.some((provider) => provider.providerId === EmailAuthProvider.PROVIDER_ID)) {
        const result = await reauthenticateWithCredential(
          currentUser,
          EmailAuthProvider.credential(email.trim(), password),
        );
        acceptVerifiedUser(result.user, email);
      } else {
        const result = await signInWithEmailAndPassword(firebaseAuth, email.trim(), password);
        acceptVerifiedUser(result.user, email);
      }
    } catch (cause) {
      setError(authErrorMessage(cause));
    } finally {
      setBusy(false);
    }
  };

  const verifyGoogleAccount = async () => {
    if (!email.trim()) {
      setError('Enter the email address for the account you want to delete.');
      return;
    }
    setBusy(true);
    setError('');
    try {
      const result = await signInWithPopup(firebaseAuth, googleProvider);
      if (result.user.email?.trim().toLowerCase() !== email.trim().toLowerCase()) {
        await signOut(firebaseAuth);
        setError('Sign in with the Google account matching the email address you entered.');
      } else {
        acceptVerifiedUser(result.user, email);
      }
    } catch (cause) {
      setError(authErrorMessage(cause));
    } finally {
      setBusy(false);
    }
  };

  const deleteAccount = async () => {
    if (confirmation !== 'DELETE') {
      setError('Type DELETE exactly to confirm account deletion.');
      return;
    }

    const user = firebaseAuth.currentUser;
    if (!user || user.uid !== verifiedUid) {
      setStep('credentials');
      setPassword('');
      setError('Your verification session ended. Verify your account again to continue.');
      return;
    }

    setBusy(true);
    setError('');
    let accountDeleted = false;
    try {
      const deleteAccountCall = httpsCallable<Record<string, never>, { deleted: boolean }>(
        firebaseFunctions,
        'deleteAccount',
        { timeout: 540_000 },
      );
      const result = await deleteAccountCall({});
      if (!result.data.deleted) throw new Error('The server did not confirm account deletion.');
      accountDeleted = true;
      try {
        localStorage.removeItem(`frost_aura_myday_v1:${user.uid}`);
      } catch (cleanupError) {
        console.error('Firebase account was deleted, but browser-only tracker data could not be cleared.', cleanupError);
      }
      await signOut(firebaseAuth).catch((signOutError: unknown) => {
        console.error('Account was deleted, but the local Firebase session could not be cleared.', signOutError);
      });
      setStep('success');
    } catch (cause) {
      if (accountDeleted) {
        setStep('success');
      } else if (getErrorCode(cause) === 'functions/failed-precondition'
        || getErrorCode(cause) === 'functions/unauthenticated') {
        setStep('credentials');
        setPassword('');
        setError('Your verification expired. Enter your credentials again, then retry deletion.');
      } else {
        setError(deleteErrorMessage(cause));
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <main className="delete-account-standalone">
      <section className="delete-account-panel" aria-labelledby="delete-account-title">
        {step === 'success' ? (
          <div className="delete-account-success" role="status">
            <h1 id="delete-account-title">Account deleted</h1>
            <p>Your account and associated Firebase data have been permanently deleted.</p>
            <a className="delete-account-secondary" href="/">Return to sign in</a>
          </div>
        ) : (
          <>
            <h1 id="delete-account-title">Delete your account</h1>
            {step === 'credentials' ? (
              <>
                <p className="delete-account-description">
                  Verify the account you want to permanently delete. You can do this while signed out.
                </p>
                <form className="delete-account-form" onSubmit={(event) => void verifyEmailPassword(event)}>
                  <label htmlFor="delete-account-email">Email address</label>
                  <input
                    id="delete-account-email"
                    type="email"
                    name="email"
                    autoComplete="username"
                    required
                    value={email}
                    onChange={(event) => setEmail(event.target.value)}
                    disabled={busy}
                  />
                  <label htmlFor="delete-account-password">Password</label>
                  <input
                    id="delete-account-password"
                    type="password"
                    name="password"
                    autoComplete="current-password"
                    required
                    value={password}
                    onChange={(event) => setPassword(event.target.value)}
                    disabled={busy}
                  />
                  {error && <p className="delete-account-error" role="alert">{error}</p>}
                  <button type="submit" className="btn delete-account-danger" disabled={busy}>
                    {busy ? 'Verifying…' : 'Continue'}
                  </button>
                </form>
                <div className="delete-account-divider"><span>or</span></div>
                <button type="button" className="btn delete-account-secondary" onClick={() => void verifyGoogleAccount()} disabled={busy}>
                  {busy ? 'Verifying…' : 'Verify with Google'}
                </button>
                <p className="delete-account-help">
                  If your account uses Google sign-in, enter its email above and verify with Google.
                </p>
                {/* <a className="delete-account-return" href="/">Cancel and return to the app</a> */}
              </>
            ) : (
              <>
                <p className="delete-account-description">
                  Signed in as <strong>{email}</strong>. Deleting your account permanently removes its
                  Firebase data and cannot be undone.
                </p>
                <p className="delete-account-warning">
                  Your physical FROST Aura device is not erased. Any data already stored on it may remain.
                </p>
                <div className="delete-account-form">
                  <label htmlFor="delete-account-confirmation">Type DELETE to confirm</label>
                  <input
                    id="delete-account-confirmation"
                    autoComplete="off"
                    value={confirmation}
                    onChange={(event) => setConfirmation(event.target.value)}
                    disabled={busy}
                  />
                  {error && <p className="delete-account-error" role="alert">{error}</p>}
                  <button type="button" className="btn delete-account-danger" onClick={() => void deleteAccount()} disabled={busy || confirmation !== 'DELETE'}>
                    {busy ? 'Deleting account…' : 'Permanently delete my account'}
                  </button>
                  <button type="button" className="btn delete-account-secondary" onClick={() => { setStep('credentials'); setPassword(''); setConfirmation(''); setVerifiedUid(''); setError(''); }} disabled={busy}>
                    Back
                  </button>
                </div>
              </>
            )}
          </>
        )}
      </section>
    </main>
  );
}

function getErrorCode(error: unknown): string {
  return error && typeof error === 'object' && 'code' in error ? String(error.code) : '';
}

function authErrorMessage(error: unknown): string {
  const code = getErrorCode(error);
  if (code === 'auth/invalid-credential' || code === 'auth/user-not-found' || code === 'auth/wrong-password') {
    return 'We could not verify that email and password. Check them and try again, or use Google verification.';
  }
  if (code === 'auth/popup-closed-by-user') return 'Google verification was closed before it completed.';
  if (code === 'auth/popup-blocked') return 'Your browser blocked the Google sign-in popup.';
  if (code === 'auth/too-many-requests') return 'Too many attempts. Wait a moment and try again.';
  return error instanceof Error ? error.message : 'Account verification failed. Please try again.';
}

function deleteErrorMessage(error: unknown): string {
  if (getErrorCode(error) === 'functions/internal') {
    return 'Account deletion could not be completed. Your account may still be active; please try again.';
  }
  return error instanceof Error ? error.message : 'Account deletion could not be completed. Please try again.';
}
