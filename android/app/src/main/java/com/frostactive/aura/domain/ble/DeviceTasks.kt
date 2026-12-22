package com.frostactive.aura.domain.ble

import kotlinx.coroutines.delay

class DeviceTaskException(message: String) : Exception(message)

/** Longer jobs on Aura that are followed step by step. [ask] sends one command and returns its reply; it throws for an error reply. */
class DeviceTasks(private val ask: suspend (String) -> String) {

    /** Starts bottle setup and follows it to the end. Returns only when Aura has really saved the bottle. */
    suspend fun setUpBottle(onStep: (String) -> Unit) {
        val before = BottleReply.parse(ask(FrostProtocol.BOTTLE_STATUS))
        ask(FrostProtocol.BOTTLE_LEARN_START)
        var started = false
        var idleReads = 0
        repeat(BOTTLE_MAX_READS) {
            delay(BOTTLE_POLL_MS)
            val r = BottleReply.parse(ask(FrostProtocol.BOTTLE_STATUS)) ?: return@repeat
            when {
                r.state == BottleReply.COMPLETE -> return
                r.state == BottleReply.CANCELLED -> throw DeviceTaskException("Bottle setup was cancelled. Your bottle was not changed.")
                r.state == BottleReply.FAILED -> throw DeviceTaskException("Bottle setup didn't finish. Place Aura on a level surface and try again.")
                r.state == 0 -> {
                    // Back to idle between two reads: the saved values tell whether it finished. Before it starts, allow a few reads.
                    if (started && r.valid && r.values != before?.values) return
                    if (started || ++idleReads >= 5) throw DeviceTaskException("Bottle setup didn't finish. Try again.")
                }
                else -> { started = true; onStep(DeviceMessages.bottleStep(r.state)) }
            }
        }
        throw DeviceTaskException("Bottle setup didn't finish. Try again.")
    }

    /**
     * Lets the user add sounds: Aura opens its own Wi-Fi and the files are sent on the page Aura serves there.
     * Returns the number of saved files once Aura has closed its Wi-Fi again.
     */
    suspend fun addSounds(onStatus: (SoundsStatus) -> Unit): Int {
        (SoundsStatus.parse(ask(FrostProtocol.AUDIO_UPLOAD_START)) as? SoundsStatus.Failed)?.let { throw DeviceTaskException(it.message) }
        onStatus(SoundsStatus.Preparing)
        var last = ""
        var saved = 0
        var begun = false
        var idleReads = 0
        while (true) {
            delay(SOUNDS_POLL_MS)
            val reply = ask(FrostProtocol.AUDIO_UPLOAD_STATUS)
            val status = SoundsStatus.parse(reply)
            if (status is SoundsStatus.Idle || (status is SoundsStatus.Finished && !begun)) {
                // Before Aura has begun, the status of an earlier upload may still be there.
                if (begun || ++idleReads >= 10) throw DeviceTaskException(DeviceMessages.SOUNDS_FAILED)
                continue
            }
            begun = true
            if (reply == last) continue
            last = reply
            if (status is SoundsStatus.Saved) saved++
            onStatus(status)
            if (status is SoundsStatus.Finished) return saved
            if (status is SoundsStatus.Failed && status.closed) throw DeviceTaskException(status.message)
        }
    }

    companion object {
        const val BOTTLE_POLL_MS = 1_000L
        /** About 15 minutes: Aura gives up on a step after 3 minutes and there are 4 steps to wait for. */
        const val BOTTLE_MAX_READS = 720
        const val SOUNDS_POLL_MS = 1_500L
    }
}
