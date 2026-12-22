package com.frostactive.aura.domain.ble

import com.frostactive.aura.domain.stats.DayStats
import com.frostactive.aura.domain.stats.StatisticsParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/**
 * The FROST firmware protocol, copied from `frost.py`, the web app's `ble.ts` and the firmware's `bluetooth.cpp`. NO new commands are invented here.
 * Every command is a UTF-8 string written to one GATT characteristic; the reply is read back from the same characteristic.
 */
object FrostProtocol {
    const val CHAR_UUID = "4af12345-6789-abcd-ef12-3456789abcde"
    val DEVICE_NAME_PREFIXES = listOf("FROST", "ESP32_RTC")
    const val DEFAULT_DEVICE_NAME = "FROST"

    const val JSON_CHUNK_SIZE = 40
    const val WRITE_DELAY_MS = 80L
    const val STATUS_DELAY_MS = 150L
    const val SCAN_TIMEOUT_MS = 8_000L

    const val JSON_BEGIN = "JSON_BEGIN"
    const val JSON_CHUNK_PREFIX = "JSON_CHUNK:"
    const val JSON_END = "JSON_END"

    const val BOTTLE_LEARN_START = "BOTTLE:LEARN_START"
    const val BOTTLE_LEARN_CANCEL = "BOTTLE:LEARN_CANCEL"
    const val BOTTLE_STATUS = "BOTTLE:STATUS"

    const val CONSUMPTION_ENABLE = "CONSUMPTION_ENABLE"
    const val CONSUMPTION_DISABLE = "CONSUMPTION_DISABLE"
    const val CONSUMPTION_STATUS = "CONSUMPTION_STATUS"
    const val CONSUMPTION_RESET = "CONSUMPTION_RESET"
    const val CONSUMPTION_GOAL_PREFIX = "CONSUMPTION_GOAL:"

    const val TIME_SET_PREFIX = "SET "

    const val STATS_GET = "STATS:GET"
    const val STATS_TODAY = "STATS:TODAY"
    const val STATS_NEXT = "STATS:NEXT"
    const val STATS_RESET = "STATS:RESET"
    const val STATS_HISTORY = "STATS:HISTORY"
    const val STATS_HISTORY_NEXT = "STATS:HISTORY_NEXT"
    const val STATS_DAY_PREFIX = "STATS:DAY:"
    const val STATS_HISTORY_CLEAR = "STATS:HISTORY_CLEAR"

    const val DEVICE_GET = "DEVICE:GET"
    const val DEVICE_NAME_GET = "DEVICE:NAME:GET"
    const val DEVICE_NAME_SET_PREFIX = "DEVICE:NAME:SET:"
    const val MAC_GET = "MAC:GET"

    const val WIFI_SET_PREFIX = "WIFI:SET:"
    const val WIFI_STATUS = "WIFI:STATUS"

    const val OTA_INFO = "OTA:INFO"
    const val OTA_CHECK = "OTA:CHECK"
    const val OTA_START = "OTA:START"
    const val OTA_STATUS = "OTA:STATUS"
    const val OTA_CANCEL = "OTA:CANCEL"

    const val SET_VOLUME_PREFIX = "SET VOLUME "

    // Used by the web app (not in frost.py) – existing firmware commands.
    const val DND_ON = "DND:ON"
    const val DND_OFF = "DND:OFF"
    const val BIND_OK = "BIND:OK"

    // Pairing, problems and sounds (firmware branch Frost_Spiritual).
    const val NOT_ENCRYPTED = "ERROR:NOT_ENCRYPTED"
    const val LINK_ENCRYPTED = "OK:ENCRYPTED"
    const val BUSY = "ERROR:BUSY"
    const val ERRORS_GET = "ERRORS:GET"
    const val AUDIO_UPLOAD_START = "AUDIO:UPLOAD_START"
    const val AUDIO_UPLOAD_STATUS = "AUDIO:UPLOAD_STATUS"
    const val AUDIO_UPLOAD_STOP = "AUDIO:UPLOAD_STOP"

    const val MAX_STATS_LINES = 256
    const val MAX_HISTORY_LINES = 512

    // ---- command builders ---------------------------------------------------------
    fun setTime(now: java.time.LocalDateTime): String =
        TIME_SET_PREFIX + now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

    fun setVolume(volume: Int): String { require(volume in 0..30) { "Volume must be between 0 and 30." }; return SET_VOLUME_PREFIX + volume }
    /** Hydration goal as the web app sets it from the Configure tab (`SET:GOAL <ml>`, 0–6000 in steps of 100). */
    fun setGoal(ml: Int): String { require(ml in 0..6000) { "Goal must be between 0 and 6000 ml." }; return "SET:GOAL $ml" }
    fun setConsumptionGoal(ml: Int): String { require(ml in 100..10000) { "Goal must be between 100 ml and 10000 ml." }; return CONSUMPTION_GOAL_PREFIX + ml }

    /** SSID and password must not contain `|` (the command separator). */
    fun wifiSet(ssid: String, password: String): String {
        require(ssid.isNotBlank()) { "SSID cannot be empty." }
        require('|' !in ssid && '|' !in password) { "SSID/password cannot contain the | character." }
        return WIFI_SET_PREFIX + ssid.trim() + "|" + password
    }

    /** 1..24 printable ASCII characters (frost.py) and ≤32 / no colon (web app); the stricter of both applies. */
    fun validateDeviceName(name: String): String? = when {
        name.isBlank() -> "Device name cannot be empty."
        name.length > 24 -> "Use 24 characters or fewer."
        name.any { it.code < 0x20 || it.code > 0x7E } -> "Use printable ASCII characters only."
        ':' in name -> "Device names cannot contain colons."
        else -> null
    }

    fun statsDay(yyyymmdd: String): String { require(yyyymmdd.length == 8 && yyyymmdd.all(Char::isDigit)) { "Date must be YYYYMMDD." }; return STATS_DAY_PREFIX + yyyymmdd }

    // ---- response parsers ----------------------------------------------------------
    fun isError(status: String) = status.startsWith("ERROR:")

    /** `DEVICE_MAC:AA:BB:CC:DD:EE:FF` → `AA:BB:CC:DD:EE:FF` */
    fun parseMac(status: String): String {
        val prefix = "DEVICE_MAC:"
        if (!status.startsWith(prefix)) throw FrostProtocolException(status, "Aura didn't share its details. Disconnect and connect again.")
        return status.removePrefix(prefix).trim()
    }

    data class DeviceInfo(val name: String?, val mac: String?)

    /** `DEVICE:name=FROST Office,mac=AA:BB:…` */
    fun parseDeviceInfo(status: String): DeviceInfo? {
        if (!status.startsWith("DEVICE:")) return null
        val map = status.removePrefix("DEVICE:").split(",").mapNotNull { item ->
            val i = item.indexOf('=')
            if (i < 0) null else item.substring(0, i).trim().lowercase() to item.substring(i + 1).trim()
        }.toMap()
        return DeviceInfo(map["name"], map["mac"])
    }

    fun parseDeviceName(status: String): String? = status.takeIf { it.startsWith("DEVICE_NAME:") }?.removePrefix("DEVICE_NAME:")

    private val OTA_VERSION = Regex("version\\s*=\\s*v?(\\d+(?:\\.\\d+){0,2})", RegexOption.IGNORE_CASE)
    private val OTA_BUSY = Regex("busy\\s*=\\s*(yes|no|true|false|1|0)", RegexOption.IGNORE_CASE)

    data class OtaInfo(val version: String?, val busy: Boolean)

    fun parseOtaInfo(response: String): OtaInfo {
        val v = OTA_VERSION.find(response)?.groupValues?.get(1)
        val busy = OTA_BUSY.find(response)?.groupValues?.get(1)?.lowercase()
        return OtaInfo(v?.let(::normalizeVersion), busy == "yes" || busy == "true" || busy == "1")
    }

    fun normalizeVersion(v: String): String { val p = v.split(".").toMutableList(); while (p.size < 3) p += "0"; return p.take(3).joinToString(".") }

    /** >0 when [remote] is newer than [local]; 0 when equal or either side unparsable (as `compareFirmwareVersions`). */
    fun compareVersions(remote: String?, local: String?): Int {
        fun parts(s: String?) = s?.trim()?.takeIf { Regex("^\\d+(\\.\\d+){0,2}$").matches(it) }?.split(".")?.map { it.toInt() }?.let { it + List(3 - it.size) { 0 } }
        val r = parts(remote) ?: return 0; val l = parts(local) ?: return 0
        for (i in 0..2) if (r[i] != l[i]) return if (r[i] > l[i]) 1 else -1
        return 0
    }

    /** `AA:BB:CC` → `AA-BB-CC` (Firestore document id). */
    fun sanitizeMac(mac: String) = mac.replace(":", "-")
}

/** An unexpected or error reply. [message] is safe to show; [status] keeps the original reply. */
class FrostProtocolException(val status: String, message: String = DeviceMessages.error(status)) : Exception(message)

/** Raw serial link to the characteristic. Implementations apply the 80 ms / 150 ms pacing. */
interface FrostLink {
    val isConnected: Boolean
    /** Write without response. */
    suspend fun send(command: String)
    /** Read the characteristic (after the status delay). */
    suspend fun readStatus(): String
    /** Asks the phone to pair with the device and waits for it. False when it was refused or timed out. */
    suspend fun pair(): Boolean = false
}

suspend fun FrostLink.sendAndRead(command: String): String { send(command); return readStatus() }

/** High-level operations over a [FrostLink]; identical sequences to `frost.py` / `ble.ts`. */
class FrostSession(private val link: FrostLink) {
    val isConnected: Boolean get() = link.isConnected

    /**
     * Sends a command and reads its reply. Aura refuses a command that changes something until the phone is paired
     * (encrypted link), so pair and send the refused command again.
     */
    private suspend fun ask(command: String): String {
        var status = link.sendAndRead(command)
        if (status == FrostProtocol.NOT_ENCRYPTED) status = pairAndResend(command)
        var retries = 0
        while (status == FrostProtocol.BUSY && retries++ < BUSY_RETRIES) { delay(BUSY_RETRY_MS); status = link.sendAndRead(command) }
        return status
    }

    /** Resending is safe: Aura did not run the refused command. Encryption can start a moment after pairing ends. */
    private suspend fun pairAndResend(command: String): String {
        if (!link.pair()) throw FrostProtocolException(FrostProtocol.NOT_ENCRYPTED)
        repeat(PAIRED_RETRIES) {
            delay(PAIRED_RETRY_MS)
            val status = try { link.sendAndRead(command) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!link.isConnected) throw e else null }
            if (status != null && status != FrostProtocol.NOT_ENCRYPTED && status != FrostProtocol.LINK_ENCRYPTED) return status
        }
        throw FrostProtocolException(FrostProtocol.NOT_ENCRYPTED)
    }

    /** Asks Aura for its active problems; null when there is nothing the user has to do (or the firmware can't tell). */
    suspend fun readAttention(): String? = DeviceMessages.attention(DeviceMessages.activeProblems(ask(FrostProtocol.ERRORS_GET)))

    suspend fun command(command: String): String {
        val status = ask(command)
        if (FrostProtocol.isError(status)) throw FrostProtocolException(status)
        return status
    }

    suspend fun readMac(): String = FrostProtocol.parseMac(ask(FrostProtocol.MAC_GET))

    suspend fun syncTime(now: java.time.LocalDateTime = java.time.LocalDateTime.now()): String {
        val status = ask(FrostProtocol.setTime(now))
        if (FrostProtocol.isError(status)) throw FrostProtocolException(status)
        return status
    }

    suspend fun otaInfo(): String = ask(FrostProtocol.OTA_INFO)

    /** Reads the characteristic without sending anything (frost.py option 13). */
    suspend fun readRaw(): String = link.readStatus()

    /** `JSON_BEGIN` → `JSON_CHUNK:` x N (40 chars) → `JSON_END`, expecting `OK:JSON_APPLIED`. */
    suspend fun sendJsonConfiguration(config: JsonObject, onProgress: (sent: Int, total: Int) -> Unit = { _, _ -> }): String {
        val json = config.toString()
        val begin = ask(FrostProtocol.JSON_BEGIN)
        if (begin != "OK:JSON_BEGIN" && begin != "OK") throw FrostProtocolException(begin)
        val chunks = json.chunked(FrostProtocol.JSON_CHUNK_SIZE)
        chunks.forEachIndexed { i, chunk ->
            link.send(FrostProtocol.JSON_CHUNK_PREFIX + chunk)
            onProgress(i + 1, chunks.size)
        }
        link.send(FrostProtocol.JSON_END)
        return waitUntilApplied()
    }

    /** Newer firmware first answers `OK:JSON_QUEUED` and reports the result once the configuration is really in use. */
    private suspend fun waitUntilApplied(): String {
        var status = ""
        repeat(APPLY_READS) {
            status = link.readStatus()
            if (status == "OK:JSON_APPLIED") return status
            if (FrostProtocol.isError(status)) throw FrostProtocolException(status)
            delay(APPLY_POLL_MS)
        }
        throw FrostProtocolException(status, DeviceMessages.NO_ANSWER)
    }

    enum class StatsMode { TODAY, HISTORY }

    /** Web-app flow: `STATS:TODAY|HISTORY` then `STATS:NEXT|HISTORY_NEXT` until the end marker (multi-line replies split on \n). */
    suspend fun collectStatistics(mode: StatsMode): List<String> {
        val first = if (mode == StatsMode.TODAY) FrostProtocol.STATS_TODAY else FrostProtocol.STATS_HISTORY
        val next = if (mode == StatsMode.TODAY) FrostProtocol.STATS_NEXT else FrostProtocol.STATS_HISTORY_NEXT
        val end = if (mode == StatsMode.TODAY) "STATS_END" else "HISTORY_END"
        val lines = mutableListOf<String>()
        var response = ask(first)
        repeat(FrostProtocol.MAX_STATS_LINES) {
            lines += response.split(Regex("\r?\n"))
            if (response.contains(end)) return lines
            response = ask(next)
        }
        throw FrostProtocolException(response, "Aura's history couldn't be read. Try again.")
    }

    /** Fallback used by the web app when the paged protocol is unsupported: `STATS:GET` then plain reads. */
    suspend fun collectStatisticsFallback(): List<String> {
        val lines = mutableListOf<String>()
        var response = ask(FrostProtocol.STATS_GET)
        repeat(FrostProtocol.MAX_STATS_LINES) {
            lines += response.split(Regex("\r?\n"))
            if (response.contains("STATS_END") || response.contains("DAY_END")) return lines
            response = link.readStatus()
        }
        return lines
    }

    /** Paged statistics with the same fallback as the web app, parsed into days. */
    suspend fun readStatistics(mode: StatsMode): List<DayStats> {
        val lines = try { collectStatistics(mode) } catch (e: FrostProtocolException) { collectStatisticsFallback() }
        return StatisticsParser.parse(lines)
    }

    /** `STATS:DAY:YYYYMMDD` then `STATS:NEXT` until `HISTORY_DAY_END` (frost.py option 16). */
    suspend fun readStatisticsForDate(yyyymmdd: String): List<DayStats> {
        var line = ask(FrostProtocol.statsDay(yyyymmdd))
        if (FrostProtocol.isError(line)) throw FrostProtocolException(line)
        val lines = mutableListOf(line)
        var n = 0
        while (line != "HISTORY_DAY_END" && n++ < FrostProtocol.MAX_HISTORY_LINES) {
            line = ask(FrostProtocol.STATS_NEXT)
            lines += line
            if (FrostProtocol.isError(line)) throw FrostProtocolException(line)
        }
        return StatisticsParser.parse(lines)
    }

    private companion object {
        const val BUSY_RETRIES = 3
        const val BUSY_RETRY_MS = 400L
        const val PAIRED_RETRIES = 10
        const val PAIRED_RETRY_MS = 500L
        /** About 16 s with the read delay; Aura may wait up to 10 s before it applies a configuration. */
        const val APPLY_READS = 40
        const val APPLY_POLL_MS = 250L
    }
}
