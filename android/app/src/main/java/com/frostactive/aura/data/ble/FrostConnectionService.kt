package com.frostactive.aura.data.ble

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.frostactive.aura.notifications.NotificationHelper
import com.frostactive.aura.notifications.NotificationIds
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import javax.inject.Inject

/**
 * Foreground service (type `connectedDevice`) that keeps the process – and therefore the GATT link – alive while the
 * app is in the background. It only mirrors [FrostDeviceManager.state] into its notification.
 */
@AndroidEntryPoint
class FrostConnectionService : Service() {
    @Inject lateinit var manager: FrostDeviceManager
    @Inject lateinit var notifications: NotificationHelper
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun stopIntent(): PendingIntent = PendingIntent.getService(
        this, 1, Intent(this, FrostConnectionService::class.java).setAction(ACTION_DISCONNECT),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            manager.disconnect()
            stopSelf()
            return START_NOT_STICKY
        }
        notifications.createChannels()
        val notification = notifications.deviceNotification("Connecting to your FROST device…", stopIntent())
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, NotificationIds.DEVICE_SERVICE, notification, type)
        scope.coroutineContext.cancelChildren()
        scope.launch {
            manager.state.collectLatest { s ->
                val text = when (s) {
                    is ConnectionState.Ready -> "Connected to ${s.device.name ?: "FROST"}"
                    is ConnectionState.Connecting, is ConnectionState.Handshaking -> "Connecting…"
                    is ConnectionState.Recovering -> "Reconnecting (attempt ${s.attempt})…"
                    is ConnectionState.Failed -> "Disconnected"
                    ConnectionState.Idle -> { stopSelf(); return@collectLatest }
                }
                notifications.updateDevice(text, stopIntent())
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object { const val ACTION_DISCONNECT = "com.frostactive.aura.DISCONNECT" }
}
