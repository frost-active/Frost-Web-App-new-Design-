package com.frostactive.aura.feature.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.data.repo.SyncUiState
import com.frostactive.aura.domain.ble.DeviceMessages
import com.frostactive.aura.domain.habit.HabitKind
import com.frostactive.aura.feature.device.DeviceViewModel
import com.frostactive.aura.feature.habits.HabitsViewModel
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.Frost
import com.frostactive.aura.ui.theme.icon

private const val CONNECT = 0
private const val HABITS = 1
private const val READY = 2

/** First use, after the "how it works" screens (FR-APP-01): connect Aura, choose habits, send them. Every step can be skipped. */
@Composable
fun SetupScreen(
    onScan: () -> Unit, onFinished: () -> Unit, snackbar: SnackbarHostState,
    device: DeviceViewModel = hiltViewModel(), habits: HabitsViewModel = hiltViewModel(),
) {
    var step by rememberSaveable { mutableIntStateOf(CONNECT) }
    var chosen by rememberSaveable { mutableStateOf(listOf(HabitKind.WATER.name)) }
    val connected by device.device.collectAsStateWithLifecycle()
    val binding by device.binding.collectAsStateWithLifecycle()
    val busy by device.busy.collectAsStateWithLifecycle()
    val state by habits.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { device.messages.collect { snackbar.showSnackbar(it) } }
    // Stay until Aura has the habits: leaving earlier would stop the transfer. "Your day" then shows the result.
    LaunchedEffect(state.sync) { if (step == READY && state.sync is SyncUiState.Done) onFinished() }
    BackHandler { if (step == CONNECT) onFinished() else step-- }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onFinished) { Text("Set up later", color = Frost.colors.muted) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            when (step) {
                CONNECT -> {
                    Text("Connect to Aura", style = MaterialTheme.typography.headlineLarge)
                    Body("Plug Aura in and keep it close. Accept the pairing request if your phone shows one. There is no code to type.")
                    if (connected != null) StatusPill(DeviceMessages.CONNECTED, Frost.colors.success, icon = Icons.Filled.BluetoothConnected)
                    if (connected != null && binding is BindingState.Unbound) GlassCard(accent = Frost.colors.gold) {
                        Text("Link Aura to your account", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(6.dp))
                        Body("Only you can then change its habits and see your history.")
                        Spacer(Modifier.height(14.dp))
                        PrimaryButton("Link Aura", device::bind, Modifier.fillMaxWidth(), loading = busy == "Binding device…")
                    }
                    if (connected != null && binding is BindingState.OtherAccount) ErrorBanner("This Aura is linked to another account. Sign in with that account to use it.")
                }
                HABITS -> {
                    Text("What should Aura remind you of?", style = MaterialTheme.typography.headlineLarge)
                    Body("Pick what you need. You can change the times and add more later.")
                    HabitKind.entries.filter { it != HabitKind.CUSTOM }.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { kind ->
                                val on = kind.name in chosen
                                FilterChip(on, { chosen = if (on) chosen - kind.name else chosen + kind.name },
                                    label = { Text(kind.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 14.dp)) },
                                    leadingIcon = { Icon(if (on) Icons.Filled.Check else kind.icon(), null, Modifier.size(20.dp)) }, modifier = Modifier.weight(1f))
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                else -> {
                    Text("Your habits are ready", style = MaterialTheme.typography.headlineLarge)
                    Body(if (connected != null) "Send them to Aura now, or look at the times first and tap Sync when you are happy."
                        else "Check the times, then connect Aura and tap Sync to send them.")
                    (state.sync as? SyncUiState.Failed)?.let { ErrorBanner(it.message) }
                }
            }
        }
        Column(Modifier.padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            when (step) {
                CONNECT -> if (connected != null) PrimaryButton("Next", { step = HABITS }, Modifier.fillMaxWidth())
                else {
                    PrimaryButton("Connect", onScan, Modifier.fillMaxWidth(), icon = Icons.Filled.Bluetooth)
                    TextButton(onClick = { step = HABITS }) { Text("Not now", color = Frost.colors.muted) }
                }
                HABITS -> PrimaryButton("Add habits", {
                    val listed = state.habits.map { it.kind.name }   // someone who goes back does not get a habit twice
                    chosen.filter { it !in listed }.forEach { habits.addHabit(HabitKind.valueOf(it)) }
                    step = READY
                }, Modifier.fillMaxWidth(), enabled = chosen.isNotEmpty())
                else -> {
                    if (connected != null) PrimaryButton("Send to Aura", { habits.clearSync(); habits.sync() }, Modifier.fillMaxWidth(), loading = state.sync is SyncUiState.Running, icon = Icons.Filled.Sync)
                    if (connected != null) SecondaryButton("See my day", onFinished, Modifier.fillMaxWidth())
                    else PrimaryButton("See my day", onFinished, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = Frost.colors.muted)
