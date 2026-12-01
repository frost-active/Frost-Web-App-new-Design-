package com.frostactive.aura.notifications

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.frostactive.aura.data.local.SettingsStore
import com.frostactive.aura.data.local.db.DayStatsDao
import com.frostactive.aura.domain.stats.StatCategory
import com.frostactive.aura.domain.stats.StatsMath
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** Posts a short recap from the *local* statistics cache – no network or sign-in needed. */
@HiltWorker
class DailySummaryWorker @AssistedInject constructor(
    @Assisted context: Context, @Assisted params: WorkerParameters,
    private val settings: SettingsStore, private val dao: DayStatsDao, private val helper: NotificationHelper,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val s = settings.settings.first()
        if (!s.dailySummary) return Result.success()
        val mac = settings.lastDevice.first()?.mac ?: return Result.success()
        val today = dao.all(mac).map { it.toDomain() }.firstOrNull { it.date == LocalDate.now().toString() } ?: return Result.success()
        val cats = StatCategory.entries.filter { it != StatCategory.WATER }
        val done = cats.sumOf { it.ack(today) }; val due = done + cats.sumOf { it.miss(today) }
        val text = buildString {
            append("${today.hydMl} ml of water")
            if (today.hydGoalMl > 0) append(" (goal ${today.hydGoalMl} ml)")
            if (due > 0) append(" · $done of $due reminders done")
        }
        helper.notify(NotificationIds.SUMMARY, Channels.SUMMARY, "Your day with FROST Aura", text)
        return Result.success()
    }

    companion object {
        private const val NAME = "daily_summary"
        fun schedule(context: Context, hour: Int, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) { wm.cancelUniqueWork(NAME); return }
            val now = LocalDateTime.now()
            var next = now.toLocalDate().atTime(hour, 0)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val request = PeriodicWorkRequestBuilder<DailySummaryWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES).build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
