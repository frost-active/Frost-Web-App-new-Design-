package com.frostactive.aura.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("frost_settings")

enum class ThemeMode { SYSTEM, DARK, LIGHT }

data class LastDevice(val address: String, val name: String?, val mac: String?)

data class AppSettings(
    val onboardingDone: Boolean = false,
    /** The connect + choose habits steps are still to do. Only set for a new install, so an update never shows them. */
    val setupPending: Boolean = false,
    val theme: ThemeMode = ThemeMode.DARK,
    val challengeNotifications: Boolean = true,
    val dailySummary: Boolean = true,
    val dailySummaryHour: Int = 21,
    val autoReconnect: Boolean = true,
    val keepConnectedInBackground: Boolean = true,
)

/** Small per-device preferences (DataStore). Nothing here is shared with the cloud. */
@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {
    private object K {
        val onboarding = booleanPreferencesKey("onboarding_done")
        val setupPending = booleanPreferencesKey("setup_pending")
        val theme = stringPreferencesKey("theme")
        val challengeNotif = booleanPreferencesKey("challenge_notifications")
        val summary = booleanPreferencesKey("daily_summary")
        val summaryHour = intPreferencesKey("daily_summary_hour")
        val autoReconnect = booleanPreferencesKey("auto_reconnect")
        val keepBg = booleanPreferencesKey("keep_connected_bg")
        val lastAddress = stringPreferencesKey("last_device_address")
        val lastName = stringPreferencesKey("last_device_name")
        val lastMac = stringPreferencesKey("last_device_mac")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            onboardingDone = p[K.onboarding] ?: false,
            setupPending = p[K.setupPending] ?: false,
            theme = p[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK,
            challengeNotifications = p[K.challengeNotif] ?: true,
            dailySummary = p[K.summary] ?: true,
            dailySummaryHour = p[K.summaryHour] ?: 21,
            autoReconnect = p[K.autoReconnect] ?: true,
            keepConnectedInBackground = p[K.keepBg] ?: true,
        )
    }

    val lastDevice: Flow<LastDevice?> = context.dataStore.data.map { p ->
        p[K.lastAddress]?.let { LastDevice(it, p[K.lastName], p[K.lastMac]) }
    }

    suspend fun update(block: (MutablePreferences) -> Unit) { context.dataStore.edit { block(it) } }

    suspend fun finishOnboarding() = update { it[K.onboarding] = true; it[K.setupPending] = true }
    suspend fun finishSetup() = update { it[K.setupPending] = false }
    suspend fun setTheme(mode: ThemeMode) = update { it[K.theme] = mode.name }
    suspend fun setChallengeNotifications(on: Boolean) = update { it[K.challengeNotif] = on }
    suspend fun setDailySummary(on: Boolean) = update { it[K.summary] = on }
    suspend fun setAutoReconnect(on: Boolean) = update { it[K.autoReconnect] = on }
    suspend fun setKeepConnectedInBackground(on: Boolean) = update { it[K.keepBg] = on }

    suspend fun saveLastDevice(address: String, name: String?, mac: String?) = update {
        it[K.lastAddress] = address
        if (name != null) it[K.lastName] = name else it.remove(K.lastName)
        if (mac != null) it[K.lastMac] = mac else it.remove(K.lastMac)
    }

    suspend fun clearLastDevice() = update { it.remove(K.lastAddress); it.remove(K.lastName); it.remove(K.lastMac) }
}
