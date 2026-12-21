package com.frostactive.aura.feature.challenges

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.domain.challenge.*
import com.frostactive.aura.feature.auth.FrostField
import com.frostactive.aura.feature.common.summary
import com.frostactive.aura.feature.device.TopBar
import com.frostactive.aura.feature.habits.*
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.Frost
import java.time.LocalDate

private fun ChallengeStatus.pill() = when (this) {
    ChallengeStatus.PENDING -> "Pending"; ChallengeStatus.ACTIVE -> "Active"; ChallengeStatus.COMPLETED -> "Finished"; ChallengeStatus.CANCELLED -> "Cancelled"
}

@Composable
fun ChallengesScreen(onNew: () -> Unit, onOpen: (String) -> Unit, snackbar: SnackbarHostState, vm: ChallengesViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var bell by remember { mutableStateOf(false) }
    val unread = s.notifications.count { it.unread }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenHeader("Challenges", "Build habits together", Modifier.offset(x = (-4).dp), trailing = {
            BadgedBox(badge = { if (unread > 0) Badge { Text("$unread") } }) { IconButton({ bell = !bell; if (!bell) vm.markAllRead() }) { Icon(Icons.Filled.Notifications, "Notifications") } }
        }) }
        if (bell) item {
            GlassCard {
                Text("Notifications", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp))
                if (s.notifications.isEmpty()) Text("You're all caught up.", color = Frost.colors.muted, style = MaterialTheme.typography.bodyMedium)
                s.notifications.forEach { n ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(n.title, style = MaterialTheme.typography.titleSmall, color = if (n.unread) Frost.colors.gold else MaterialTheme.colorScheme.onSurface)
                        Text(n.body, style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                    }
                    Divider()
                }
            }
        }
        item { PrimaryButton("Start a new challenge", onNew, Modifier.fillMaxWidth(), icon = Icons.Filled.Add) }
        if (s.invites.isNotEmpty()) {
            item { SectionTitle("Invitations") }
            items(s.invites, key = { "i" + it.challenge.id }) { InviteCard(it, busy == it.challenge.id, s.deviceReady, { vm.respond(it.challenge.id, true) }, { vm.respond(it.challenge.id, false) }) }
        }
        item { SectionTitle("Your challenges") }
        if (s.active.isEmpty()) item { GlassCard { EmptyState("No active challenges", "Challenge a friend to a 7, 14, 21 or 30-day habit.", Icons.Filled.EmojiEvents) } }
        items(s.active, key = { it.challenge.id }) { ChallengeCard(it, onOpen) }
        if (s.finished.isNotEmpty()) { item { SectionTitle("Finished") }; items(s.finished, key = { "f" + it.challenge.id }) { ChallengeCard(it, onOpen) } }
    }
}

@Composable
private fun InviteCard(i: ChallengeItem, busy: Boolean, deviceReady: Boolean, onAccept: () -> Unit, onDecline: () -> Unit) {
    val c = i.challenge
    GlassCard(accent = Frost.colors.gold) {
        Text("${c.creatorName} invited you", style = MaterialTheme.typography.labelMedium, color = Frost.colors.gold)
        Text(c.title, style = MaterialTheme.typography.headlineSmall)
        Text("${c.habit.label} · ${c.durationDays} days · ${c.startDate} → ${c.endDate}", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
        Text(c.habit.times.joinToString(" · ") { it.format() }, style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
        if (!deviceReady) { Spacer(Modifier.height(8.dp)); Text("Connect your bound Frost device to accept.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Decline", onDecline, Modifier.weight(1f), enabled = !busy)
            PrimaryButton("Accept", onAccept, Modifier.weight(1f), enabled = deviceReady, loading = busy)
        }
    }
}

@Composable
private fun ChallengeCard(i: ChallengeItem, onOpen: (String) -> Unit) {
    val c = i.challenge
    GlassCard(onClick = { onOpen(c.id) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.title, style = MaterialTheme.typography.titleLarge)
                Text("${c.habit.label} · ${c.durationDays} days", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
            }
            StatusPill(c.status.pill(), when (c.status) { ChallengeStatus.ACTIVE -> Frost.colors.success; ChallengeStatus.PENDING -> Frost.colors.gold; else -> Frost.colors.muted })
        }
        Spacer(Modifier.height(8.dp))
        Text("${c.startDate} → ${c.endDate} · ${c.acceptedIds.size} joined", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
    }
}

@Composable
fun ChallengeDetailScreen(challengeId: String, onBack: () -> Unit, vm: ChallengesViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val item = s.items.firstOrNull { it.challenge.id == challengeId }
    val standings by remember(challengeId) { vm.standings(challengeId) }.collectAsStateWithLifecycle(emptyList())
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar(item?.challenge?.title ?: "Challenge", onBack)
        if (item == null) { LoadingState(); return@Column }
        val c = item.challenge
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                GlassCard {
                    Row { StatusPill(c.status.pill(), Frost.colors.gold); Spacer(Modifier.width(8.dp)); if (!c.creatorParticipates) StatusPill("Host only", Frost.colors.muted) }
                    Spacer(Modifier.height(10.dp))
                    Text(c.habit.label, style = MaterialTheme.typography.headlineSmall)
                    Text("${c.startDate} → ${c.endDate} · ${c.durationDays} days", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
                    Text(c.habit.times.joinToString(" · ") { it.format() } + " · " + c.habit.days.map { it.replaceFirstChar(Char::uppercase) }.ifEmpty { listOf("Every day") }.joinToString(" "), style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                }
            }
            val me = item.me
            if (me != null && me.status == ParticipantStatus.ACCEPTED && me.deviceSyncStatus == "failed" && me.deviceEventId != null && s.deviceReady) item {
                ErrorBanner("This challenge isn't on your device yet.", onRetry = { vm.retryDeviceSync(c.id, me.deviceEventId) })
            }
            item { SectionTitle("Leaderboard") }
            if (standings.isEmpty()) item { GlassCard { Text("Standings appear once the challenge starts and check-ins are recorded.", color = Frost.colors.muted, style = MaterialTheme.typography.bodyMedium) } }
            items(standings, key = { it.uid }) { st ->
                GlassCard(accent = if (st.rank == 1) Frost.colors.gold else null, contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("#${st.rank}", style = MaterialTheme.typography.headlineSmall, color = if (st.rank == 1) Frost.colors.gold else Frost.colors.muted, modifier = Modifier.width(52.dp))
                        Column(Modifier.weight(1f)) {
                            Text(st.displayName + if (st.uid == s.uid) " (you)" else "", style = MaterialTheme.typography.titleMedium)
                            Text("${st.daysCompleted} days · best streak ${st.longestStreak}", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                        }
                        if (st.currentStreak > 0) Text("🔥 ${st.currentStreak}", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
    }
}

@Composable
fun NewChallengeScreen(onBack: () -> Unit, onDone: () -> Unit, vm: NewChallengeViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val d = s.current
    var picker by remember { mutableStateOf<String?>(null) }

    s.doneMessage?.let { msg ->
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            EmptyState(if (s.drafts.size == 1) "Challenge sent" else "Challenges sent", msg, Icons.Filled.EmojiEvents, action = { PrimaryButton("Done", onDone) })
        }
        return
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("New challenge · ${s.step}/3", { if (s.submitting) Unit else if (s.step > 1) vm.back() else onBack() })
        LinearProgressIndicator({ s.step / 3f }, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            s.error?.let { ErrorBanner(it) }
            s.progress?.let { p -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text(p, style = MaterialTheme.typography.bodyMedium) } }
            when (s.step) {
                1 -> {
                    Text("Design the habit", style = MaterialTheme.typography.headlineSmall)
                    DraftRail(s, vm)
                    FrostField(d.label, { v -> vm.updateDraft { it.copy(label = v.take(ChallengeConstants.MAX_LABEL)) } }, "Habit (e.g. Cold shower)", Icons.Filled.Edit, isError = d.habitError != null, supporting = d.habitError ?: "${d.label.length}/${ChallengeConstants.MAX_LABEL}")
                    FrostField(d.name, { v -> vm.updateDraft { it.copy(name = v.take(40)) } }, "Challenge name (optional)", Icons.Filled.EmojiEvents)
                    GlassCard {
                        Text("Reminder times", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            d.times.forEach { t -> InputChip(false, { picker = "t:${t.totalMinutes}" }, { Text(t.format()) }, trailingIcon = if (d.times.size > 1) ({ IconButton({ vm.updateDraft { st -> st.copy(times = st.times - t) } }, Modifier.size(18.dp)) { Icon(Icons.Filled.Close, "Remove", Modifier.size(14.dp)) } }) else null) }
                            if (d.times.size < ChallengeConstants.MAX_CUES) AssistChip({ picker = "add" }, { Text("Add") }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) })
                        }
                        Spacer(Modifier.height(12.dp)); Text("Active days", style = MaterialTheme.typography.titleSmall); Spacer(Modifier.height(8.dp))
                        WeekdayChips(d.days, { wd -> vm.updateDraft { st -> val next = if (wd in st.days) st.days - wd else st.days + wd; if (next.isEmpty()) st else st.copy(days = next) } })
                        Stepper("Stays on display", "${d.displayMin} min", { vm.updateDraft { it.copy(displayMin = (it.displayMin - 1).coerceAtLeast(1)) } }, { vm.updateDraft { it.copy(displayMin = (it.displayMin + 1).coerceAtMost(60)) } })
                    }
                    GlassCard {
                        Text("Duration", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp))
                        SegmentedTabs(ChallengeConstants.DURATION_PRESETS.map { "$it d" }, ChallengeConstants.DURATION_PRESETS.indexOf(d.durationDays), { i -> vm.updateDraft { it.copy(durationDays = ChallengeConstants.DURATION_PRESETS[i]) } })
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text("Starts", style = MaterialTheme.typography.titleSmall); Text(d.startDate.ifEmpty { "…" } + (d.endDate?.let { "  →  $it" } ?: ""), style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted) }
                            TextButton({ picker = "date" }, enabled = s.schedule != null) { Text("Change") }
                        }
                        d.scheduleError(s.schedule)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                2 -> {
                    Text("Invite friends", style = MaterialTheme.typography.headlineSmall)
                    Text("Search by the exact email your friend used for FROST Aura. They need a bound device.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
                    FrostField(s.query, { v -> vm.update { it.copy(query = v) } }, "Friend's email", Icons.Filled.Email, keyboardType = KeyboardType.Email, onDone = vm::search,
                        trailing = { IconButton(vm::search) { Icon(Icons.Filled.Search, "Search") } })
                    if (s.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                    s.results.forEach { u ->
                        val on = s.selected.any { it.uid == u.uid }
                        GlassCard(onClick = { vm.toggle(u) }, accent = if (on) Frost.colors.gold else null, contentPadding = PaddingValues(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(u.name.ifBlank { u.email }, style = MaterialTheme.typography.titleMedium); Text(u.email, style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted) }
                                Icon(if (on) Icons.Filled.CheckCircle else Icons.Filled.AddCircleOutline, null, tint = if (on) Frost.colors.gold else Frost.colors.muted)
                            }
                        }
                    }
                    if (s.selected.isNotEmpty()) { SectionTitle("Invited (${s.selected.size}/${ChallengeConstants.MAX_INVITEES})"); s.selected.forEach { Text("• ${it.name.ifBlank { it.email }}", style = MaterialTheme.typography.bodyMedium) } }
                    GlassCard {
                        Text("Your participation", style = MaterialTheme.typography.titleMedium)
                        Text("Include me: you compete and the challenge syncs to your connected, bound device. Off: you host and watch the leaderboard.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                        s.drafts.forEach { dr ->
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(dr.title, style = MaterialTheme.typography.titleSmall); Text(if (dr.includeMe) "Include me" else "Host only", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted) }
                                Switch(dr.includeMe, { v -> vm.setIncludeMe(dr.id, v) }, enabled = !s.locked && !s.submitting)
                            }
                        }
                        if (s.includesMe && !s.deviceReady) Text("Connect your bound Frost device, or switch every challenge to Host only.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    }
                    if (s.drafts.size > 1) Text("Friends you pick are invited to every challenge in this batch.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                }
                else -> {
                    Text("Review & send", style = MaterialTheme.typography.headlineSmall)
                    if (s.drafts.size > 1) Text("Reviewing ${s.drafts.size} challenges in this send.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
                    s.drafts.forEach { dr ->
                        GlassCard(accent = if (dr.id in s.sentIds) Frost.colors.gold else null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(dr.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                                if (dr.id in s.sentIds) StatusPill("Sent", Frost.colors.gold)
                            }
                            Text("${dr.label} · ${dr.times.joinToString(" · ") { it.format() }}", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
                            Text(dr.days.summary(), style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                            Spacer(Modifier.height(8.dp))
                            Text("${dr.startDate} → ${dr.endDate} (${dr.durationDays} active days)", style = MaterialTheme.typography.bodyMedium)
                            Text(if (dr.includeMe) "You're competing" else "You're hosting only", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                        }
                    }
                    Text("Friends: " + s.selected.joinToString { it.name.ifBlank { it.email } }, style = MaterialTheme.typography.bodyMedium)
                    InfoBanner("Friends are notified and must accept on or before the first reminder. The challenge starts once at least one friend accepts.", icon = Icons.Filled.Info)
                }
            }
        }
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when (s.step) {
                1 -> PrimaryButton("Next", vm::next, Modifier.fillMaxWidth(), enabled = s.step1Valid)
                2 -> PrimaryButton(if (s.drafts.size == 1) "Review" else "Review ${s.drafts.size} challenges", vm::next, Modifier.fillMaxWidth(), enabled = s.step2Valid)
                else -> PrimaryButton(if (s.locked) "Retry send" else if (s.drafts.size == 1) "Send challenge" else "Send all ${s.drafts.size} challenges", vm::sendAll, Modifier.fillMaxWidth(), enabled = s.step1Valid && s.step2Valid, loading = s.submitting, icon = Icons.Filled.Send)
            }
        }
    }

    picker?.let { p ->
        when {
            p == "add" -> TimePickerDialog(ScheduleGap(d.times), { picker = null }) { t -> vm.updateDraft { it.copy(times = (it.times + t).distinct().sortedBy { x -> x.totalMinutes }.take(ChallengeConstants.MAX_CUES)) } }
            p.startsWith("t:") -> { val from = com.frostactive.aura.domain.model.TimeOfDay.ofMinutes(p.removePrefix("t:").toInt())
                TimePickerDialog(from, { picker = null }) { t -> vm.updateDraft { it.copy(times = (it.times.map { x -> if (x == from) t else x }).distinct().sortedBy { x -> x.totalMinutes }) } } }
            p == "date" -> DatePickerDialogCompat(runCatching { LocalDate.parse(d.startDate) }.getOrNull(), { picker = null }, { date -> vm.updateDraft { it.copy(startDate = date.toString()) } }, minDate = s.schedule?.today?.let { runCatching { LocalDate.parse(it) }.getOrNull() })
        }
    }
}

/** "Your Challenges" rail (web `ChallengeDraftRail`): pick, add or delete unsent drafts in this batch. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftRail(s: NewChallengeState, vm: NewChallengeViewModel) {
    val editable = !s.locked && !s.submitting
    GlassCard(contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Your challenges", style = MaterialTheme.typography.titleMedium)
                Text("${s.drafts.size} ${if (s.drafts.size == 1) "draft" else "drafts"} · sent together to the same friends", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
            }
            TextButton(vm::addDraft, enabled = editable) { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Add") }
        }
        if (s.drafts.size > 1) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                s.drafts.forEachIndexed { i, dr ->
                    val incomplete = !dr.valid(s.schedule)
                    FilterChip(
                        selected = dr.id == s.current.id, onClick = { vm.selectDraft(dr.id) }, enabled = !s.submitting,
                        label = { Text("${(i + 1).toString().padStart(2, '0')}  ${dr.title}" + if (incomplete) " · draft" else "", maxLines = 1) },
                        trailingIcon = if (editable) ({ IconButton({ vm.removeDraft(dr.id) }, Modifier.size(18.dp)) { Icon(Icons.Filled.Close, "Delete ${dr.title} draft", Modifier.size(14.dp)) } }) else null,
                    )
                }
            }
        }
    }
}

private fun ScheduleGap(times: List<com.frostactive.aura.domain.model.TimeOfDay>) = com.frostactive.aura.domain.schedule.ScheduleEdits.gapTime(times)
