package com.frostactive.aura.data.repo

import com.frostactive.aura.BuildConfig
import com.frostactive.aura.domain.music.MusicCatalog
import com.frostactive.aura.domain.music.MusicTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** `fetchMusicCatalog()`: downloads the published music sheet CSV (no caching, like the web's `cache: 'no-store'`). */
@Singleton
class MusicRepository @Inject constructor() {
    suspend fun fetchCatalog(): List<MusicTrack> = withContext(Dispatchers.IO) {
        val url = BuildConfig.MUSIC_SHEET_CSV_URL.trim()
        if (url.isEmpty()) throw MusicCatalog.CatalogException("Music sheet is not configured. Set MUSIC_SHEET_CSV_URL and rebuild the app.")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000; conn.readTimeout = 15_000; conn.useCaches = false
            conn.instanceFollowRedirects = true
            val code = conn.responseCode
            if (code !in 200..299) throw MusicCatalog.CatalogException("Music sheet request failed ($code).")
            MusicCatalog.parse(conn.inputStream.bufferedReader(Charsets.UTF_8).readText())
        } finally { conn.disconnect() }
    }
}
