package com.frostactive.aura.domain.music

/** The three device audio slots that take a track list (`audio.<category>.tracks`). */
enum class MusicCategory(val key: String, val title: String) {
    POMODORO("pomodoro", "Pomodoro"), MEDITATION("meditation", "Meditation"), HEALING("healing", "Healing")
}

data class MusicTrack(val music: String, val musicId: Int)

/**
 * Port of `src/services/musicCatalog.ts`: the published Google Sheet CSV with a `music` and a `music id`
 * column. Rows without a name or a non-negative integer id are skipped, exact duplicates are dropped and the
 * list is sorted by name (case-insensitive), then id.
 */
object MusicCatalog {
    class CatalogException(message: String) : Exception(message)

    fun parseCsvRows(csv: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        fun endRow() {
            row.add(field.toString()); field.clear()
            if (row.any { it.isNotBlank() }) rows.add(row)
            row = mutableListOf()
        }
        while (i < csv.length) {
            val c = csv[i]
            if (quoted) {
                when {
                    c == '"' && i + 1 < csv.length && csv[i + 1] == '"' -> { field.append('"'); i++ }
                    c == '"' -> quoted = false
                    else -> field.append(c)
                }
            } else when {
                c == '"' && field.isEmpty() -> quoted = true
                c == ',' -> { row.add(field.toString()); field.clear() }
                c == '\n' || c == '\r' -> { if (c == '\r' && i + 1 < csv.length && csv[i + 1] == '\n') i++; endRow() }
                else -> field.append(c)
            }
            i++
        }
        endRow()
        return rows
    }

    fun parse(csv: String): List<MusicTrack> {
        val all = parseCsvRows(csv)
        val header = all.firstOrNull() ?: throw CatalogException("Music sheet is empty or does not contain a header row.")
        val headers = header.map { it.removePrefix("\uFEFF").trim().lowercase().replace(Regex("\\s+"), "_") }
        val musicIndex = headers.indexOf("music")
        val idIndex = headers.indexOf("music_id")
        if (musicIndex < 0 || idIndex < 0) throw CatalogException("Music sheet must have music and music id columns.")

        val seen = HashSet<Pair<Int, String>>()
        val tracks = mutableListOf<MusicTrack>()
        for (r in all.drop(1)) {
            val music = r.getOrNull(musicIndex)?.trim().orEmpty()
            val idText = r.getOrNull(idIndex)?.trim().orEmpty()
            val id = parseId(idText) ?: continue
            if (music.isEmpty() || !seen.add(id to music)) continue
            tracks += MusicTrack(music, id)
        }
        return tracks.sortedWith(compareBy<MusicTrack, String>(String.CASE_INSENSITIVE_ORDER) { it.music }.thenBy { it.musicId })
    }

    /** JavaScript `Number(text)` restricted to safe non-negative integers (so "7", "7.0" and "0x7" all count). */
    private fun parseId(text: String): Int? {
        if (text.isEmpty()) return null
        val d = when {
            text.startsWith("0x", true) -> text.drop(2).toLongOrNull(16)?.toDouble()
            else -> text.toDoubleOrNull()?.takeUnless { text.endsWith("d", true) || text.endsWith("f", true) }
        } ?: return null
        if (d < 0 || d != Math.floor(d) || d > Int.MAX_VALUE) return null
        return d.toInt()
    }

    /** `cfgSetMusicTracks`: keeps order, drops duplicates and invalid ids. */
    fun normalizeSelection(ids: List<Int>): List<Int> = ids.filter { it >= 0 }.distinct()

    fun toggle(selection: List<Int>, musicId: Int): List<Int> =
        if (musicId in selection) selection - musicId else selection + musicId

    /** "Selected Music Name" line under the button. Ids missing from the sheet show as "Unavailable track". */
    fun selectedNames(selection: List<Int>, tracks: List<MusicTrack>?): String = when {
        selection.isEmpty() -> "----"
        tracks == null -> "Loading…"
        else -> selection.joinToString(", ") { id -> tracks.firstOrNull { it.musicId == id }?.music ?: "Unavailable track" }
    }
}
