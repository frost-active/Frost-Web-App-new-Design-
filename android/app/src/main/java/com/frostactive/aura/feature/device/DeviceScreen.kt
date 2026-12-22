package com.frostactive.aura.feature.device

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.data.ble.*
import com.frostactive.aura.data.model.BindingState
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.Frost

/** Runs [onGranted] after the BLE permissions (and Bluetooth itself) are available. */
@Composable
fun rememberBleGate(onGranted: () -> Unit, onMessage: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (BlePermissions.isBluetoothEnabled(context)) onGranted() else onMessage("Turn Bluetooth on to find your FROST device.")
    }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (BlePermissions.required().all { result[it] == true || BlePermissions.hasAll(context) }) {
            if (BlePermissions.isBluetoothEnabled(context)) onGranted() else enable.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else onMessage("Bluetooth permission is needed to find your FROST device. You can allow it in Settings.")
    }
    return {
        when {
            !BlePermissions.isBluetoothSupported(context) -> onMessage("This device does not support Bluetooth.")
            !BlePermissions.hasAll(context) -> perms.launch((BlePermissions.required() + BlePermissions.notifications()).toTypedArray())
            !BlePermissions.isBluetoothEnabled(context) -> enable.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> onGranted()
        }
    }
}

@Composable
fun DeviceScreen(
    onScan: () -> Unit, onOpen: (String) -> Unit, snackbar: SnackbarHostState, vm: DeviceViewModel = hiltViewModel(),
) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()
    val binding by vm.binding.collectAsStateWithLifecycle()
    val doc by vm.deviceDoc.collectAsStateWithLifecycle()
    val last by vm.lastDevice.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val gate = rememberBleGate(onGranted = { vm.reconnectLast() }, onMessage = { /* shown by the system dialogs */ })

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = 24.dp)) {
        ScreenHeader("Device", "Your FROST Aura")
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ConnectionCard(connection, device, doc.deviceName, last?.name, onScan = onScan, onReconnect = gate, onDisconnect = vm::disconnect)

            device?.attention?.let { ErrorBanner(it) }

            if (device != null) {
                when (val b = binding) {
                    is BindingState.Unbound -> GlassCard(accent = Frost.colors.gold) {
                        Text("Link Aura to your account", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(6.dp))
                        Text("Only you can then change its habits and see your history.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
                        Spacer(Modifier.height(16.dp))
                        PrimaryButton("Link Aura", vm::bind, loading = busy == "Binding device…", modifier = Modifier.fillMaxWidth())
                    }
                    is BindingState.OtherAccount -> ErrorBanner("This Frost device is linked to another account. Sign in with the registered account to sync.")
                    is BindingState.Owned -> StatusPill("Bound to your account", Frost.colors.success, icon = Icons.Filled.VerifiedUser)
                    BindingState.Unknown -> Unit
                }
                device?.let { d ->
                    GlassCard {
                        InfoLine("Name", doc.deviceName ?: d.name ?: "FROST")
                        InfoLine("Device address", d.mac ?: "—")
                        InfoLine("Firmware", d.firmwareVersion?.let { "v$it" } ?: "Unknown")
                        if (doc.firmwareUpdateAvailable) { Spacer(Modifier.height(8.dp)); StatusPill("Update ${doc.latestFirmwareVersion ?: ""} available", Frost.colors.gold, icon = Icons.Filled.SystemUpdate) }
                    }
                }
            }

            SectionTitle("Manage")
            GlassCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                val enabled = device != null
                SettingRow("Rename device", "Choose a friendly name", Icons.Filled.Edit, onClick = if (enabled) ({ onOpen("device/rename") }) else null)
                Divider(); SettingRow("Audio & Do Not Disturb", "Volume, quiet hours", Icons.Filled.VolumeUp, onClick = if (enabled) ({ onOpen("device/audio") }) else null)
                Divider(); SettingRow("Sounds", "Add your own MP3 files", Icons.Filled.LibraryMusic, onClick = if (enabled) ({ onOpen("device/sounds") }) else null)
                Divider(); SettingRow("Water bottle", "Calibration & consumption tracking", Icons.Filled.WaterDrop, onClick = if (enabled) ({ onOpen("device/bottle") }) else null)
                Divider(); SettingRow("Wi-Fi", "Needed for firmware updates", Icons.Filled.Wifi, onClick = if (enabled) ({ onOpen("device/wifi") }) else null)
                Divider(); SettingRow("Firmware", doc.firmwareVersion?.let { "Version $it" } ?: "Check for updates", Icons.Filled.SystemUpdate, onClick = if (enabled) ({ onOpen("device/ota") }) else null)
                Divider(); SettingRow("Advanced", "Statistics, diagnostics", Icons.Filled.Build, onClick = if (enabled) ({ onOpen("device/advanced") }) else null)
            }
            if (device == null) Text("Connect your device to unlock these settings.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
fun ConnectionCard(
    state: ConnectionState, device: ConnectedDevice?, savedName: String?, lastName: String?,
    onScan: () -> Unit, onReconnect: () -> Unit, onDisconnect: () -> Unit,
) {
    val (title, subtitle, color) = when (state) {
        is ConnectionState.Ready -> Triple(savedName ?: state.device.name ?: "FROST Aura", "Connected", Frost.colors.success)
        is ConnectionState.Connecting -> Triple("Connecting…", state.name ?: "Looking for your device", Frost.colors.gold)
        is ConnectionState.Handshaking -> Triple("Setting up…", "Accept the pairing request if your phone shows one", Frost.colors.gold)
        is ConnectionState.Recovering -> Triple("Reconnecting…", "Attempt ${state.attempt} · next try in ${state.retryInMs / 1000}s", Frost.colors.warning)
        is ConnectionState.Failed -> Triple("Not connected", state.message, MaterialTheme.colorScheme.error)
        ConnectionState.Idle -> Triple("Not connected", lastName?.let { "Last used: $it" } ?: "Find your FROST Aura nearby", Frost.colors.muted)
    }
    val working = state is ConnectionState.Connecting || state is ConnectionState.Handshaking || state is ConnectionState.Recovering
    GlassCard(accent = color) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = androidx.compose.foundation.shape.CircleShape, color = color.copy(alpha = .15f), modifier = Modifier.size(52.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    if (working) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = color)
                    else Icon(if (device != null) Icons.Filled.BluetoothConnected else Icons.Filled.BluetoothSearching, null, tint = color)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
            }
        }
        Spacer(Modifier.height(16.dp))
        when {
            device != null -> SecondaryButton("Disconnect", onDisconnect, Modifier.fillMaxWidth(), icon = Icons.Filled.BluetoothDisabled)
            working -> SecondaryButton("Cancel", onDisconnect, Modifier.fillMaxWidth())
            else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (lastName != null) SecondaryButton("Reconnect", onReconnect, Modifier.weight(1f), icon = Icons.Filled.Refresh)
                PrimaryButton(if (lastName != null) "Find device" else "Connect device", onScan, Modifier.weight(1f), icon = Icons.Filled.Search)
            }
        }
    }
}

@Composable
fun ScanScreen(onBack: () -> Unit, onConnected: () -> Unit, vm: DeviceViewModel = hiltViewModel()) {
    val scan by vm.scan.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    var gateMessage by remember { mutableStateOf<String?>(null) }
    val gate = rememberBleGate(onGranted = { gateMessage = null; vm.startScan() }, onMessage = { gateMessage = it })
    LaunchedEffect(Unit) { gate() }
    DisposableEffect(Unit) { onDispose { vm.stopScan() } }
    val connecting = connection is ConnectionState.Connecting || connection is ConnectionState.Handshaking

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Find your FROST", onBack)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Keep your device powered on and within arm's reach.", style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted)
            }
            (gateMessage ?: scan.error)?.let { msg ->
                item {
                    ErrorBanner(msg, onRetry = { gate() })
                    val context = LocalContext.current
                    TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))) }) { Text("Open app settings") }
                }
            }
            if (scan.scanning) item { Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Searching…", color = Frost.colors.muted)
            } }
            items(scan.visible, key = { it.address }) { d ->
                GlassCard(onClick = if (connecting) null else ({ vm.connect(d) { ok -> if (ok) onConnected() } }), accent = if (d.looksLikeFrost) Frost.colors.gold else null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Bluetooth, null, tint = if (d.looksLikeFrost) Frost.colors.gold else Frost.colors.muted)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name ?: "Unknown device", style = MaterialTheme.typography.titleMedium)
                            Text(d.address, style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                        }
                        Text("${d.rssi} dBm", style = MaterialTheme.typography.labelSmall, color = Frost.colors.muted)
                    }
                }
            }
            if (!scan.scanning && scan.visible.isEmpty() && gateMessage == null && scan.error == null) item {
                EmptyState("No device found", "Make sure your FROST Aura is on, then search again.", Icons.Filled.BluetoothSearching,
                    action = { PrimaryButton("Search again", { gate() }) })
            }
            item {
                Row(Modifier.fillMaxWidth().clickable { vm.setShowAll(!scan.showAll) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(scan.showAll, { vm.setShowAll(it) }); Text("Show all Bluetooth devices", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (connecting) item { LoadingState("Connecting…") }
            (connection as? ConnectionState.Failed)?.let { item { ErrorBanner(it.message) } }
        }
        if (!scan.scanning && !connecting) Box(Modifier.padding(20.dp).navigationBarsPadding()) { SecondaryButton("Search again", { gate() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Refresh) }
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        actions()
    }
}
