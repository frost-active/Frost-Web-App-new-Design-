package com.frostactive.aura.data.repo

import com.frostactive.aura.BuildConfig
import com.frostactive.aura.data.ble.FrostDeviceManager
import com.frostactive.aura.domain.ble.FrostProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

data class FirmwareStatus(
    val version: String?, val latest: String?, val updateAvailable: Boolean, val busy: Boolean, val synced: Boolean,
)

/** `DeviceFirmwareSync.ts`: OTA:INFO → compare with the published version manifest → save to the device doc. */
@Singleton
class FirmwareRepository @Inject constructor(
    private val manager: FrostDeviceManager,
    private val devices: DeviceRepository,
) {
    suspend fun refresh(uid: String, mac: String): FirmwareStatus {
        var info = FrostProtocol.OtaInfo(null, false)
        var lastError: String? = null
        for (attempt in 0 until 3) {
            try {
                val response = manager.withSession { it.otaInfo() }
                info = FrostProtocol.parseOtaInfo(response)
                if (info.version != null) break
            } catch (e: Exception) { lastError = e.message }
            if (attempt < 2) delay(600)
        }
        val synced = info.version != null
        val latest = fetchLatestVersion() ?: devices.getDevice(uid, mac).latestFirmwareVersion
        val current = info.version ?: devices.getDevice(uid, mac).firmwareVersion
        val available = FrostProtocol.compareVersions(latest, current) > 0
        runCatching {
            devices.saveFirmware(uid, mac, buildMap {
                put("firmware_info_synced", synced)
                put("firmware_ota_busy", info.busy)
                put("firmware_last_checked_at", System.currentTimeMillis())
                put("firmware_update_available", available)
                if (current != null) put("firmware_version", current)
                if (latest != null) put("latest_firmware_version", latest)
            })
        }
        return FirmwareStatus(current, latest, available, info.busy, synced).also { if (!synced && lastError != null) throw IllegalStateException(lastError) }
    }

    private suspend fun fetchLatestVersion(): String? = withContext(Dispatchers.IO) {
        try {
            val conn = URL(BuildConfig.FIRMWARE_MANIFEST_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000; conn.readTimeout = 8000; conn.useCaches = false
            if (conn.responseCode != 200) return@withContext null
            val v = Json.parseToJsonElement(conn.inputStream.bufferedReader().readText()).jsonObject["version"]?.jsonPrimitive?.content
            v?.takeIf { Regex("^\\d+(\\.\\d+){0,2}$").matches(it.trim()) }
        } catch (_: Exception) { null }
    }
}
