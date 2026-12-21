package com.frostactive.aura.feature.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.ui.theme.Frost

/** The ✦ button that opens Aura (the web's `.aura-fab`). */
@Composable
fun AuraFab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = "Open Aura assistant" },
        containerColor = Frost.colors.gold,
        contentColor = MaterialTheme.colorScheme.surface,
        shape = CircleShape,
    ) { Icon(Icons.Filled.AutoAwesome, contentDescription = null) }
}

/** Aura chat — port of the web's `.aura-card`: messages, suggested prompts and an input row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuraSheet(onDismiss: () -> Unit, vm: AuraViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val send = { vm.ask(input); input = "" }

    LaunchedEffect(s.messages.size, s.thinking) {
        val count = s.messages.size + if (s.thinking) 1 else 0
        if (count > 0) list.animateScrollToItem(count - 1)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.85f).imePadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Frost.colors.gold.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = Frost.colors.gold)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Aura", style = MaterialTheme.typography.titleLarge)
                    Text("your schedule assistant", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                }
            }
            Spacer(Modifier.height(12.dp))

            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                state = list,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                items(s.messages, key = { it.id }) { Bubble(it.text, it.fromUser) }
                if (s.thinking) item(key = "thinking") { Bubble("Aura is thinking…", fromUser = false, muted = true) }
            }

            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.suggestions.forEach { q -> SuggestionChip(onClick = { vm.ask(q) }, label = { Text(q) }, enabled = !s.thinking) }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Message Aura" },
                    placeholder = { Text("Ask Aura or give a command…") },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(onClick = send, enabled = !s.thinking && input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@Composable
private fun Bubble(text: String, fromUser: Boolean, muted: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(18.dp, 18.dp, if (fromUser) 4.dp else 18.dp, if (fromUser) 18.dp else 4.dp),
            color = if (fromUser) Frost.colors.gold.copy(alpha = .22f) else Frost.colors.cardFill,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Text(
                text,
                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (muted) Frost.colors.muted else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
