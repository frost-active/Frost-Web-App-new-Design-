package com.frostactive.aura.domain.ble

/**
 * Everything the app says about Aura, in plain words (FR-APP-02). The device answers with short codes such as
 * `ERROR:BUSY`; none of those may reach the screen. Same texts as the web app's `deviceMessages.ts`.
 */
object DeviceMessages {
    const val CONNECTED = "Successfully connected"
    const val HABITS_UPDATED = "Device updated for habits"
    const val BOTTLE_SAVED = "Bottle saved"
    const val SOUNDS_SAVED = "New sounds saved"
    const val NEEDS_ATTENTION = "Aura needs attention"
    const val PAIRING_FAILED = "Aura isn't paired with this phone yet. Open Bluetooth settings, remove Aura if it is listed, then connect again and accept the pairing request."
    const val NOT_CONNECTED = "Connect your FROST Aura first."
    const val NO_ANSWER = "Aura didn't answer in time. Keep it close and try again."
    const val SOUNDS_FAILED = "Couldn't save the sounds, please try again."

    private val errors = mapOf(
        "ERROR:NOT_ENCRYPTED" to PAIRING_FAILED,
        "ERROR:BUSY" to "Aura is busy right now. Try again in a moment.",
        "ERROR:JSON_WORKER_BUSY" to "Aura is still saving your last changes. Try again in a moment.",
        "ERROR:JSON_PARSE_FAILED" to "Aura couldn't use these habits. Check your habits and sync again.",
        "ERROR:SET time failed" to "Aura's clock couldn't be set. Reconnect to try again.",
        "ERROR:RTC_READ_FAILED" to "Aura's clock couldn't be read. Restart Aura and try again.",
        "ERROR:OTA_BUSY" to "Aura is already busy with an update.",
        "ERROR:OTA_NOT_ACTIVE" to "No update is running.",
        "ERROR:WIFI_FORMAT" to "Check the Wi-Fi name and password, then try again.",
        "ERROR:WIFI_SAVE" to "Aura couldn't save the Wi-Fi details. Try again.",
        "ERROR:VOLUME_RANGE" to "Choose a volume between 0 and 30.",
        "ERROR:BOTTLE_LEARN_ALREADY_QUEUED" to "Bottle setup is already starting. Follow the steps on Aura.",
        "ERROR:UNKNOWN_COMMAND" to "This Aura doesn't support that yet. Update Aura and try again.",
    )

    /** Plain words for a reply that means something went wrong. */
    fun error(status: String): String {
        val code = status.trim()
        return errors[code] ?: when {
            code.startsWith("ERROR:VOLUME") -> "Aura couldn't change the volume. Try again."
            code.startsWith("ERROR:JSON") || code.startsWith("ERROR:EMPTY_JSON") || code.startsWith("ERROR:NO_JSON") -> "Aura couldn't save your habits. Try again."
            code.startsWith("ERROR:STATS") || code.startsWith("ERROR:HISTORY") -> "Aura's history isn't ready yet. Try again in a moment."
            else -> "Aura couldn't do that. Try again."
        }
    }

    // ---- "Aura needs attention" ----------------------------------------------------------------------------

    /**
     * Problems that last until someone acts. Passing notices and developer-only codes are left out, as are 6 (time not
     * set: connecting sets it) and 30 (no bottle yet: the Water bottle screen already asks for it).
     */
    private val problems = sortedMapOf(
        1 to "The scale is not working. Restart Aura; if it happens again, contact support.",
        2 to "The clock is not working. Restart Aura; if it happens again, contact support.",
        3 to "The speaker is not answering. Restart Aura; if it happens again, contact support.",
        4 to "Wi-Fi is not working. Restart Aura; if it happens again, contact support.",
        5 to "Bluetooth is not working properly. Restart Aura; if it happens again, contact support.",
        7 to "The clock battery is empty. Replace Aura's coin cell.",
        8 to "The sound card cannot be read. Take the SD card out and put it back.",
        10 to "The dock sensor is blocked. Clean the small window on the dock.",
        11 to "Aura has a memory fault. Contact support.",
        13 to "The power supply is unsteady. Try another USB cable or charger.",
        15 to "The speaker is stuck. Restart Aura; if it happens again, contact support.",
        21 to "Aura keeps restarting. Update it, or contact support.",
        22 to "Aura is low on memory. It will restart by itself when idle.",
        24 to "Aura lost its settings. Sync your habits again.",
        26 to "Aura can't save its history. If it happens again, contact support.",
        34 to "Something is on the dock. Clear it and put your bottle back.",
        35 to "The scale has drifted. Set up your bottle again.",
    )

    /** Active problem numbers from the reply to `ERRORS:GET`, for example `OK:ERRORS:active=03,30;log=…`. */
    fun activeProblems(reply: String): List<Int> =
        Regex("^OK:ERRORS:active=([\\d,]*)").find(reply.trim())?.groupValues?.get(1)?.split(',')?.mapNotNull { it.toIntOrNull() }.orEmpty()

    /** The attention message for the most important active problem, or null when there is nothing to do. */
    fun attention(codes: List<Int>): String? = problems.entries.firstOrNull { it.key in codes }?.let { "$NEEDS_ATTENTION. ${it.value}" }

    // ---- replies shown on request ----------------------------------------------------------------------------

    private fun fields(text: String) = text.split(',').mapNotNull { part ->
        val i = part.indexOf('=')
        if (i < 0) null else part.substring(0, i).trim() to part.substring(i + 1).trim()
    }.toMap()

    /** A successful reply to a "check" button, in plain words. */
    fun describe(reply: String): String {
        val text = reply.trim()
        BottleReply.parse(text)?.let { b ->
            return when {
                b.state in 1..7 -> bottleStep(b.state)
                b.valid -> "Your bottle is saved." + (b.capacityMl?.let { " It holds $it ml." } ?: "")
                else -> "No bottle is saved yet."
            }
        }
        if (text.startsWith("WIFI:")) {
            val f = fields(text.removePrefix("WIFI:"))
            val network = f["ssid"].orEmpty()
            return when {
                f["credentials"] != "yes" -> "No Wi-Fi network is saved on Aura."
                f["connected"] == "yes" -> "Aura is connected to $network."
                else -> "$network is saved. Aura joins it when it needs the internet."
            }
        }
        if (text.startsWith("OTA_INFO:")) return FrostProtocol.parseOtaInfo(text).version?.let { "Aura is on version $it." } ?: "Aura didn't say which version it has."
        if (text.startsWith("OTA:")) return updateStatus(text.removePrefix("OTA:"))
        if (text.startsWith("DEVICE_NAME:")) return "Name: ${text.removePrefix("DEVICE_NAME:")}"
        if (text.startsWith("DEVICE_MAC:")) return "Address: ${text.removePrefix("DEVICE_MAC:")}"
        FrostProtocol.parseDeviceInfo(text)?.let { return "Name: ${it.name ?: "unknown"}" }
        return when (text) {
            "OK:OTA_CHECK_QUEUED" -> "Checking for an update. Tap Status in a moment."
            "OK:OTA_CANCEL_REQUESTED" -> "Stopping the update."
            else -> "Done."
        }
    }

    private fun updateStatus(status: String): String = when {
        status.startsWith("current=") -> fields(status).let { f ->
            if (f["available"] == "yes") "Version ${f["remote"]} is available." else "Aura is up to date."
        }
        status.startsWith("DOWNLOADING:") || status.startsWith("RECEIVING:") -> "Downloading the update… ${status.substringAfter(':')}%"
        status == "READY" -> "No update is running."
        status == "WIFI_CONNECTING" -> "Connecting to Wi-Fi…"
        status == "CHECKING" -> "Checking for an update…"
        status == "VERIFYING" -> "Checking the download…"
        status == "COMPLETE" -> "Update complete. Aura is restarting."
        status == "CANCELLED" -> "The update was stopped."
        status.startsWith("ERROR:WIFI") || status.startsWith("ERROR:NO_WIFI") || status.startsWith("ERROR:NO_IP") -> "Aura couldn't join your Wi-Fi. Check the Wi-Fi details and try again."
        status.startsWith("ERROR") -> "The update didn't finish. Try again."
        else -> "Aura is preparing the update…"
    }

    /** What the user should do at each step of bottle setup. */
    fun bottleStep(state: Int): String = when (state) {
        1 -> "Take your bottle off Aura."
        2 -> "Keep Aura clear for a moment…"
        3 -> "Put your empty bottle on Aura."
        4 -> "Weighing the empty bottle. Keep it still…"
        5 -> "Take the bottle off and fill it."
        6 -> "Put the full bottle back on Aura."
        7 -> "Weighing the full bottle. Keep it still…"
        else -> "Getting ready…"
    }
}

/** `BOTTLE:state=3,valid=1,empty=210.0,full=710.0,capacity=500` */
data class BottleReply(val state: Int, val valid: Boolean, val values: String) {
    val capacityMl: Int? get() = values.substringAfter("capacity=", "").toDoubleOrNull()?.toInt()?.takeIf { it > 0 }

    companion object {
        const val COMPLETE = 8
        const val CANCELLED = 9
        const val FAILED = 10
        private val PATTERN = Regex("^BOTTLE:state=(\\d+),valid=([01]),(.*)$")
        fun parse(reply: String): BottleReply? = PATTERN.find(reply.trim())?.let { BottleReply(it.groupValues[1].toInt(), it.groupValues[2] == "1", it.groupValues[3]) }
    }
}

/** Where adding sounds stands (`AUDIO:UPLOAD_STATUS`). */
sealed interface SoundsStatus {
    data object Idle : SoundsStatus
    data object Preparing : SoundsStatus
    data class Ready(val network: String, val password: String, val address: String) : SoundsStatus
    data object Saving : SoundsStatus
    data class Saved(val file: String) : SoundsStatus
    data object Finishing : SoundsStatus
    data object Finished : SoundsStatus
    /** [closed]: Aura has given up and closed its Wi-Fi; otherwise only this file was refused and another can be sent. */
    data class Failed(val message: String, val closed: Boolean) : SoundsStatus

    companion object {
        private val closing = mapOf(
            "SD_MOUNT" to "Aura could not read its SD card.", "WIFI_AP" to "Aura could not open its own Wi-Fi.",
            "SERVER" to "Aura could not get ready to receive sounds.", "OTA_BUSY" to "Aura is busy with an update.",
            "BUSY" to "Aura is busy with something else.",
        )
        private val refused = mapOf(
            "BAD_NAME" to "Name each file with a number from 1000.mp3 to 9999.mp3.", "NOT_MP3" to "Only MP3 files work.",
            "FILE_SIZE" to "The file is empty or too big.", "INCOMPLETE" to "The file did not arrive completely.",
            "SD_OPEN" to "Aura could not write to its SD card.", "SD_WRITE" to "Aura could not write to its SD card.", "SD_RENAME" to "Aura could not write to its SD card.",
        )

        fun parse(reply: String): SoundsStatus {
            val text = reply.trim()
            fun field(name: String) = Regex("\\b$name=(\\S+)").find(text)?.groupValues?.get(1).orEmpty()
            return when {
                text.startsWith("AUDIO_UPLOAD_READY") -> Ready(field("ssid"), field("pass"), "http://${field("ip").ifEmpty { "192.168.4.1" }}/")
                text.startsWith("AUDIO_UPLOAD_OK:") -> Saved(text.removePrefix("AUDIO_UPLOAD_OK:").substringBefore(' '))
                text.startsWith("AUDIO_UPLOAD_ERROR:") -> {
                    val code = text.removePrefix("AUDIO_UPLOAD_ERROR:").split(' ', ':').first()
                    val reason = closing[code] ?: refused[code]
                    Failed(DeviceMessages.SOUNDS_FAILED + (reason?.let { " $it" } ?: ""), closed = code in closing)
                }
                text.startsWith("AUDIO_UPLOAD_STARTED") -> Preparing
                text.startsWith("AUDIO_UPLOAD_BUSY") -> Saving
                text.startsWith("AUDIO_UPLOAD_STOPPING") -> Finishing
                text.startsWith("AUDIO_UPLOAD_STOPPED") -> Finished
                else -> Idle
            }
        }
    }
}
