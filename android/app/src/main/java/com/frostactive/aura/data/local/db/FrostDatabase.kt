package com.frostactive.aura.data.local.db

import android.content.Context
import androidx.room.*
import com.frostactive.aura.domain.stats.AckEntry
import com.frostactive.aura.domain.stats.DayStats
import kotlinx.coroutines.flow.Flow

/** Offline-first cache of device statistics. Firestore (and BLE reads) write into it; the UI only reads from it. */
@Entity(tableName = "day_stats", primaryKeys = ["mac", "date"])
data class DayStatsEntity(
    val mac: String,
    val date: String,
    val deviceDate: String,
    val hydMl: Int, val hydGoalMl: Int, val hydAck: Int, val hydMiss: Int,
    val strAck: Int, val strMiss: Int, val eyeAck: Int, val eyeMiss: Int,
    val walkAck: Int, val walkMiss: Int, val meditAck: Int, val meditMiss: Int,
    val medAck: Int, val medMiss: Int, val custAck: Int, val custMiss: Int,
    /** "ack:miss,ack:miss" */
    val medEntries: String, val custEntries: String,
) {
    fun toDomain() = DayStats(
        date, deviceDate, hydMl, hydGoalMl, hydAck, hydMiss, strAck, strMiss, eyeAck, eyeMiss, walkAck, walkMiss,
        meditAck, meditMiss, medAck, medMiss, custAck, custMiss, decode(medEntries), decode(custEntries),
    )

    companion object {
        fun from(mac: String, d: DayStats) = DayStatsEntity(
            mac, d.date, d.deviceDate, d.hydMl, d.hydGoalMl, d.hydAck, d.hydMiss, d.strAck, d.strMiss, d.eyeAck, d.eyeMiss,
            d.walkAck, d.walkMiss, d.meditAck, d.meditMiss, d.medAck, d.medMiss, d.custAck, d.custMiss,
            encode(d.medEntries), encode(d.custEntries),
        )
        private fun encode(l: List<AckEntry>) = l.joinToString(",") { "${it.ack}:${it.miss}" }
        private fun decode(s: String) = if (s.isBlank()) emptyList() else s.split(",").mapNotNull {
            val p = it.split(":"); if (p.size == 2) AckEntry(p[0].toIntOrNull() ?: 0, p[1].toIntOrNull() ?: 0) else null
        }
    }
}

@Dao
interface DayStatsDao {
    @Query("SELECT * FROM day_stats WHERE mac = :mac ORDER BY date ASC")
    fun observe(mac: String): Flow<List<DayStatsEntity>>

    @Query("SELECT * FROM day_stats WHERE mac = :mac ORDER BY date ASC")
    suspend fun all(mac: String): List<DayStatsEntity>

    @Upsert suspend fun upsert(items: List<DayStatsEntity>)

    @Query("DELETE FROM day_stats WHERE mac = :mac") suspend fun clear(mac: String)
}

@Database(entities = [DayStatsEntity::class], version = 1, exportSchema = true)
abstract class FrostDatabase : RoomDatabase() {
    abstract fun dayStatsDao(): DayStatsDao

    companion object {
        fun build(context: Context): FrostDatabase =
            Room.databaseBuilder(context, FrostDatabase::class.java, "frost.db").build()
    }
}
