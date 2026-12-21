package com.frostactive.aura.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frostactive.aura.BuildConfig
import com.frostactive.aura.data.repo.AppDataHub
import com.frostactive.aura.domain.assistant.AuraApply
import com.frostactive.aura.domain.assistant.AuraResult
import com.frostactive.aura.domain.assistant.AuraScheduler
import com.frostactive.aura.domain.assistant.AuraTransport
import com.frostactive.aura.domain.schedule.DeviceJsonBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

data class AuraMessage(val id: Long, val fromUser: Boolean, val text: String)

data class AuraUiState(
    val messages: List<AuraMessage> = listOf(AuraMessage(0, false, AuraViewModel.GREETING)),
    val thinking: Boolean = false,
)

/** Chat state for the Aura sheet — port of `auraAsk` in legacy.ts. Changes land in the draft; the user syncs them. */
@HiltViewModel
class AuraViewModel @Inject constructor(private val hub: AppDataHub, transport: AuraTransport) : ViewModel() {
    private val scheduler = AuraScheduler(BuildConfig.AURA_AI_URL, transport)
    private val _state = MutableStateFlow(AuraUiState())
    val state: StateFlow<AuraUiState> = _state.asStateFlow()
    private var nextId = 1L

    val suggestions = listOf("Add walk at 4pm", "Hydration every 3 hours", "Turn off eye breaks")

    fun ask(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || _state.value.thinking) return
        add(true, text)
        _state.update { it.copy(thinking = true) }
        viewModelScope.launch {
            try {
                add(false, respond(text) ?: return@launch)
            } finally {
                _state.update { it.copy(thinking = false) }
            }
        }
    }

    private suspend fun respond(text: String): String? {
        val today = LocalDate.now()
        scheduler.setConfiguration(DeviceJsonBuilder.build(hub.draft.value, today))
        return when (val r = scheduler.send(text)) {
            AuraResult.Empty -> null
            is AuraResult.Error -> r.message
            is AuraResult.Question -> r.reply
            is AuraResult.Scheduled -> {
                var applied: AuraApply.Outcome? = null
                if (r.changedCategories.isNotEmpty()) hub.edit { draft ->
                    val out = AuraApply.apply(draft, r, today, LocalTime.now())
                    applied = out
                    out?.schedule ?: draft
                }
                val lines = LinkedHashSet<String>()
                fun line(v: String?) { v?.trim()?.takeIf { it.isNotEmpty() }?.let(lines::add) }
                line(r.reply)
                r.summary.forEach(::line)
                r.notes.forEach { line("Note: $it") }
                r.invalid.forEach { line("Not scheduled: $it") }
                val outcome = applied
                if (r.changedCategories.isNotEmpty() && (outcome == null || outcome.partial)) {
                    line("Aura could not apply that habit schedule. Please try again or adjust it in the editor.")
                }
                if (lines.isEmpty()) {
                    val n = outcome?.habitIds?.size ?: 0
                    line(
                        if (n > 0) "Updated $n habit${if (n == 1) "" else "s"} in your schedule. Review them, then tap Sync when you're ready."
                        else "I could not find a habit change in that request. Please describe the habit, time, active days, and streak length."
                    )
                }
                lines.joinToString("\n")
            }
        }
    }

    private fun add(fromUser: Boolean, text: String) {
        _state.update { it.copy(messages = it.messages + AuraMessage(nextId++, fromUser, text)) }
    }

    companion object {
        const val GREETING = "Hi, I'm Aura AI — tell me what to configure and I'll handle your habits. Try “add a walk at 4pm”"
    }
}
