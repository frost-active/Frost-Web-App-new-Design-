package com.frostactive.aura.feature.device

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.feature.auth.FrostField
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.Frost
import kotlin.math.roundToInt

/** Shared frame: top bar, snackbar for device messages, busy indicator and the reply sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceSubScreen(title: String, onBack: () -> Unit, vm: DeviceViewModel, content: @Composable ColumnScope.(busy: String?, connected: Boolean) -> Unit) {
    val busy by vm.busy.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()
    val reply by vm.reply.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            TopBar(title, onBack)
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (device == null) InfoBanner("Connect your FROST device to use this.", icon = Icons.Filled.BluetoothDisabled)
                content(busy, device != null)
                Spacer(Modifier.height(24.dp))
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp))
    }
    reply?.let { r ->
        ModalBottomSheet(onDismissRequest = vm::dismissReply, containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(r.title, style = MaterialTheme.typography.headlineSmall)
                r.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted) }
            }
        }
    }
}

@Composable
fun RenameScreen(onBack: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    val doc by vm.deviceDoc.collectAsStateWithLifecycle()
    var name by remember(doc.deviceName) { mutableStateOf(doc.deviceName ?: "") }
    DeviceSubScreen("Rename device", onBack, vm) { busy, connected ->
        Text("The name is stored on the device and in your account. Use 1–24 plain characters, no colons.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
        FrostField(name, { name = it.take(24) }, "Device name", Icons.Filled.Edit, enabled = connected, supporting = "${name.length}/24")
        PrimaryButton("Save name", { vm.rename(name) }, Modifier.fillMaxWidth(), enabled = connected && name.isNotBlank(), loading = busy == "Renaming…")
    }
}

@Composable
fun AudioScreen(onBack: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    val doc by vm.deviceDoc.collectAsStateWithLifecycle()
    var volume by remember { mutableFloatStateOf(15f) }
    DeviceSubScreen("Audio & quiet hours", onBack, vm) { busy, connected ->
        GlassCard {
            Text("Volume", style = MaterialTheme.typography.titleMedium)
            Text(if (volume.roundToInt() == 0) "Muted" else "${volume.roundToInt()} of 30", style = MaterialTheme.typography.displaySmall)
            Slider(volume, { volume = it }, valueRange = 0f..30f, steps = 29, enabled = connected)
            PrimaryButton("Apply volume", { vm.setVolume(volume.roundToInt()) }, Modifier.fillMaxWidth(), enabled = connected, loading = busy == "Setting volume…")
        }
        GlassCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Do Not Disturb", style = MaterialTheme.typography.titleMedium)
                    Text("Silence reminders during your quiet hours.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                }
                Switch(doc.dndEnabled, { vm.setDnd(it) }, enabled = connected && busy == null)
            }
        }
    }
}

@Composable
fun SoundsScreen(onBack: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    val s by vm.sounds.collectAsStateWithLifecycle()
    val browser = androidx.compose.ui.platform.LocalUriHandler.current
    DeviceSubScreen("Sounds", onBack, vm) { _, connected ->
        Text("Add your own MP3 files to Aura. Reminders wait while you do this.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
        s.error?.let { ErrorBanner(it) }
        if (!s.running) PrimaryButton("Add new sounds", vm::addSounds, Modifier.fillMaxWidth(), enabled = connected, icon = Icons.Filled.LibraryMusic)
        s.access?.let { a ->
            GlassCard {
                Text("1. Name each file with a number from 1000.mp3 to 9999.mp3.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
                Text("2. In your phone's Wi-Fi settings, join this network. Stay on it even if it says there is no internet.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Text(a.network, style = MaterialTheme.typography.titleMedium)
                if (a.password.isNotEmpty()) Text("Password: ${a.password}", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Text("3. Open Aura's page and send your files one at a time.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Open Aura's page", { runCatching { browser.openUri(a.address) } }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Finish", vm::finishSounds, Modifier.fillMaxWidth(), enabled = connected)
            }
        }
        s.text?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

@Composable
fun BottleScreen(onBack: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    val doc by vm.deviceDoc.collectAsStateWithLifecycle()
    val step by vm.bottleStep.collectAsStateWithLifecycle()
    var goal by remember { mutableStateOf("") }
    var confirmReset by remember { mutableStateOf(false) }
    DeviceSubScreen("Water bottle", onBack, vm) { busy, connected ->
        GlassCard(accent = if (doc.bottleCalibrated) Frost.colors.success else null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your bottle", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                StatusPill(if (doc.bottleCalibrated) "Saved" else "Not set up", if (doc.bottleCalibrated) Frost.colors.success else Frost.colors.muted)
            }
            Spacer(Modifier.height(8.dp))
            Text(step ?: "Aura guides you: take the bottle off, put it on empty, then put it back full.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
            Spacer(Modifier.height(14.dp))
            PrimaryButton(if (doc.bottleCalibrated) "Set up again" else "Add your bottle", vm::calibrateBottle, Modifier.fillMaxWidth(), enabled = connected && step == null, loading = step != null)
            Spacer(Modifier.height(8.dp))
            if (step != null) SecondaryButton("Cancel setup", vm::cancelBottle, Modifier.fillMaxWidth(), enabled = connected)
            else SecondaryButton("Check my bottle", vm::bottleStatus, Modifier.fillMaxWidth(), enabled = connected)
        }
        GlassCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Learn water consumption", style = MaterialTheme.typography.titleMedium)
                    Text("Let the bottle learn how much you drink.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                }
                Switch(doc.bottleLearningEnabled, { vm.setLearning(it) }, enabled = connected && busy == null)
            }
        }
        GlassCard {
            Text("Consumption tracking", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Enable", { vm.setTracking(true) }, Modifier.weight(1f), enabled = connected)
                SecondaryButton("Disable", { vm.setTracking(false) }, Modifier.weight(1f), enabled = connected)
            }
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Read status", vm::consumptionStatus, Modifier.fillMaxWidth(), enabled = connected)
            Spacer(Modifier.height(14.dp))
            FrostField(goal, { goal = it.filter(Char::isDigit).take(5) }, "Daily goal on device (ml)", Icons.Filled.WaterDrop, keyboardType = KeyboardType.Number, enabled = connected, supporting = "100 – 10000 ml")
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Set goal", { goal.toIntOrNull()?.let(vm::setDeviceGoal) }, Modifier.fillMaxWidth(), enabled = connected && goal.toIntOrNull() != null)
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Reset today's count", { confirmReset = true }, Modifier.fillMaxWidth(), enabled = connected, destructive = true)
        }
    }
    if (confirmReset) ConfirmDialog("Reset daily consumption?", "This resets today's consumed-water counter to zero.", "Reset", vm::resetDailyConsumption, { confirmReset = false }, destructive = true)
}

@Composable
fun WifiScreen(onBack: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    var ssid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val invalid = '|' in ssid || '|' in password
    DeviceSubScreen("Wi-Fi", onBack, vm) { busy, connected ->
        Text("Connect your Aura to a 2.4 GHz network. The details are saved on Aura only; the | character isn't supported.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
        GlassCard {
            FrostField(ssid, { ssid = it }, "Network name", Icons.Filled.Wifi, enabled = connected, isError = '|' in ssid)
            Spacer(Modifier.height(12.dp))
            FrostField(password, { password = it }, "Password", Icons.Filled.Lock, enabled = connected, isError = '|' in password,
                visual = if (show) VisualTransformation.None else PasswordVisualTransformation(), keyboardType = KeyboardType.Password,
                trailing = { IconButton({ show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Toggle password") } })
            if (invalid) Text("The network name and password cannot contain |", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Save Wi-Fi", { vm.saveWifi(ssid, password) }, Modifier.fillMaxWidth(), enabled = connected && ssid.isNotBlank() && !invalid, loading = busy == "Saving Wi-Fi…")
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Check Wi-Fi status", vm::wifiStatus, Modifier.fillMaxWidth(), enabled = connected)
        }
    }
}

@Composable
fun OtaScreen(onBack: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    val doc by vm.deviceDoc.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    DeviceSubScreen("Firmware", onBack, vm) { busy, connected ->
        GlassCard {
            Text(doc.firmwareVersion?.let { "Version $it" } ?: "Version unknown", style = MaterialTheme.typography.headlineMedium)
            Text(
                when {
                    doc.firmwareUpdateAvailable -> "Version ${doc.latestFirmwareVersion} is available"
                    doc.latestFirmwareVersion != null -> "You're up to date"
                    else -> "Check to see if an update is available"
                }, style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted,
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton("Check for updates", vm::refreshFirmware, Modifier.fillMaxWidth(), enabled = connected, loading = busy == "Checking firmware…")
        }
        GlassCard {
            Text("Install update", style = MaterialTheme.typography.titleMedium)
            Text("The device connects to your saved Wi-Fi and downloads the new firmware. Keep it powered on and don't reset it. Bluetooth may disconnect when it restarts.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Ask Aura to check", vm::otaCheck, Modifier.fillMaxWidth(), enabled = connected)
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Start update", { confirm = true }, Modifier.fillMaxWidth(), enabled = connected, loading = busy == "Starting update…")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Status", vm::otaStatus, Modifier.weight(1f), enabled = connected)
                SecondaryButton("Cancel update", vm::otaCancel, Modifier.weight(1f), enabled = connected, destructive = true)
            }
        }
    }
    if (confirm) ConfirmDialog("Start firmware update?", "This downloads and installs new firmware. Keep the device powered and do not reset it.", "Start update", vm::otaStart, { confirm = false })
}

@Composable
fun AdvancedScreen(onBack: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    var date by remember { mutableStateOf("") }
    var cmd by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<String?>(null) }
    DeviceSubScreen("Advanced", onBack, vm) { _, connected ->
        GlassCard {
            Text("Synchronise", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Set clock", vm::syncTime, Modifier.weight(1f), enabled = connected)
                SecondaryButton("Device info", vm::deviceInfo, Modifier.weight(1f), enabled = connected)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Today's stats", { vm.syncStatistics(false) }, Modifier.weight(1f), enabled = connected)
                SecondaryButton("Full history", { vm.syncStatistics(true) }, Modifier.weight(1f), enabled = connected)
            }
        }
        GlassCard {
            Text("Statistics for one date", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp))
            FrostField(date, { date = it.filter(Char::isDigit).take(8) }, "Date (YYYYMMDD)", Icons.Filled.CalendarMonth, keyboardType = KeyboardType.Number, enabled = connected)
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Read", { vm.statsForDate(date) }, Modifier.fillMaxWidth(), enabled = connected && date.length == 8)
        }
        GlassCard {
            Text("Custom firmware command", style = MaterialTheme.typography.titleMedium)
            Text("For support use. Commands are sent exactly as typed.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
            Spacer(Modifier.height(8.dp))
            FrostField(cmd, { cmd = it }, "Command", Icons.Filled.Terminal, enabled = connected)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Send", { vm.rawCommand(cmd) }, Modifier.weight(1f), enabled = connected && cmd.isNotBlank())
                SecondaryButton("Read status", vm::readRaw, Modifier.weight(1f), enabled = connected)
            }
        }
        GlassCard {
            Text("Danger zone", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error); Spacer(Modifier.height(8.dp))
            SecondaryButton("Reset today's statistics", { confirm = "reset" }, Modifier.fillMaxWidth(), enabled = connected, destructive = true)
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Clear statistics history", { confirm = "clear" }, Modifier.fillMaxWidth(), enabled = connected, destructive = true)
        }
    }
    when (confirm) {
        "reset" -> ConfirmDialog("Reset today's statistics?", "This resets today's reminder and hydration statistics on the device.", "Reset", vm::resetTodayStats, { confirm = null }, destructive = true)
        "clear" -> ConfirmDialog("Clear statistics history?", "This deletes all completed-day statistics history stored on the device. This cannot be undone.", "Clear", vm::clearStatsHistory, { confirm = null }, destructive = true)
    }
}
