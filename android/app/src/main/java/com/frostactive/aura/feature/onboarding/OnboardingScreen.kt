package com.frostactive.aura.feature.onboarding

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.frostactive.aura.data.ble.BlePermissions
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.Frost
import androidx.compose.ui.platform.LocalContext

private data class Page(val icon: ImageVector, val title: String, val body: String)

private val Pages = listOf(
    Page(Icons.Filled.AutoAwesome, "Welcome to FROST Aura", "Aura sits on your desk, holds your bottle and reminds you of the habits you choose. It already works on its own; this app makes it yours."),
    Page(Icons.Filled.WaterDrop, "Answer with a sip", "When a reminder appears, take a sip or tap Done in the app. Aura weighs your bottle each time you put it back and adds up what you drink."),
    Page(Icons.Filled.Schedule, "Your day, your rules", "Pick your habits and their times here, then send them to Aura. It keeps to your day even when your phone is away."),
    Page(Icons.Filled.BluetoothSearching, "Pair with your Aura", "We use Bluetooth to find your device, keep its clock right and send your schedule. We never use Bluetooth to track your location."),
    Page(Icons.Filled.Notifications, "Stay in the loop", "Allow notifications for challenge invitations and your daily summary. You can change this any time."),
)

/** The pages before this one explain how Aura works and can be skipped; the last two ask for permissions. */
private const val BLUETOOTH_PAGE = 3

@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { page++ }
    val last = page >= Pages.size

    LaunchedEffect(last) { if (last) onFinished() }
    if (last) return

    FrostBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            AnimatedContent(page, label = "page") { i ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(shape = androidx.compose.foundation.shape.CircleShape, color = Frost.colors.goldSoft, modifier = Modifier.size(112.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(Pages[i].icon, null, Modifier.size(52.dp), tint = Frost.colors.gold) }
                    }
                    Spacer(Modifier.height(36.dp))
                    Text(Pages[i].title, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(14.dp))
                    Text(Pages[i].body, style = MaterialTheme.typography.bodyLarge, color = Frost.colors.muted, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pages.indices.forEach { i -> Surface(shape = androidx.compose.foundation.shape.CircleShape, color = if (i == page) Frost.colors.gold else MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.size(if (i == page) 22.dp else 8.dp, 8.dp)) {} }
            }
            Spacer(Modifier.height(28.dp))
            PrimaryButton(
                when { page < BLUETOOTH_PAGE -> "Next"; page == BLUETOOTH_PAGE -> "Allow Bluetooth"; else -> "Allow notifications" },
                onClick = {
                    when (page) {
                        BLUETOOTH_PAGE -> if (BlePermissions.hasAll(context)) page++ else permissions.launch(BlePermissions.required().toTypedArray())
                        BLUETOOTH_PAGE + 1 -> if (BlePermissions.hasNotifications(context) || BlePermissions.notifications().isEmpty()) page++ else permissions.launch(BlePermissions.notifications().toTypedArray())
                        else -> page++
                    }
                }, modifier = Modifier.fillMaxWidth(),
            )
            if (page < BLUETOOTH_PAGE) TextButton(onClick = { page = BLUETOOTH_PAGE }) { Text("Skip", color = Frost.colors.muted) }
            else TextButton(onClick = { page++ }) { Text("Not now", color = Frost.colors.muted) }
        }
    }
}
