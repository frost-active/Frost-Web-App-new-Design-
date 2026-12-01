package com.frostactive.aura.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.BuildConfig
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.data.local.AppSettings
import com.frostactive.aura.data.local.SettingsStore
import com.frostactive.aura.data.local.ThemeMode
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.data.repo.AuthRepository
import com.frostactive.aura.feature.device.TopBar
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.Frost
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val auth: AuthRepository, hub: AppDataHub, private val settings: SettingsStore, private val manager: FrostDeviceManager,
) : ViewModel() {
    val user = hub.user
    val prefs: StateFlow<AppSettings> = settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())
    fun setTheme(m: ThemeMode) { viewModelScope.launch { settings.setTheme(m) } }
    fun setChallengeNotifications(on: Boolean) { viewModelScope.launch { settings.setChallengeNotifications(on) } }
    fun setDailySummary(on: Boolean) { viewModelScope.launch { settings.setDailySummary(on) } }
    fun setAutoReconnect(on: Boolean) { viewModelScope.launch { settings.setAutoReconnect(on) } }
    fun signOut() { manager.disconnect(); viewModelScope.launch { settings.clearLastDevice() }; auth.signOut() }
}

@Composable
fun ProfileScreen(onBack: () -> Unit, vm: ProfileViewModel = hiltViewModel()) {
    val user by vm.user.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Profile & settings", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(60.dp).clip(CircleShape).background(Frost.colors.goldSoft), contentAlignment = Alignment.Center) {
                        Text((user?.shownName?.firstOrNull() ?: 'F').uppercase(), style = MaterialTheme.typography.headlineMedium, color = Frost.colors.gold)
                    }
                    Spacer(Modifier.width(16.dp))
                    Column { Text(user?.shownName ?: "", style = MaterialTheme.typography.titleLarge); Text(user?.email ?: "", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted) }
                }
            }
            SectionTitle("Appearance")
            GlassCard { SegmentedTabs(listOf("Dark", "Light", "System"), when (prefs.theme) { ThemeMode.DARK -> 0; ThemeMode.LIGHT -> 1; ThemeMode.SYSTEM -> 2 }, { vm.setTheme(listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM)[it]) }) }
            SectionTitle("Notifications & connection")
            GlassCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                SettingRow("Challenge alerts", "Invitations and results", Icons.Filled.EmojiEvents, trailing = { Switch(prefs.challengeNotifications, vm::setChallengeNotifications) })
                Divider(); SettingRow("Daily summary", "A short recap each evening", Icons.Filled.Today, trailing = { Switch(prefs.dailySummary, vm::setDailySummary) })
                Divider(); SettingRow("Reconnect automatically", "If Bluetooth drops, try again", Icons.Filled.BluetoothSearching, trailing = { Switch(prefs.autoReconnect, vm::setAutoReconnect) })
            }
            SectionTitle("About")
            GlassCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                SettingRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", Icons.Filled.Info)
                Divider(); SettingRow("Your data", "Habits and statistics are stored in your private FROST account. Wi-Fi passwords stay on your device.", Icons.Filled.PrivacyTip)
            }
            SecondaryButton("Sign out", { confirmSignOut = true }, Modifier.fillMaxWidth(), icon = Icons.Filled.Logout, destructive = true)
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmSignOut) ConfirmDialog("Sign out?", "Your device will be disconnected. Your data stays in your account.", "Sign out", vm::signOut, { confirmSignOut = false }, destructive = true)
}
