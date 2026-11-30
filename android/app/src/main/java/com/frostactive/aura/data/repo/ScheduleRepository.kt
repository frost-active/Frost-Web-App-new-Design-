package com.frostactive.aura.data.repo

import com.frostactive.aura.data.firebase.FirestoreJson
import com.frostactive.aura.data.firebase.FirestorePaths
import com.frostactive.aura.data.model.SavedConfig
import com.frostactive.aura.data.model.SyncResult
import com.frostactive.aura.domain.ble.FrostSession
import com.frostactive.aura.domain.model.Outcome
import com.frostactive.aura.domain.schedule.*
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** `users/{uid}/devices/{mac}/configs/current` + `configHistory` – the "last synced" schedule. */
@Singleton
class ScheduleRepository @Inject constructor(private val paths: FirestorePaths) {

    fun observeSaved(uid: String, mac: String): Flow<SavedConfig?> = callbackFlow {
        val reg = paths.currentConfig(uid, mac).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            if (snap == null) return@addSnapshotListener
            if (!snap.exists() && snap.metadata.isFromCache) {
                // Nothing cached and no answer from the server yet (offline) is not the same as "never synced".
                close(OfflineException("You appear to be offline, so your last synced schedule could not be checked.")); return@addSnapshotListener
            }
            val cfg = snap.get("config")?.let { FirestoreJson.toJson(it) as? JsonObject }
            trySend(cfg?.let { SavedConfig(it, snap.getTimestamp("lastSyncedAt")?.toDate()?.time) })
        }
        awaitClose { reg.remove() }
    }

    class OfflineException(message: String) : Exception(message)

    /** Always from the server, so a stale cache can never make a changed schedule look "already up to date". */
    suspend fun getSavedFromServer(uid: String, mac: String): JsonObject? {
        val snap = paths.currentConfig(uid, mac).get(Source.SERVER).await()
        return snap.get("config")?.let { FirestoreJson.toJson(it) as? JsonObject }
    }

    /** One atomic commit: the current configuration and its history entry are stored together or not at all. */
    suspend fun saveSynced(mac: String, config: JsonObject, uid: String, email: String): Outcome<Unit> {
        return try {
            val data = FirestoreJson.toFirestoreMap(config)
            val db = paths.currentConfig(uid, mac).firestore
            val commit = db.runTransaction { tx ->
                tx.set(paths.currentConfig(uid, mac), mapOf(
                    "macAddress" to mac, "config" to data, "lastSyncedAt" to FieldValue.serverTimestamp(),
                    "lastSyncedBy" to uid, "lastSyncedByEmail" to email,
                ))
                tx.set(paths.configHistory(uid, mac).document(), mapOf(
                    "macAddress" to mac, "sanitizedMac" to com.frostactive.aura.domain.ble.FrostProtocol.sanitizeMac(mac), "config" to data,
                    "syncedBy" to uid, "syncedByEmail" to email, "syncedAt" to FieldValue.serverTimestamp(),
                ))
            }
            withTimeout(SAVE_TIMEOUT_MS) { commit.await() }
            Outcome.Success(Unit)
        } catch (e: Exception) {
            Outcome.Failure("Sent to Aura, but couldn't save it to your account. Press Sync again to retry.", e)
        }
    }

    /**
     * The Configure-tab sync, in the web app's exact order: ownership check → server read → build + validate →
     * skip if identical → BLE upload → save to the account (only then does it count as synced).
     */
    suspend fun syncToDevice(
        schedule: DeviceSchedule, mac: String, uid: String, email: String, today: LocalDate,
        devices: DeviceRepository, session: suspend (suspend (FrostSession) -> Unit) -> Unit,
        onProgress: (String) -> Unit = {},
    ): SyncResult {
        onProgress("Checking device ownership…")
        val own = devices.ensureOwnership(mac, uid)
        if (!own.allowed) throw SyncRefused(own.message)

        onProgress("Checking your saved schedule…")
        val saved = try { getSavedFromServer(uid, mac) } catch (e: Exception) {
            throw SyncRefused("Could not check your saved schedule. Nothing was sent or saved; check your connection and try again.")
        }
        val deviceJson = SyncDates.withCurrentSyncStartDates(DeviceJsonBuilder.build(schedule, today, includeUiMeta = false), today)
        val cloudJson = SyncDates.withCurrentSyncStartDates(DeviceJsonBuilder.build(schedule, today, includeUiMeta = true), today)
        if (saved != null && stableStringify(cloudJson) == stableStringify(saved)) return SyncResult.UpToDate

        onProgress("Sending to your FROST device…")
        session { it.sendJsonConfiguration(deviceJson) { sent, total -> onProgress("Sending to your FROST device… $sent/$total") } }

        onProgress("Saving to your account…")
        return when (val r = saveSynced(mac, cloudJson, uid, email)) {
            is Outcome.Success -> SyncResult.Synced
            is Outcome.Failure -> SyncResult.NotSaved(r.message)
        }
    }

    class SyncRefused(message: String) : Exception(message)

    companion object { const val SAVE_TIMEOUT_MS = 20_000L }
}
