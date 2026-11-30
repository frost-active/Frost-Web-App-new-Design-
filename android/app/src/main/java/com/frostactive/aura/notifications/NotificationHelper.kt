package com.frostactive.aura.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.frostactive.aura.MainActivity
import com.frostactive.aura.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

object Channels {
    const val DEVICE = "device_status"
    const val CHALLENGES = "challenges"
    const val SUMMARY = "daily_summary"
    const val REMINDERS = "reminders"
}

object NotificationIds {
    const val DEVICE_SERVICE = 1001
    const val SUMMARY = 2001
    const val CHALLENGE_BASE = 3000
}

@Singleton
class NotificationHelper @Inject constructor(@ApplicationContext private val context: Context) {
    private val manager get() = NotificationManagerCompat.from(context)

    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(Channels.DEVICE, context.getString(R.string.channel_device), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Shows while your FROST device stays connected" ; setShowBadge(false) },
                NotificationChannel(Channels.CHALLENGES, context.getString(R.string.channel_challenges), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Challenge invitations and results" },
                NotificationChannel(Channels.SUMMARY, context.getString(R.string.channel_summary), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "A short summary of your day" },
                NotificationChannel(Channels.REMINDERS, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "Optional phone copies of your habit reminders" },
            ),
        )
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun deviceNotification(text: String, stopAction: PendingIntent?): Notification =
        NotificationCompat.Builder(context, Channels.DEVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("FROST Aura")
            .setContentText(text)
            .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp())
            .apply { if (stopAction != null) addAction(0, "Disconnect", stopAction) }
            .build()

    fun canPost(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun notify(id: Int, channel: String, title: String, text: String) {
        if (!canPost()) return
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(openApp())
            .build()
        @Suppress("MissingPermission") manager.notify(id, n)
    }

    fun updateDevice(text: String, stopAction: PendingIntent?) {
        if (!canPost()) return
        @Suppress("MissingPermission") manager.notify(NotificationIds.DEVICE_SERVICE, deviceNotification(text, stopAction))
    }
}
