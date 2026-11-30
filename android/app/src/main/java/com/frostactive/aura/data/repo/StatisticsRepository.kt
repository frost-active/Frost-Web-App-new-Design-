package com.frostactive.aura.data.repo

import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.firebase.FirestorePaths
import com.frostactive.aura.data.local.db.DayStatsDao
import com.frostactive.aura.data.local.db.DayStatsEntity
import com.frostactive.aura.domain.ble.FrostSession
import com.frostactive.aura.domain.stats.AckEntry
import com.frostactive.aura.domain.stats.DayStats
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * `devices/{mac}/statistics/{date}`. Offline-first: the UI reads Room; Firestore snapshots and BLE reads write into it.
 */
@Singleton
class StatisticsRepository @Inject constructor(
    private val paths: FirestorePaths,
    private val dao: DayStatsDao,
    private val devices: DeviceRepository,
    private val manager: FrostDeviceManager,
) {
    /** Cached days for [mac], oldest first. */
    fun observe(mac: String): Flow<List<DayStats>> = dao.observe(mac).map { rows -> rows.map { it.toDomain() } }

    suspend fun cached(mac: String): List<DayStats> = dao.all(mac).map { it.toDomain() }

    private fun remote(mac: String): Flow<List<DayStats>> = callbackFlow {
        val reg = paths.statistics(mac).addSnapshotListener { snap, err ->
            if (err != null) { close(err); return@addSnapshotListener }
            trySend(snap?.documents?.mapNotNull { it.toDayStats() }.orEmpty())
        }
        awaitClose { reg.remove() }
    }

    /** Keeps the local cache in step with Firestore for as long as it is collected (cancel to stop). */
    suspend fun mirrorRemote(mac: String) {
        remote(mac).collect { days -> if (days.isNotEmpty()) dao.upsert(days.map { DayStatsEntity.from(mac, it) }) }
    }

    /**
     * Reads statistics over BLE and uploads them. Hydration goal precedence is the web app's: the device-doc
     * `dailyGoalMl` → an existing record's `hyd_goal_ml` → the device-reported goal.
     */
    suspend fun syncFromDevice(mode: FrostSession.StatsMode, mac: String, uid: String): List<DayStats> {
        val parsed = manager.withSession { it.readStatistics(mode) }
        val storedGoal = devices.getDevice(uid, mac).dailyGoalMl ?: 0
        val out = ArrayList<DayStats>(parsed.size)
        for (record in parsed) {
            val ref = paths.statistics(mac).document(record.date)
            val existingGoal = ref.get().await().getLong("hyd_goal_ml")?.toInt() ?: 0
            val goal = when { storedGoal > 0 -> storedGoal; existingGoal > 0 -> existingGoal; else -> record.hydGoalMl }.coerceAtLeast(0)
            val finalRecord = record.copy(hydGoalMl = goal)
            ref.set(finalRecord.toFirestore() + ("updatedAt" to FieldValue.serverTimestamp()), SetOptions.merge()).await()
            out += finalRecord
        }
        dao.upsert(out.map { DayStatsEntity.from(mac, it) })
        return out
    }

    private fun DayStats.toFirestore(): Map<String, Any?> = mapOf(
        "date" to date, "deviceDate" to deviceDate,
        "hyd_ml" to hydMl, "hyd_goal_ml" to hydGoalMl, "hyd_ack" to hydAck, "hyd_miss" to hydMiss,
        "str_ack" to strAck, "str_miss" to strMiss, "eye_ack" to eyeAck, "eye_miss" to eyeMiss,
        "walk_ack" to walkAck, "walk_miss" to walkMiss, "medit_ack" to meditAck, "medit_miss" to meditMiss,
        "med_ack" to medAck, "med_miss" to medMiss, "cust_ack" to custAck, "cust_miss" to custMiss,
        "medEntries" to medEntries.map { mapOf("ack" to it.ack, "miss" to it.miss) },
        "custEntries" to custEntries.map { mapOf("ack" to it.ack, "miss" to it.miss) },
    )

    private fun DocumentSnapshot.toDayStats(): DayStats? {
        val date = getString("date") ?: id
        fun n(k: String) = getLong(k)?.toInt() ?: (get(k) as? Number)?.toInt() ?: 0
        @Suppress("UNCHECKED_CAST")
        fun entries(k: String) = (get(k) as? List<Map<String, Any?>>).orEmpty().map {
            AckEntry((it["ack"] as? Number)?.toInt() ?: 0, (it["miss"] as? Number)?.toInt() ?: 0)
        }
        return DayStats(
            date, getString("deviceDate") ?: date, n("hyd_ml"), n("hyd_goal_ml"), n("hyd_ack"), n("hyd_miss"),
            n("str_ack"), n("str_miss"), n("eye_ack"), n("eye_miss"), n("walk_ack"), n("walk_miss"),
            n("medit_ack"), n("medit_miss"), n("med_ack"), n("med_miss"), n("cust_ack"), n("cust_miss"),
            entries("medEntries"), entries("custEntries"),
        )
    }
}
