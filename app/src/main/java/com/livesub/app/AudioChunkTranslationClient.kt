package com.livesub.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Sends short 16 kHz mono PCM chunks to the LiveSub Whisper speech recognizer. */
object AudioChunkTranslationClient {
    private class PendingAudioRequest(
        private val onDropped: () -> Unit,
        private val work: () -> Unit
    ) : Runnable {
        override fun run() = work()
        fun reportDropped() = onDropped()
    }

    // A bounded queue prevents subtitles from drifting many seconds behind playback.
    private val requests = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        // Keep two waiting segments so temporary inference delays do not immediately
        // discard the next complete speech window. The queue remains bounded.
        ArrayBlockingQueue(2),
        { task -> Thread(task, "LiveSubWhisperASR").apply { isDaemon = true } },
        { task, executor ->
            val oldest = executor.queue.poll()
            if (oldest is PendingAudioRequest) oldest.reportDropped()
            if (!executor.isShutdown) executor.execute(task)
        }
    )

    fun transcribe(
        endpoint: String,
        apiKey: String,
        pcm: ByteArray,
        sourceLanguage: String,
        recentContext: List<String>,
        callback: (Result<String>) -> Unit
    ) {
        requests.execute(PendingAudioRequest(
            onDropped = {
                callback(Result.failure(IllegalStateException(
                    "Audio processing is overloaded; an older segment was skipped to reduce subtitle delay."
                )))
            },
            work = {
                var connection: HttpURLConnection? = null
                try {
                    val base = endpoint.trim().trimEnd('/')
                    val uri = URI(base)
                    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
                        uri.query == null && uri.fragment == null) {
                        "Enter a valid HTTPS LiveSub server address"
                    }
                    val body = JSONObject().apply {
                        put("audio_base64", Base64.encodeToString(pcm, Base64.NO_WRAP))
                        put("source_language", sourceLanguage.substringBefore("-"))
                        put("recent_context", JSONArray(recentContext.takeLast(3)))
                    }.toString()
                    connection = (URL("$base/transcribe").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 6000
                        readTimeout = 30000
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
                    val recognized = JSONObject(response).optString("recognized_text").trim()
                    callback(Result.success(recognized))
                } catch (error: Exception) {
                    callback(Result.failure(error))
                } finally {
                    connection?.disconnect()
                }
            }
        ))
    }
}
