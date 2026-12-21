package com.frostactive.aura.data.net

import com.frostactive.aura.core.IoDispatcher
import com.frostactive.aura.domain.assistant.AuraHttpResponse
import com.frostactive.aura.domain.assistant.AuraScheduler
import com.frostactive.aura.domain.assistant.AuraTransport
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Plain HttpURLConnection client for the Aura scheduler service (no extra networking dependency). */
@Singleton
class HttpAuraTransport @Inject constructor(@IoDispatcher private val io: CoroutineDispatcher) : AuraTransport {
    override suspend fun post(url: String, jsonBody: String): AuraHttpResponse = runInterruptible(io) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..399) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            AuraHttpResponse(status, body)
        } finally {
            conn.disconnect()
        }
    }

    private companion object { const val TIMEOUT_MS = AuraScheduler.DEFAULT_TIMEOUT_MS.toInt() }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AuraModule {
    @Binds abstract fun transport(impl: HttpAuraTransport): AuraTransport
}
