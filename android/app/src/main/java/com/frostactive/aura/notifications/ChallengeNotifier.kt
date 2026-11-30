package com.frostactive.aura.notifications

import android.content.Context
import com.frostactive.aura.core.ApplicationScope
import com.frostactive.aura.data.local.SettingsStore
import com.frostactive.aura.data.repo.AppDataHub
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns unread challenge bell items (`users/{uid}/notifications`) into system notifications while the process is alive
 * (app open, or the connection foreground service running). Closed-app push needs FCM + a new Cloud Function, which is
 * deliberately out of scope because it would change the production backend.
 */
@Singleton
class ChallengeNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val hub: AppDataHub,
    private val settings: SettingsStore,
    private val helper: NotificationHelper,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("notified", Context.MODE_PRIVATE)
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(hub.notifications, settings.settings) { n, s -> n to s.challengeNotifications }.collect { (items, enabled) ->
                if (!enabled) return@collect
                val seen = prefs.getStringSet("ids", emptySet()).orEmpty().toMutableSet()
                items.filter { it.unread && it.id !in seen }.forEach { n ->
                    helper.notify(NotificationIds.CHALLENGE_BASE + (n.id.hashCode() and 0xFFF), Channels.CHALLENGES, n.title.ifBlank { "Challenge update" }, n.body)
                    seen += n.id
                }
                prefs.edit().putStringSet("ids", seen.toList().takeLast(200).toSet()).apply()
            }
        }
    }
}
