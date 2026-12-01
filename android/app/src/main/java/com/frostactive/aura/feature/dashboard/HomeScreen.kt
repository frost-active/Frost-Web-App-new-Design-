package com.frostactive.aura.feature.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.frostactive.aura.domain.habit.HabitKind
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.data.ble.ConnectionState
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.feature.common.greeting
import com.frostactive.aura.feature.common.minutesLabel
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.*
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onProfile: () -> Unit, onDevice: () -> Unit, onHabits: () -> Unit, onHydration: () -> Unit, onChallenges: () -> Unit,
    onHabitClick: (String) -> Unit, vm: HomeViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { scope.launch { refreshing = true; vm.refreshStats(); refreshing = false } },
    ) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(greeting(LocalTime.now().hour), style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
                        Text(s.user?.shownName ?: "", style = MaterialTheme.typography.headlineLarge, maxLines = 1)
                    }
                    BadgedBox(badge = { if (s.unread > 0) Badge { Text("${s.unread}") } }) {
                        IconButton(onClick = onChallenges) { Icon(Icons.Filled.Notifications, "Notifications") }
                    }
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(Frost.colors.goldSoft).clickable(onClick = onProfile),
                        contentAlignment = Alignment.Center,
                    ) { Text((s.user?.shownName?.firstOrNull() ?: 'F').uppercase(), style = MaterialTheme.typography.titleMedium, color = Frost.colors.gold) }
                }
            }

            item { DeviceStrip(s, onDevice) }
            if (s.dirty) item { InfoBanner("You have changes that aren't on your device yet. Open Habits and tap Sync.", icon = Icons.Filled.SyncProblem) }
            s.scheduleError?.let { item { ErrorBanner(it) } }

            if (s.loadingSchedule && !s.hasSchedule) item { LoadingState("Loading your day…") }
            else if (s.today.isEmpty() && !s.hasSchedule) item {
                GlassCard {
                    EmptyState(
                        "Let's build your day", if (s.binding is BindingState.Owned || s.connection is ConnectionState.Ready)
                            "Add your first habits, then sync them to your FROST Aura." else "Connect your FROST Aura, then add your first habits.",
                        Icons.Filled.AutoAwesome,
                        action = { PrimaryButton(if (s.connection is ConnectionState.Ready) "Add habits" else "Connect device", if (s.connection is ConnectionState.Ready) onHabits else onDevice) },
                    )
                }
            } else {
                item { OverviewCard(s, onHydration) }
                s.next?.let { cue -> item { NextCueCard(cue.habit.name, cue.time.format(), minutesLabel(s.minutesToNext), cue.habit.kind) } }
                item { SectionTitle("Today", action = { TextButton(onClick = onHabits) { Text("All habits") } }) }
                if (s.today.isEmpty()) item { Text("Nothing scheduled for today. Enjoy the quiet.", color = Frost.colors.muted, style = MaterialTheme.typography.bodyMedium) }
                items(s.today, key = { it.habit.id }) { p -> HabitRow(p, onClick = { onHabitClick(p.habit.id) }) }
            }
        }
    }
}

@Composable
private fun DeviceStrip(s: HomeUiState, onDevice: () -> Unit) {
    val (label, color) = when (val c = s.connection) {
        is ConnectionState.Ready -> "Connected · ${c.device.name ?: "FROST"}" to Frost.colors.success
        is ConnectionState.Connecting, is ConnectionState.Handshaking -> "Connecting…" to Frost.colors.gold
        is ConnectionState.Recovering -> "Reconnecting…" to Frost.colors.warning
        else -> "Device not connected" to Frost.colors.muted
    }
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(color.copy(alpha = .1f)).clickable(onClick = onDevice).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (s.connection is ConnectionState.Ready) Icons.Filled.BluetoothConnected else Icons.Filled.BluetoothDisabled, null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.weight(1f))
        if (s.updateAvailable) StatusPill("Update", Frost.colors.gold)
        Icon(Icons.Filled.ChevronRight, null, tint = color)
    }
}

@Composable
private fun OverviewCard(s: HomeUiState, onHydration: () -> Unit) {
    GlassCard(contentPadding = PaddingValues(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRing(s.adherenceToday, size = 150.dp, stroke = 13.dp, description = "Today's adherence ${(s.adherenceToday * 100).toInt()} percent") {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${(s.adherenceToday * 100).toInt()}%", style = MaterialTheme.typography.displaySmall)
                    Text("TODAY", style = MaterialTheme.typography.labelSmall, color = Frost.colors.muted)
                }
            }
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.clickable(onClick = onHydration)) {
                    Text("HYDRATION", style = MaterialTheme.typography.labelSmall, color = Frost.colors.muted)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${s.hydrationMl}", style = MaterialTheme.typography.headlineMedium, color = HabitKind.WATER.color())
                        Text(" / ${s.hydrationGoal} ml", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted, modifier = Modifier.padding(bottom = 4.dp))
                    }
                    LinearProgressIndicator(
                        progress = { (s.hydrationMl.toFloat() / s.hydrationGoal.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = HabitKind.WATER.color(), trackColor = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
                Column {
                    Text("BEST STREAK", style = MaterialTheme.typography.labelSmall, color = Frost.colors.muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.LocalFireDepartment, null, tint = Frost.colors.gold, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("${s.bestStreak} days", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        if (!s.hasAckData) {
            Spacer(Modifier.height(14.dp))
            Text("Pull down to sync today's progress from your FROST Aura.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun NextCueCard(name: String, time: String, `in`: String, kind: com.frostactive.aura.domain.habit.HabitKind) {
    GlassCard(accent = kind.color()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(kind.color().copy(alpha = .18f)), contentAlignment = Alignment.Center) { Icon(kind.icon(), null, tint = kind.color()) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("NEXT REMINDER", style = MaterialTheme.typography.labelSmall, color = Frost.colors.muted)
                Text(name, style = MaterialTheme.typography.titleLarge)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(time, style = MaterialTheme.typography.headlineSmall)
                Text(`in`, style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
            }
        }
    }
}

@Composable
fun HabitRow(p: HabitProgress, onClick: () -> Unit) {
    val kind = p.habit.kind
    GlassCard(onClick = onClick, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(kind.color().copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                Icon(if (p.complete) Icons.Filled.Check else kind.icon(), null, tint = kind.color())
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(p.habit.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    p.habit.times.take(4).joinToString(" · ") { it.format() } + if (p.habit.times.size > 4) " +${p.habit.times.size - 4}" else "",
                    style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted, maxLines = 1,
                )
            }
            if (p.tracked) Column(horizontalAlignment = Alignment.End) {
                Text(if (kind == com.frostactive.aura.domain.habit.HabitKind.WATER) "${p.done} ml" else "${p.done}/${p.habit.target}", style = MaterialTheme.typography.titleSmall, color = if (p.complete) Frost.colors.success else MaterialTheme.colorScheme.onSurface)
                if (p.streak > 0) Text("🔥 ${p.streak}", style = MaterialTheme.typography.bodySmall, color = Frost.colors.gold)
            }
        }
        if (p.tracked) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator({ p.fraction }, Modifier.fillMaxWidth().height(5.dp).clip(CircleShape), color = kind.color(), trackColor = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}
