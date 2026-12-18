const { getAuth } = require('firebase-admin/auth');
const { FieldValue, getFirestore } = require('firebase-admin/firestore');
const { onCall, HttpsError } = require('firebase-functions/v2/https');

const REGION = 'us-central1';
const RECENT_AUTH_SECONDS = 5 * 60;

exports.deleteAccount = onCall({ region: REGION, timeoutSeconds: 540, memory: '512MiB' }, async (request) => {
  const uid = request.auth?.uid;
  if (!uid) throw new HttpsError('unauthenticated', 'Sign in before deleting your account.');

  const authTime = request.auth.token.auth_time;
  const age = Math.floor(Date.now() / 1000) - authTime;
  if (!Number.isFinite(authTime) || age < 0 || age > RECENT_AUTH_SECONDS) {
    throw new HttpsError('failed-precondition', 'For your security, sign in again before deleting your account.');
  }

  const db = getFirestore();

  try {
    await db.doc(`users/${uid}`).set({
      accountDeletionInProgress: true,
      accountDeletionStartedAt: FieldValue.serverTimestamp(),
    }, { merge: true });
    await removeChallengeData(db, uid);

    const bindings = await db.collection('deviceBindings').where('boundUid', '==', uid).get();
    await Promise.all(bindings.docs.map(async (binding) => {
      await db.recursiveDelete(db.collection('devices').doc(binding.id).collection('statistics'));
      await binding.ref.delete();
    }));

    await db.recursiveDelete(db.doc(`users/${uid}`));
    try {
      await getAuth().deleteUser(uid);
    } catch (error) {
      if (error.code !== 'auth/user-not-found') throw error;
    }
  } catch (error) {
    console.error('Account deletion could not be completed.', error);
    throw new HttpsError('internal', 'Account deletion could not be completed. Please try again or contact support.');
  }

  return { deleted: true };
});

async function removeChallengeData(db, uid) {
  const [created, participating] = await Promise.all([
    db.collection('challenges').where('creatorId', '==', uid).get(),
    db.collection('challenges').where('participantIds', 'array-contains', uid).get(),
  ]);
  const challenges = new Map([...created.docs, ...participating.docs].map((snapshot) => [snapshot.id, snapshot.ref]));

  for (const challengeRef of challenges.values()) {
    let deleteChallenge = false;
    await db.runTransaction(async (transaction) => {
      const snapshot = await transaction.get(challengeRef);
      if (!snapshot.exists) return;
      const challenge = snapshot.data();
      if (challenge.creatorId === uid) {
        deleteChallenge = true;
        return;
      }

      const update = {
        participantIds: FieldValue.arrayRemove(uid),
        acceptedIds: FieldValue.arrayRemove(uid),
      };
      if (challenge.winnerId === uid) update.winnerId = null;
      if (Array.isArray(challenge.finalRanking)) {
        update.finalRanking = challenge.finalRanking.filter((row) => row.uid !== uid);
      }
      transaction.update(challengeRef, update);
    });

    if (deleteChallenge) {
      await db.recursiveDelete(challengeRef);
      continue;
    }

    await Promise.all([
      db.recursiveDelete(challengeRef.collection('participants').doc(uid)),
      db.recursiveDelete(challengeRef.collection('standings').doc(uid)),
      deleteUserCheckins(challengeRef, uid),
    ]);
  }
}

async function deleteUserCheckins(challengeRef, uid) {
  const checkins = await challengeRef.collection('checkins').where('uid', '==', uid).get();
  for (let offset = 0; offset < checkins.docs.length; offset += 400) {
    const batch = checkins.docs.slice(offset, offset + 400);
    const writeBatch = challengeRef.firestore.batch();
    batch.forEach((checkin) => writeBatch.delete(checkin.ref));
    await writeBatch.commit();
  }
}
