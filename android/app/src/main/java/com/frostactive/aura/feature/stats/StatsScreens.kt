package com.frostactive.aura.feature.stats

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.domain.habit.HabitKind
import com.frostactive.aura.domain.stats.*
import com.frostactive.aura.feature.device.TopBar
import com.frostactive.aura.feature.habits.Stepper
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.*
import kotlinx.coroutines.launch

private val RangeLabels = listOf("Day", "Week", "Month")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsScreen(onOpenCategory: (HabitKind) -> Unit, onReports: () -> Unit, onAchievements: () -> Unit, onHydration: () -> Unit, vm: StatsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    PullToRefreshBox(isRefreshing = s.busy, onRefresh = vm::refresh) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { ScreenHeader("Insights", "How your habits are going", Modifier.offset(x = (-4).dp)) }
            item { SegmentedTabs(RangeLabels, s.range.ordinal, { vm.setRange(StatsRange.entries[it]) }) }
            s.error?.let { item { ErrorBanner(it) } }
            if (!s.hasData) item {
                GlassCard { EmptyState("No statistics yet", if (s.connected) "Pull down to read today's progress from your FROST Aura." else "Connect your FROST Aura to see your progress here.", Icons.Filled.Insights) }
            } else {
                item {
                    GlassCard(contentPadding = PaddingValues(24.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ProgressRing(s.overall.rate.toFloat(), size = 140.dp, stroke = 12.dp, description = "Adherence ${(s.overall.rate * 100).toInt()} percent") {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("${Math.round(s.overall.rate * 100)}%", style = MaterialTheme.typography.displaySmall)
                                    Text("ADHERENCE", style = MaterialTheme.typography.labelSmall, color = Frost.colors.muted)
                                }
                            }
                            Spacer(Modifier.width(20.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${s.overall.done} of ${s.overall.due}", style = MaterialTheme.typography.titleLarge)
                                Text("reminders acknowledged", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                                if (s.overall.miss > 0) StatusPill("${s.overall.miss} missed", MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                item { HydrationSummaryCard(s, onHydration) }
                item { SectionTitle("By habit") }
                items(s.categories.filter { it.category != StatCategory.WATER && (it.active || it.stat.due > 0) }, key = { it.category }) { row ->
                    GlassCard(onClick = { onOpenCategory(row.kind) }, contentPadding = PaddingValues(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(row.kind.icon(), null, tint = row.kind.color()); Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.category.label, style = MaterialTheme.typography.titleMedium)
                                Text(if (row.stat.due == 0) "No reminders in this period" else "${row.stat.done} of ${row.stat.due} acknowledged", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                            }
                            Text("${Math.round(row.stat.rate * 100)}%", style = MaterialTheme.typography.titleLarge, color = tier(row.stat.rate))
                        }
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator({ row.stat.rate.toFloat() }, Modifier.fillMaxWidth().height(5.dp).clip(CircleShape), color = row.kind.color(), trackColor = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SecondaryButton("Report", onReports, Modifier.weight(1f), icon = Icons.Filled.Description)
                        SecondaryButton("Achievements", onAchievements, Modifier.weight(1f), icon = Icons.Filled.EmojiEvents)
                    }
                }
            }
        }
    }
}

@Composable
private fun tier(rate: Double): Color = when { rate >= .75 -> Frost.colors.success; rate >= .45 -> Frost.colors.warning; else -> MaterialTheme.colorScheme.error }

@Composable
private fun HydrationSummaryCard(s: StatsUiState, onOpen: () -> Unit) {
    val h = s.hydration
    GlassCard(onClick = onOpen, accent = HabitKind.WATER.color()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.WaterDrop, null, tint = HabitKind.WATER.color()); Spacer(Modifier.width(10.dp))
            Text("Hydration", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("${h.total} / ${h.periodGoal} ml", style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(14.dp))
        if (h.series.isNotEmpty()) BarChart(
            h.series.map { it.toFloat() }, h.dates.map { if (s.range == StatsRange.DAY) "today" else it.drop(5) }, threshold = h.dailyGoal.toFloat(),
            barColor = HabitKind.WATER.color(), height = 110.dp,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill("${h.goalMetDays}/${h.series.size} goal days", Frost.colors.gold)
            StatusPill("🔥 ${h.streak} day streak", Frost.colors.gold)
        }
    }
}

@Composable
fun HydrationScreen(onBack: () -> Unit, onEdit: () -> Unit, snackbar: SnackbarHostState, vm: StatsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val goal = s.goalMl
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Hydration", onBack, actions = { IconButton(onClick = onEdit) { Icon(Icons.Filled.Schedule, "Edit reminders") } })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                GlassCard(contentPadding = PaddingValues(24.dp)) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { WaterGlass((s.todayMl.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f), HabitKind.WATER.color()) }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
                        Text("${s.todayMl}", style = MaterialTheme.typography.displayMedium, color = HabitKind.WATER.color())
                        Text(" / $goal ml today", style = MaterialTheme.typography.bodyLarge, color = Frost.colors.muted, modifier = Modifier.padding(bottom = 8.dp))
                    }
                }
            }
            item { SegmentedTabs(RangeLabels, s.range.ordinal, { vm.setRange(StatsRange.entries[it]) }) }
            item { HydrationSummaryCard(s, {}) }
            item {
                GlassCard {
                    Stepper("Daily goal", "$goal ml", { vm.applyGoal(goal - 100) { m -> scope.launch { snackbar.showSnackbar(m) } } },
                        { vm.applyGoal(goal + 100) { m -> scope.launch { snackbar.showSnackbar(m) } } }, hint = "Saved to your device and account")
                }
            }
            if (!s.connected) item { InfoBanner("Connect your device to send a new goal to it right away.", icon = Icons.Filled.BluetoothDisabled) }
        }
    }
}

@Composable
private fun WaterGlass(fill: Float, color: Color) {
    val outline = MaterialTheme.colorScheme.outline
    val animated by androidx.compose.animation.core.animateFloatAsState(fill, androidx.compose.animation.core.tween(1200), label = "glass")
    Canvas(Modifier.size(width = 120.dp, height = 160.dp)) {
        val w = size.width; val h = size.height; val inset = w * 0.12f
        val glass = Path().apply { moveTo(0f, 0f); lineTo(w, 0f); lineTo(w - inset, h); lineTo(inset, h); close() }
        clipPath(glass) {
            drawRect(color.copy(alpha = .08f))
            val top = h * (1 - animated)
            drawRect(Brush_vertical(color), Offset(0f, top), androidx.compose.ui.geometry.Size(w, h - top))
        }
        drawPath(glass, outline, style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
    }
}

private fun Brush_vertical(color: Color) = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(color.copy(alpha = .75f), color))

@Composable
fun WellnessScreen(kind: HabitKind, onBack: () -> Unit, onEdit: (String) -> Unit, vm: StatsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val cat = StatCategory.entries.firstOrNull { it.habitKind() == kind }
    val row = s.categories.firstOrNull { it.category == cat }
    val habit = s.habits.firstOrNull { it.kind == kind }
    val acks = s.records.map { r -> cat?.ack(r)?.toFloat() ?: 0f }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(kind.label, onBack, actions = { if (habit != null) IconButton(onClick = { onEdit(habit.id) }) { Icon(Icons.Filled.Schedule, "Edit reminders") } })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { SegmentedTabs(RangeLabels, s.range.ordinal, { vm.setRange(StatsRange.entries[it]) }) }
            item {
                GlassCard(accent = kind.color(), contentPadding = PaddingValues(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProgressRing((row?.stat?.rate ?: 0.0).toFloat(), size = 120.dp, color = kind.color()) {
                            Text("${Math.round((row?.stat?.rate ?: 0.0) * 100)}%", style = MaterialTheme.typography.headlineMedium)
                        }
                        Spacer(Modifier.width(20.dp))
                        Column {
                            Text("${row?.stat?.done ?: 0} done", style = MaterialTheme.typography.titleLarge)
                            Text("${row?.stat?.miss ?: 0} missed", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
                            habit?.let { Text("${it.times.size} reminder${if (it.times.size == 1) "" else "s"} a day", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted) }
                        }
                    }
                }
            }
            if (acks.isNotEmpty()) item { GlassCard { Text("Acknowledged per day", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(12.dp)); BarChart(acks, s.records.map { it.date.drop(5) }, barColor = kind.color()) } }
            else item { GlassCard { EmptyState("No data in this period", "Sync your FROST Aura to see your ${kind.label.lowercase()} history.", kind.icon()) } }
            if (habit == null) item { InfoBanner("${kind.label} isn't on your day yet. Add it from Habits.", icon = Icons.Filled.Info) }
        }
    }
}

@Composable
fun ReportsScreen(onBack: () -> Unit, vm: StatsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Reports", onBack)
        Column(Modifier.weight(1f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SegmentedTabs(RangeLabels, s.range.ordinal, { vm.setRange(StatsRange.entries[it]) })
            GlassCard {
                Text(s.report.title, style = MaterialTheme.typography.titleLarge); Spacer(Modifier.height(10.dp))
                s.report.lines.forEach { Text(it.ifEmpty { " " }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface) }
            }
            PrimaryButton("Share report", {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s.report.asText()), "Share report"))
            }, Modifier.fillMaxWidth(), enabled = s.hasData, icon = Icons.Filled.Share)
        }
    }
}

@Composable
fun AchievementsScreen(onBack: () -> Unit, vm: StatsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Achievements", onBack)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("${s.achievements.count { it.unlocked }} of ${s.achievements.size} unlocked", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted) }
            items(s.achievements, key = { it.id }) { a ->
                GlassCard(accent = if (a.unlocked) Frost.colors.gold else null, contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(if (a.unlocked) Frost.colors.goldSoft else MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            Icon(if (a.unlocked) Icons.Filled.EmojiEvents else Icons.Filled.Lock, null, tint = if (a.unlocked) Frost.colors.gold else Frost.colors.muted)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.title, style = MaterialTheme.typography.titleMedium)
                            Text(a.description, style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                            if (!a.unlocked) { Spacer(Modifier.height(8.dp)); LinearProgressIndicator({ a.progress }, Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)) }
                        }
                    }
                }
            }
        }
    }
}
