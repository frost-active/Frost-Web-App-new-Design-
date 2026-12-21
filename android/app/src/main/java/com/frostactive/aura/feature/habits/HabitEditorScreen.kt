package com.frostactive.aura.feature.habits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.domain.habit.HabitKind
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.domain.music.MusicCategory
import com.frostactive.aura.domain.schedule.CustomType
import com.frostactive.aura.domain.schedule.ScheduleEdits
import com.frostactive.aura.feature.auth.FrostField
import com.frostactive.aura.feature.device.TopBar
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.*
import java.time.LocalDate

@Composable
fun HabitEditorScreen(habitId: String, onBack: () -> Unit, vm: HabitsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val habit = s.habits.firstOrNull { it.id == habitId }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickingFor by remember { mutableStateOf<TimeOfDay?>(null) }   // existing cue being changed
    var addingCue by remember { mutableStateOf(false) }
    var datePicker by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(habit?.name ?: "Habit", onBack, actions = {
            if (habit != null && !habit.challengeLocked) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.DeleteOutline, "Remove habit") }
        })
        if (habit == null) { EmptyState("Habit not found", "It may have been removed.", action = { SecondaryButton("Back", onBack) }); return@Column }
        val sched = s.schedule
        val locked = habit.challengeLocked
        val kind = habit.kind
        val color = kind.color()

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (locked) InfoBanner("This habit belongs to a challenge and is locked until the challenge ends.", icon = Icons.Filled.Lock)

            GlassCard(accent = color) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(kind.icon(), null, tint = color, modifier = Modifier.size(28.dp)); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(habit.name, style = MaterialTheme.typography.headlineSmall)
                        Text("Active · ${habit.streakDays}-day streak", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                    }
                    Switch(habit.enabled, { vm.setEnabled(habit.id, it) }, enabled = !locked)
                }
            }

            if (kind == HabitKind.MEDS || kind == HabitKind.CUSTOM) {
                FrostField(ScheduleEdits.labelOf(sched, habit.id), { vm.setLabel(habit.id, it) }, if (kind == HabitKind.MEDS) "Medicine name" else "Habit name", Icons.Filled.Edit, enabled = !locked, supporting = "Up to ${ScheduleEdits.MAX_LABEL} characters")
            }

            // ----- reminder times
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (kind == HabitKind.MEDS) "Doses" else if (ScheduleEdits.maxCues(habit.id) == 1) "Time" else "Reminder times", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (!locked && habit.times.size < ScheduleEdits.maxCues(habit.id)) TextButton(onClick = { addingCue = true }) { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Add") }
                }
                Spacer(Modifier.height(6.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    habit.times.forEach { t ->
                        InputChip(selected = false, onClick = { if (!locked) pickingFor = t }, label = { Text(t.format(), style = MaterialTheme.typography.titleSmall) },
                            trailingIcon = if (!locked && habit.times.size > 1) ({ Icon(Icons.Filled.Close, "Remove ${t.format()}", Modifier.size(16.dp).clickableNoRipple { vm.removeCue(habit.id, t) }) }) else null)
                    }
                }
                if (kind == HabitKind.WATER || kind == HabitKind.STRETCH || kind == HabitKind.EYE || kind == HabitKind.WALK)
                    Text("${habit.times.size} reminder${if (habit.times.size == 1) "" else "s"} a day", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted, modifier = Modifier.padding(top = 8.dp))
            }

            // ----- kind-specific
            when (kind) {
                HabitKind.WATER -> GlassCard {
                    Stepper("Daily goal", "${sched.goalMl} ml", { vm.setGoal(sched.goalMl - 100) }, { vm.setGoal(sched.goalMl + 100) }, hint = "0 – 6000 ml, in 100 ml steps")
                }
                HabitKind.POMODORO -> GlassCard {
                    val p = sched.pomodoro
                    Stepper("Focus", "${p.focusMin} min", { vm.setPomodoro(focus = p.focusMin - 5) }, { vm.setPomodoro(focus = p.focusMin + 5) })
                    Stepper("Break", "${p.breakMin} min", { vm.setPomodoro(brk = p.breakMin - 5) }, { vm.setPomodoro(brk = p.breakMin + 5) })
                    Stepper("Cycles", "${p.cycles}", { vm.setPomodoro(cycles = p.cycles - 1) }, { vm.setPomodoro(cycles = p.cycles + 1) }, hint = "Each session lasts ${p.sessionMinutes} min")
                }
                HabitKind.CLEAN -> GlassCard {
                    val d = sched.bottleClean.intervalDays
                    Stepper("Clean every", if (d == 1) "day" else "$d days", { vm.setBottleInterval(d - 1) }, { vm.setBottleInterval(d + 1) })
                }
                HabitKind.MEDS -> GlassCard {
                    val med = sched.medication.medicines.firstOrNull { "meds:${it.id}" == habit.id }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("Start date", style = MaterialTheme.typography.titleSmall); Text(med?.start?.toString() ?: "Today", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted) }
                        TextButton(onClick = { datePicker = "med" }, enabled = !locked) { Text("Change") }
                    }
                }
                HabitKind.CUSTOM -> GlassCard {
                    val ev = sched.custom.events.firstOrNull { "custom:${it.id}" == habit.id }
                    val oneOff = ev?.type == CustomType.ABSOLUTE
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("One-time reminder", style = MaterialTheme.typography.titleSmall); Text("Only on a specific date", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted) }
                        Switch(oneOff, { vm.setOneOff(habit.id, it) }, enabled = !locked)
                    }
                    if (oneOff) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(ev?.date?.toString() ?: LocalDate.now().toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { datePicker = "custom" }, enabled = !locked) { Text("Pick date") }
                    }
                }
                else -> Unit
            }

            // ----- device music (web: MusicCatalogField in HabitEditor)
            musicCategoryOf(kind)?.let { cat ->
                MusicLibraryCard(cat, ScheduleEdits.musicTracksOf(sched, cat), { vm.setMusicTracks(cat, it) }, enabled = !locked)
            }

            // ----- how long on screen
            GlassCard {
                val dur = ScheduleEdits.durationMinutesOf(sched, habit.id)
                val label = when (kind) { HabitKind.MEDITATION, HabitKind.HEALING -> "Session length"; HabitKind.POMODORO -> "Session length"; else -> "Stays on display" }
                if (kind != HabitKind.POMODORO) Stepper(label, "$dur min", { vm.setDuration(habit.id, dur - if (kind == HabitKind.MEDITATION || kind == HabitKind.HEALING) 5 else 1) }, { vm.setDuration(habit.id, dur + if (kind == HabitKind.MEDITATION || kind == HabitKind.HEALING) 5 else 1) }, enabled = !locked)
                else Text("$label: $dur min", style = MaterialTheme.typography.titleSmall)
            }

            // ----- days + streak
            val oneOffCustom = kind == HabitKind.CUSTOM && sched.custom.events.firstOrNull { "custom:${it.id}" == habit.id }?.type == CustomType.ABSOLUTE
            if (!oneOffCustom && kind != HabitKind.CLEAN) GlassCard {
                Text("Active days", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(10.dp))
                WeekdayChips(habit.days, { vm.toggleDay(habit.id, it) }, enabled = !locked)
            }
            if (!oneOffCustom && kind != HabitKind.HEALING) GlassCard {
                val n = ScheduleEdits.streakDaysOf(sched, habit.id)
                Stepper("Streak length", "$n days", { vm.setStreak(habit.id, n - 1) }, { vm.setStreak(habit.id, n + 1) }, enabled = !locked, hint = "How many active days this habit runs after syncing (1 – 90)")
            }
            Spacer(Modifier.height(32.dp))
        }

        pickingFor?.let { from -> TimePickerDialog(from, { pickingFor = null }) { vm.changeCue(habit.id, from, it) } }
        if (addingCue) TimePickerDialog(ScheduleEdits.gapTime(habit.times), { addingCue = false }) { vm.setTimes(habit.id, habit.times + it) }
        when (datePicker) {
            "med" -> DatePickerDialogCompat(sched.medication.medicines.firstOrNull { "meds:${it.id}" == habit.id }?.start, { datePicker = null }, { vm.setMedStart(habit.id, it) })
            "custom" -> DatePickerDialogCompat(sched.custom.events.firstOrNull { "custom:${it.id}" == habit.id }?.date, { datePicker = null }, { vm.setCustomDate(habit.id, it) }, minDate = LocalDate.now())
        }
        if (confirmDelete) ConfirmDialog("Remove ${habit.name}?", "It will be removed from your day. Sync to apply this on your device.", "Remove", { vm.remove(habit.id); onBack() }, { confirmDelete = false }, destructive = true)
    }
}

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick))

private fun musicCategoryOf(kind: HabitKind): MusicCategory? = when (kind) {
    HabitKind.POMODORO -> MusicCategory.POMODORO
    HabitKind.MEDITATION -> MusicCategory.MEDITATION
    HabitKind.HEALING -> MusicCategory.HEALING
    else -> null
}
