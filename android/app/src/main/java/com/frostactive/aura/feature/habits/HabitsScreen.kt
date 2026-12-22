package com.frostactive.aura.feature.habits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.data.repo.SavedState
import com.frostactive.aura.data.repo.SyncUiState
import com.frostactive.aura.data.model.SyncResult
import com.frostactive.aura.domain.ble.DeviceMessages
import com.frostactive.aura.domain.habit.Habit
import com.frostactive.aura.domain.habit.HabitKind
import com.frostactive.aura.feature.assistant.AuraFab
import com.frostactive.aura.feature.assistant.AuraSheet
import com.frostactive.aura.feature.common.summary
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitsScreen(onEdit: (String) -> Unit, onConnect: () -> Unit, snackbar: SnackbarHostState, vm: HabitsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var confirmUndo by remember { mutableStateOf(false) }
    var auraOpen by remember { mutableStateOf(false) }

    LaunchedEffect(s.sync) {
        when (val r = s.sync) {
            is SyncUiState.Done -> { snackbar.showSnackbar(when (val x = r.result) {
                SyncResult.UpToDate -> "Your schedule is already up to date."
                SyncResult.Synced -> DeviceMessages.HABITS_UPDATED
                is SyncResult.NotSaved -> x.message }); vm.clearSync() }
            is SyncUiState.Failed -> { snackbar.showSnackbar(r.message); vm.clearSync() }
            else -> Unit
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { ScreenHeader("Your day", "Tap a dot on the dial to edit it", Modifier.offset(x = (-4).dp), trailing = {
                FilledTonalButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add") }
            }) }

            when (val saved = s.saved) {
                SavedState.Loading -> item { LoadingState("Loading your saved schedule…") }
                is SavedState.Error -> item { ErrorBanner(saved.message) }
                SavedState.NoDevice -> item { InfoBanner("Connect and bind your FROST Aura to load your saved schedule. You can still add habits now.", icon = Icons.Filled.BluetoothDisabled) }
                else -> Unit
            }

            item { GlassCard(contentPadding = PaddingValues(12.dp)) { DayDial(s.habits, s.now, onHabitTap = { onEdit(it.id) }) } }

            item { SectionTitle("Your habits (${s.habits.size})") }
            if (s.habits.isEmpty()) item {
                EmptyState("No habits yet", "Add hydration, stretching, medication or something that's yours.", Icons.Filled.Spa, action = { PrimaryButton("Add a habit", { adding = true }) })
            }
            items(s.habits, key = { it.id }) { h -> HabitListItem(h, onClick = { onEdit(h.id) }, onToggle = { vm.setEnabled(h.id, it) }) }
        }

        // Aura assistant button — sits above the sync bar while that is showing
        val syncBarShown = s.dirty || s.sync is SyncUiState.Running
        AuraFab(
            onClick = { auraOpen = true },
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = if (syncBarShown) 116.dp else 20.dp),
        )

        // sticky sync bar
        if (syncBarShown) Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp, shadowElevation = 12.dp,
        ) {
            Column(Modifier.padding(16.dp)) {
                val running = s.sync as? SyncUiState.Running
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (running != null) "Syncing…" else "Unsynced changes", style = MaterialTheme.typography.titleMedium)
                        Text(running?.step ?: if (s.connected) "Send them to your FROST Aura" else "Connect your device to sync", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                    }
                    if (running == null) TextButton(onClick = { confirmUndo = true }) { Text("Undo") }
                    if (running == null) PrimaryButton(if (s.connected) "Sync" else "Connect", { if (s.connected) vm.sync() else onConnect() }, icon = if (s.connected) Icons.Filled.Sync else Icons.Filled.Bluetooth)
                }
                if (running != null) { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
        }
    }

    if (auraOpen) AuraSheet(onDismiss = { auraOpen = false })

    if (confirmUndo) ConfirmDialog("Discard changes?", "Your unsynced edits will be replaced by the last synced schedule.", "Discard", vm::undo, { confirmUndo = false }, destructive = true)

    if (adding) ModalBottomSheet(onDismissRequest = { adding = false }, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text("Add a habit", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            s.addable.forEach { kind ->
                Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).clickable { adding = false; onEdit(vm.addHabit(kind)) }.padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(kind.color().copy(alpha = .16f)), contentAlignment = Alignment.Center) { Icon(kind.icon(), null, tint = kind.color()) }
                    Spacer(Modifier.width(14.dp))
                    Text(if (kind == HabitKind.CUSTOM) "Your own habit" else kind.label, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun HabitListItem(h: Habit, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    GlassCard(onClick = onClick, contentPadding = PaddingValues(16.dp), modifier = Modifier.alpha(if (h.enabled) 1f else .6f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(h.kind.color().copy(alpha = .16f)), contentAlignment = Alignment.Center) { Icon(h.kind.icon(), null, tint = h.kind.color()) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(h.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(h.times.take(3).joinToString(" · ") { it.format() } + if (h.times.size > 3) " +${h.times.size - 3}" else "", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted, maxLines = 1)
                Text(h.days.summary() + (if (h.window != null) " · ${h.streakDays}-day streak" else ""), style = MaterialTheme.typography.labelSmall, color = Frost.colors.muted, maxLines = 1)
            }
            if (h.challengeLocked) Icon(Icons.Filled.Lock, "Locked by a challenge", tint = Frost.colors.gold) else Switch(h.enabled, onToggle)
        }
    }
}



