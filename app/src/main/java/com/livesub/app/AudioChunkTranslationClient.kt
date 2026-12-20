package com.livesub.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Sends short 16 kHz mono PCM chunks to Vercel for direct translated subtitle generation. */
object AudioChunkTranslationClient {
    // Process chunks strictly in capture order. This is important because each
    // overlapping chunk uses the preceding translated subtitle as context to
    // suppress duplicate words at the overlap boundary. Parallel requests could
    // start before that context exists and produce repeated or inconsistent cues.
    // A single worker also keeps memory/context ordering deterministic.
    private val requests = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { task -> Thread(task, "LiveSubAudioSubtitle").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )

    fun translateAudio(
        endpoint: String,
        apiKey: String,
        pcm: ByteArray,
        targetLanguage: String,
        recentContextProvider: () -> List<String>,
        callback: (Result<String>) -> Unit
    ) {
        requests.execute {
            var connection: HttpURLConnection? = null
            try {
                val base = endpoint.trim().trimEnd('/')
                val uri = URI(base)
                require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
                    uri.query == null && uri.fragment == null) {
                    "Enter a valid HTTPS LiveSub server address"
                }
                // Read context only when this chunk reaches the head of the FIFO.
                // The previous chunk's callback has then already updated memory.
                val body = JSONObject().apply {
                    put("audio_base64", Base64.encodeToString(pcm, Base64.NO_WRAP))
                    put("target_language", targetLanguage.substringBefore("-"))
                    put("recent_context", JSONArray(recentContextProvider().takeLast(3)))
                }.toString()
                connection = (URL("$base/audio-translate").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 6000
                    readTimeout = 65000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("X-API-Key", apiKey)
                }
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status !in 200..299) {
                    val detail = try { JSONObject(response).optString("detail").take(180) }
                    catch (_: Exception) { "" }
                    error(if (detail.isNotBlank()) detail else "LiveSub speech server returned HTTP $status")
                }
                val translated = JSONObject(response).optString("translated_text").trim()
                callback(Result.success(translated))
            } catch (error: Exception) {
                callback(Result.failure(error))
            } finally {
                connection?.disconnect()
            }
        }
    }
}
