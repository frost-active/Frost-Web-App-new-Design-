package com.frostactive.aura.data.repo

import com.frostactive.aura.data.firebase.FirestorePaths
import com.frostactive.aura.domain.challenge.*
import com.frostactive.aura.domain.model.TimeOfDay
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

data class ChallengeUser(val uid: String, val name: String, val email: String, val photoUrl: String?)
data class ChallengeNotification(
    val id: String, val type: String, val challengeId: String, val title: String, val body: String,
    val createdAtMillis: Long?, val readAtMillis: Long?,
) { val unread: Boolean get() = readAtMillis == null }
data class ScheduleDate(val today: String, val earliestStartDate: String, val currentMinuteOfDay: Int)
data class CreateResult(val challengeId: String, val endDate: String, val deviceEventId: String?)
data class RespondResult(val status: String, val deviceEventId: String?)

/**
 * Challenges are read from Firestore (read-only per the rules) and mutated ONLY through the existing Cloud Functions.
 * The client never writes `challenges` documents.
 */
@Singleton
class ChallengeRepository @Inject constructor(
    private val paths: FirestorePaths,
    private val functions: FirebaseFunctions,
) {
    fun observeMine(uid: String): Flow<List<Challenge>> = callbackFlow {
        val reg = paths.challenges.whereArrayContains("participantIds", uid).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.documents?.mapNotNull { it.toChallenge() }.orEmpty().sortedBy { it.startDate })
        }
        awaitClose { reg.remove() }
    }

    fun observeParticipant(challengeId: String, uid: String): Flow<Participant?> = callbackFlow {
        val reg = paths.challenge(challengeId).collection("participants").document(uid).addSnapshotListener { snap, err ->
            if (err != null) { trySend(null); return@addSnapshotListener }
            trySend(snap?.takeIf { it.exists() }?.let {
                Participant(
                    uid, it.getString("email").orEmpty(), it.getString("displayName").orEmpty(), it.getString("role").orEmpty(),
                    ParticipantStatus.of(it.getString("status")), it.getString("deviceEventId"), it.getString("deviceSyncStatus").orEmpty(),
                )
            })
        }
        awaitClose { reg.remove() }
    }

    fun observeStandings(challengeId: String): Flow<List<Standing>> = callbackFlow {
        val reg = paths.challenge(challengeId).collection("standings").orderBy("rank").addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.documents?.map {
                Standing(
                    it.getString("uid") ?: it.id, it.getString("displayName").orEmpty(), it.getLong("daysCompleted")?.toInt() ?: 0,
                    it.getLong("currentStreak")?.toInt() ?: 0, it.getLong("longestStreak")?.toInt() ?: 0,
                    it.getString("lastCompletedDay"), it.getLong("lastCompletedAt"), it.getLong("rank")?.toInt() ?: 0,
                )
            }.orEmpty())
        }
        awaitClose { reg.remove() }
    }

    fun observeNotifications(uid: String): Flow<List<ChallengeNotification>> = callbackFlow {
        val reg = paths.notifications(uid).orderBy("createdAt", Query.Direction.DESCENDING).limit(20).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.documents?.mapNotNull { d ->
                val type = d.getString("type") ?: return@mapNotNull null
                if (!type.startsWith("challenge_")) return@mapNotNull null
                ChallengeNotification(
                    d.id, type, d.getString("challengeId").orEmpty(), d.getString("title").orEmpty(), d.getString("body").orEmpty(),
                    d.getTimestamp("createdAt")?.toDate()?.time, d.getTimestamp("readAt")?.toDate()?.time,
                )
            }.orEmpty())
        }
        awaitClose { reg.remove() }
    }

    /** The only client write the rules allow on notifications: `readAt`. */
    suspend fun markRead(uid: String, notificationId: String) {
        paths.notifications(uid).document(notificationId).set(mapOf("readAt" to FieldValue.serverTimestamp()), SetOptions.merge()).await()
    }

    suspend fun getChallenge(id: String): Challenge? = paths.challenge(id).get().await().toChallenge()

    // ---- Cloud Functions (names and payloads identical to challengeApi.ts) ---------------------------

    @Suppress("UNCHECKED_CAST")
    private suspend fun call(name: String, data: Map<String, Any?>): Map<String, Any?> =
        (functions.getHttpsCallable(name).call(data).await().getData() as? Map<String, Any?>).orEmpty()

    suspend fun searchUsers(currentUid: String, email: String): List<ChallengeUser> {
        val q = email.trim()
        if (q.isEmpty() || !q.contains('@')) return emptyList()
        @Suppress("UNCHECKED_CAST")
        val users = call("listChallengeableUsers", mapOf("email" to q))["users"] as? List<Map<String, Any?>> ?: return emptyList()
        return users.map { ChallengeUser(it["uid"].toString(), it["name"]?.toString().orEmpty(), it["email"]?.toString().orEmpty(), it["photoURL"]?.toString()) }
            .filter { it.uid != currentUid }
    }

    suspend fun scheduleDate(timezone: String): ScheduleDate {
        val r = call("getChallengeScheduleDate", mapOf("timezone" to timezone))
        return ScheduleDate(r["today"].toString(), r["earliestStartDate"].toString(), (r["currentMinuteOfDay"] as? Number)?.toInt() ?: 0)
    }

    suspend fun newDeviceEventId(): String = call("getChallengeDeviceEventId", emptyMap())["deviceEventId"].toString()

    suspend fun create(input: ChallengeDraftSubmission, idempotencyKey: String): CreateResult {
        val r = call("createChallenge", mapOf(
            "name" to input.name,
            "habit" to mapOf(
                "label" to input.habit.label,
                "times" to input.habit.times.map { mapOf("h" to it.hour, "m" to it.minute) },
                "days" to input.habit.days,
                "display_ms" to input.habit.displayMs,
            ),
            "includeCreator" to input.includeCreator,
            "deviceEventId" to input.deviceEventId,
            "startDate" to input.startDate, "durationDays" to input.durationDays, "timezone" to input.timezone,
            "inviteeIds" to input.invitees.map { it.uid }, "idempotencyKey" to idempotencyKey,
        ).filterValues { it != null })
        return CreateResult(r["challengeId"].toString(), r["endDate"].toString(), r["deviceEventId"]?.toString())
    }

    suspend fun rename(challengeId: String, name: String) { call("renameChallenge", mapOf("challengeId" to challengeId, "name" to name)) }

    suspend fun respond(challengeId: String, accept: Boolean, deviceEventId: String? = null): RespondResult {
        val r = call("respondToChallenge", buildMap {
            put("challengeId", challengeId); put("action", if (accept) "accept" else "decline")
            if (deviceEventId != null) put("deviceEventId", deviceEventId)
        })
        return RespondResult(r["status"].toString(), r["deviceEventId"]?.toString())
    }

    suspend fun reportDeviceSync(challengeId: String, ok: Boolean, deviceEventId: String?) {
        call("reportDeviceSync", buildMap {
            put("challengeId", challengeId); put("status", if (ok) "synced" else "failed")
            if (deviceEventId != null) put("deviceEventId", deviceEventId)
        })
    }

    @Suppress("UNCHECKED_CAST")
    private fun DocumentSnapshot.toChallenge(): Challenge? {
        if (!exists()) return null
        val habit = get("habit") as? Map<String, Any?> ?: return null
        val times = (habit["times"] as? List<Map<String, Any?>>).orEmpty().map {
            TimeOfDay((it["h"] as? Number)?.toInt() ?: 0, (it["m"] as? Number)?.toInt() ?: 0)
        }
        fun num(k: String, d: Int) = (habit[k] as? Number)?.toInt() ?: d
        val snap = ChallengeHabitSnapshot(
            habit["habitId"]?.toString().orEmpty(), habit["label"]?.toString().orEmpty(), times,
            (habit["days"] as? List<*>).orEmpty().map { it.toString() }, (habit["display_ms"] as? Number)?.toLong() ?: 60_000,
            num("text_x", 120), num("text_y", 100), num("text_size", 1), num("text_color", 65535), num("text_align", 1), num("text_width", 180),
        )
        return Challenge(
            id, getString("name"), getString("creatorId").orEmpty(), getString("creatorName").orEmpty(),
            getBoolean("creatorParticipates") ?: true, snap, getString("startDate").orEmpty(), getString("endDate").orEmpty(),
            getLong("durationDays")?.toInt() ?: 0, getString("timezone") ?: ChallengeConstants.DEFAULT_TIMEZONE,
            ChallengeStatus.of(getString("status")),
            (get("participantIds") as? List<*>).orEmpty().map { it.toString() }, (get("acceptedIds") as? List<*>).orEmpty().map { it.toString() },
            getString("winnerId"),
        )
    }
}

