package com.frostactive.aura.domain

import com.frostactive.aura.domain.ble.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

/** Refuses changes until paired, like the firmware on Frost_Spiritual. */
private class PairingLink(private val accept: Boolean = true, private val encryptedAfter: Int = 2) : FrostLink {
    val sent = mutableListOf<String>()
    var pairCalls = 0
    private var bonded = false
    private var refusedSincePairing = 0
    private val replies = ArrayDeque<String>()
    override val isConnected = true
    override suspend fun pair(): Boolean { pairCalls++; bonded = accept; return accept }
    override suspend fun send(command: String) {
        sent += command
        if (command == "MAC:GET") { replies += "DEVICE_MAC:AA"; return }
        if (command.startsWith("JSON_CHUNK:")) return
        if (!bonded || refusedSincePairing++ < encryptedAfter - 1) { replies += "ERROR:NOT_ENCRYPTED"; return }
        when (command) {
            "JSON_BEGIN" -> replies += "OK:JSON_BEGIN"
            "JSON_END" -> { replies += "OK:JSON_QUEUED"; replies += "OK:JSON_QUEUED"; replies += "OK:JSON_APPLIED" }
            else -> replies += "OK"
        }
    }
    override suspend fun readStatus() = replies.removeFirst()
}

class PairingTest {
    @Test fun `reading works unpaired and the first change pairs once`() = runTest {
        val link = PairingLink()
        val s = FrostSession(link)
        assertEquals("AA", s.readMac()); assertEquals(0, link.pairCalls)
        s.command("DND:ON"); s.command("DND:OFF")
        assertEquals(1, link.pairCalls)
        assertEquals(listOf("MAC:GET", "DND:ON", "DND:ON", "DND:ON", "DND:OFF"), link.sent)
    }

    @Test fun `a refused pairing ends with a plain message`() = runTest {
        val e = runCatching { FrostSession(PairingLink(accept = false)).command("DND:ON") }.exceptionOrNull()
        assertEquals(DeviceMessages.PAIRING_FAILED, e!!.message)
    }

    @Test fun `habits are sent once paired and count only when applied`() = runTest {
        val link = PairingLink()
        assertEquals("OK:JSON_APPLIED", FrostSession(link).sendJsonConfiguration(buildJsonObject { put("a", 1) }))
        assertEquals("JSON_CHUNK:{\"a\":1}", link.sent.single { it.startsWith("JSON_CHUNK:") })
    }

    @Test fun `habits that are never applied time out`() = runTest {
        val link = FakeLink(ArrayDeque(listOf("OK:JSON_BEGIN") + List(100) { "OK:JSON_QUEUED" }))
        val e = runCatching { FrostSession(link).sendJsonConfiguration(buildJsonObject { put("a", 1) }) }.exceptionOrNull()
        assertEquals(DeviceMessages.NO_ANSWER, e!!.message)
    }

    @Test fun `a busy device is asked again`() = runTest {
        val link = FakeLink(ArrayDeque(listOf("ERROR:BUSY", "ERROR:BUSY", "OK")))
        assertEquals("OK", FrostSession(link).command("SET VOLUME 5"))
        assertEquals(3, link.sent.size)
    }
}

class DeviceMessagesTest {
    @Test fun `no device code reaches the user`() {
        val replies = listOf("ERROR:NOT_ENCRYPTED", "ERROR:JSON_BEGIN_REQUIRED", "ERROR:NEW_THING", "ERROR:VOLUME_SET").map(DeviceMessages::error) +
            listOf("OTA:DOWNLOADING:40", "OTA:ERROR:NO_WIFI_CREDENTIALS", "OTA:WAITING_AUDIO_UPLOAD", "OK:OTA_CHECK_QUEUED", "OTA_INFO:version=1.2.0,busy=no",
                "WIFI:credentials=yes,connected=no,ssid=Home", "BOTTLE:state=0,valid=1,empty=1.0,full=2.0,capacity=500", "DEVICE:name=FROST,mac=AA").map(DeviceMessages::describe)
        replies.forEach { assertFalse(it, Regex("ERROR|_|=|JSON|OTA|BLE").containsMatchIn(it)) }
        assertEquals("Your bottle is saved. It holds 500 ml.", replies[10])
    }

    @Test fun `attention names the most important lasting problem only`() {
        assertEquals(listOf(3, 30), DeviceMessages.activeProblems("OK:ERRORS:active=03,30;log=03@17"))
        assertTrue(DeviceMessages.activeProblems("OK:ERRORS:active=;log=").isEmpty())
        assertTrue(DeviceMessages.attention(listOf(8, 3))!!.startsWith("Aura needs attention. The speaker"))
        assertNull(DeviceMessages.attention(listOf(30, 36, 40)))
    }
}

class DeviceTasksTest {
    private fun tasks(vararg replies: String): DeviceTasks { val q = ArrayDeque(replies.toList()); return DeviceTasks { q.removeFirst() } }
    private fun b(state: Int, values: String = "capacity=0", valid: Int = 0) = "BOTTLE:state=$state,valid=$valid,$values"

    @Test fun `bottle is saved only when setup has finished`() = runTest {
        val steps = mutableListOf<String>()
        tasks(b(0), "OK", b(0), b(1), b(3), b(8)).setUpBottle { steps += it }
        assertEquals(listOf("Take your bottle off Aura.", "Put your empty bottle on Aura."), steps)
        tasks(b(0, "capacity=500", 1), "OK", b(7), b(0, "capacity=750", 1)).setUpBottle {}
        assertTrue(runCatching { tasks(b(0, "capacity=500", 1), "OK", b(7), b(0, "capacity=500", 1)).setUpBottle {} }.isFailure)
        assertTrue(runCatching { tasks(b(0), "OK", b(1), b(9)).setUpBottle {} }.exceptionOrNull()!!.message!!.contains("cancelled"))
    }

    @Test fun `sounds are counted and a refused file can be sent again`() = runTest {
        val seen = mutableListOf<SoundsStatus>()
        val n = tasks("AUDIO_UPLOAD_STARTED", "AUDIO_UPLOAD_STOPPED", "AUDIO_UPLOAD_READY mode=ap ssid=FROST_Audio_D94E pass=pw12 ip=192.168.4.1 port=80 token=x",
            "AUDIO_UPLOAD_ERROR:NOT_MP3", "AUDIO_UPLOAD_OK:1000.mp3 bytes=5", "AUDIO_UPLOAD_STOPPED").addSounds { seen += it }
        assertEquals(1, n)
        assertEquals(SoundsStatus.Ready("FROST_Audio_D94E", "pw12", "http://192.168.4.1/"), seen[1])
        assertTrue(runCatching { tasks("AUDIO_UPLOAD_STARTED", "AUDIO_UPLOAD_ERROR:SD_MOUNT").addSounds {} }.exceptionOrNull()!!.message!!.contains("SD card"))
    }
}
