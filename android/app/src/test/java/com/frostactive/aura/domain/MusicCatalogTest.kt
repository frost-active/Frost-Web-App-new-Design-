package com.frostactive.aura.domain

import com.frostactive.aura.domain.music.MusicCatalog
import com.frostactive.aura.domain.music.MusicCategory
import com.frostactive.aura.domain.music.MusicTrack
import com.frostactive.aura.domain.schedule.DeviceSchedule
import com.frostactive.aura.domain.schedule.ScheduleEdits
import org.junit.Assert.*
import org.junit.Test

class MusicCatalogTest {
    @Test fun `parses quoted fields, CRLF and a BOM header`() {
        val csv = "\uFEFFMusic,Music ID\r\n\"Rain, soft\",12\r\n\"Say \"\"hi\"\"\",3\r\n"
        assertEquals(listOf(MusicTrack("Rain, soft", 12), MusicTrack("Say \"hi\"", 3)), MusicCatalog.parse(csv))
    }

    @Test fun `skips invalid rows, drops duplicates and sorts by name then id`() {
        val csv = "music,music_id\nbeta,2\nAlpha,9\nalpha,1\nbeta,2\n,5\nNo id,\nNeg,-1\nFrac,1.5\n\n"
        assertEquals(listOf(MusicTrack("alpha", 1), MusicTrack("Alpha", 9), MusicTrack("beta", 2)), MusicCatalog.parse(csv))
    }

    @Test fun `missing columns are an error`() {
        assertThrows(MusicCatalog.CatalogException::class.java) { MusicCatalog.parse("name,id\na,1") }
        assertThrows(MusicCatalog.CatalogException::class.java) { MusicCatalog.parse("") }
    }

    @Test fun `selection toggles, names and schedule round trip`() {
        val tracks = listOf(MusicTrack("Ocean", 4))
        assertEquals(listOf(4, 7), MusicCatalog.toggle(listOf(4), 7))
        assertEquals(listOf(7), MusicCatalog.toggle(listOf(4, 7), 4))
        assertEquals("Ocean, Unavailable track", MusicCatalog.selectedNames(listOf(4, 99), tracks))
        assertEquals("----", MusicCatalog.selectedNames(emptyList(), tracks))

        var s = DeviceSchedule.factoryDefault()
        s = ScheduleEdits.setMusicTracks(s, MusicCategory.HEALING, listOf(3, 3, -1, 8))
        assertEquals(listOf(3, 8), s.healing.tracks)
        assertEquals(listOf(3, 8), ScheduleEdits.musicTracksOf(s, MusicCategory.HEALING))
        assertTrue(ScheduleEdits.musicTracksOf(s, MusicCategory.POMODORO).isEmpty())
    }
}
