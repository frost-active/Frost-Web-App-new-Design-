package com.frostactive.aura.feature.habits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.data.repo.MusicRepository
import com.frostactive.aura.domain.music.MusicCatalog
import com.frostactive.aura.domain.music.MusicCategory
import com.frostactive.aura.domain.music.MusicTrack
import com.frostactive.aura.ui.components.ErrorBanner
import com.frostactive.aura.ui.components.GlassCard
import com.frostactive.aura.ui.components.SecondaryButton
import com.frostactive.aura.ui.theme.Frost
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MusicLibraryState(val tracks: List<MusicTrack>? = null, val loading: Boolean = false, val error: String? = null)

/** `MusicCatalogField`'s loading state: fetched when the library opens and again on Refresh; the newest request wins. */
@HiltViewModel
class MusicLibraryViewModel @Inject constructor(private val repo: MusicRepository) : ViewModel() {
    private val _state = MutableStateFlow(MusicLibraryState())
    val state: StateFlow<MusicLibraryState> = _state.asStateFlow()
    private var job: Job? = null

    fun load() {
        job?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            runCatching { repo.fetchCatalog() }
                .onSuccess { t -> _state.update { it.copy(tracks = t, loading = false) } }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _state.update { it.copy(loading = false, error = e.message ?: "Unable to load music. Please try again.") }
                }
        }
    }
}

/**
 * "Device music" section of the Pomodoro / Meditation / Healing editors. Shows how many tracks are picked and
 * their names; the library opens in a bottom sheet with one checkbox per sheet row. Selected ids that are no
 * longer in the sheet stay listed as "Unavailable track" so they can be unticked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicLibraryCard(
    category: MusicCategory,
    selected: List<Int>,
    onChange: (List<Int>) -> Unit,
    enabled: Boolean = true,
    vm: MusicLibraryViewModel = hiltViewModel(key = "music-${category.key}"),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    // Load names once so the summary line can show them without opening the sheet (the web shows "Loading..." too).
    LaunchedEffect(selected.isNotEmpty()) { if (selected.isNotEmpty() && s.tracks == null && !s.loading) vm.load() }

    GlassCard {
        Text("Device music", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        SecondaryButton("Music library · ${selected.size} selected", { open = true; vm.load() }, Modifier.fillMaxWidth(), enabled = enabled, icon = Icons.Filled.LibraryMusic)
        Spacer(Modifier.height(8.dp))
        val names = if (s.tracks == null && s.error != null && selected.isNotEmpty()) "Unavailable track" else MusicCatalog.selectedNames(selected, s.tracks)
        Text(
            buildString { append("Selected music: "); append(names) },
            style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted,
        )
        if (selected.isEmpty()) Text("The device plays its default track when nothing is selected.", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
    }

    if (open) {
        ModalBottomSheet(onDismissRequest = { open = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Music library", style = MaterialTheme.typography.titleLarge)
                        Text("${category.title} · Selected: ${selected.size}", style = MaterialTheme.typography.bodySmall, color = Frost.colors.muted)
                    }
                    IconButton(vm::load, enabled = !s.loading) { Icon(Icons.Filled.Refresh, "Refresh") }
                    TextButton({ open = false }) { Text("Done") }
                }
                Spacer(Modifier.height(8.dp))
                s.error?.let { ErrorBanner(it, onRetry = vm::load); Spacer(Modifier.height(8.dp)) }
                val tracks = s.tracks
                when {
                    s.loading -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text("Loading music…")
                    }
                    s.error != null -> Text("Could not load the sheet music list.", Modifier.padding(vertical = 16.dp), color = Frost.colors.muted)
                    tracks.isNullOrEmpty() -> Text(if (tracks != null) "No valid music rows found." else "Open the library to load music.", Modifier.padding(vertical = 16.dp), color = Frost.colors.muted)
                    else -> {
                        val missing = selected.filter { id -> tracks.none { it.musicId == id } }
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                            items(missing, key = { "missing-$it" }) { id -> TrackRow("Unavailable track", true, enabled) { onChange(MusicCatalog.toggle(selected, id)) } }
                            items(tracks, key = { "${it.musicId}-${it.music}" }) { t ->
                                TrackRow(t.music, t.musicId in selected, enabled) { onChange(MusicCatalog.toggle(selected, t.musicId)) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun TrackRow(name: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, { onToggle() }, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (checked) FontWeight.SemiBold else null)
    }
}
