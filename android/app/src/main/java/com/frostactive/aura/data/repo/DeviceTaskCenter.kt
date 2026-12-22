package com.frostactive.aura.data.repo

import com.frostactive.aura.core.ApplicationScope
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.domain.ble.DeviceMessages
import com.frostactive.aura.domain.ble.DeviceTasks
import com.frostactive.aura.domain.ble.FrostProtocol
import com.frostactive.aura.domain.ble.SoundsStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** What the Sounds screen shows. [access] is set while files can be sent. */
data class SoundsUi(val running: Boolean = false, val access: SoundsStatus.Ready? = null, val text: String? = null, val error: String? = null)

/** Runs the jobs that take minutes (bottle setup, adding sounds), so they carry on when the user leaves the screen. */
@Singleton
class DeviceTaskCenter @Inject constructor(
    private val manager: FrostDeviceManager,
    private val devices: DeviceRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    // Each command takes the session on its own, so other screens keep working in between.
    private val tasks = DeviceTasks { command -> manager.withSession { it.command(command) } }

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _bottleStep = MutableStateFlow<String?>(null)
    val bottleStep: StateFlow<String?> = _bottleStep.asStateFlow()
    private var bottleJob: Job? = null

    fun setUpBottle(uid: String, mac: String) {
        if (bottleJob?.isActive == true) return
        bottleJob = scope.launch {
            _bottleStep.value = "Getting ready…"
            try {
                tasks.setUpBottle { _bottleStep.value = it }
                // Aura has the bottle now, whether or not the account can be reached.
                _messages.tryEmit(DeviceMessages.BOTTLE_SAVED)
                try { devices.saveBottle(uid, mac, calibrated = true, learning = true) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { _messages.tryEmit("Your bottle is on Aura, but couldn't be saved to your account.") }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { _messages.tryEmit(e.message ?: "Bottle setup didn't finish. Try again.")
            } finally { _bottleStep.value = null }
        }
    }

    fun cancelBottle() { send(FrostProtocol.BOTTLE_LEARN_CANCEL) }

    private val _sounds = MutableStateFlow(SoundsUi())
    val sounds: StateFlow<SoundsUi> = _sounds.asStateFlow()

    fun addSounds() {
        if (_sounds.value.running) return
        _sounds.value = SoundsUi(running = true, text = "Getting Aura ready for new sounds…")
        scope.launch {
            try {
                val saved = tasks.addSounds { status ->
                    if (status is SoundsStatus.Saved) _messages.tryEmit(DeviceMessages.SOUNDS_SAVED)
                    _sounds.update { it.next(status) }
                }
                if (saved == 0) _messages.tryEmit("No sounds were added.")
                _sounds.value = SoundsUi()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { _sounds.value = SoundsUi(error = e.message ?: DeviceMessages.SOUNDS_FAILED) }
        }
    }

    fun finishSounds() { send(FrostProtocol.AUDIO_UPLOAD_STOP) }

    private fun send(command: String) {
        scope.launch {
            try { manager.withSession { it.command(command) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { _messages.tryEmit(e.message ?: "Aura couldn't do that. Try again.") }
        }
    }

    private fun SoundsUi.next(s: SoundsStatus): SoundsUi = when (s) {
        is SoundsStatus.Ready -> copy(access = s, text = null, error = null)
        SoundsStatus.Saving -> copy(text = "Sending sounds…", error = null)
        is SoundsStatus.Saved -> copy(text = "New sounds saved. Add another file, or finish.", error = null)
        SoundsStatus.Finishing -> copy(access = null, text = "Finishing. Aura is getting its sound back…", error = null)
        is SoundsStatus.Failed -> copy(text = null, error = s.message)
        else -> copy(text = "Getting Aura ready for new sounds…", error = null)
    }
}
