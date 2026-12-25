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
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicLong

/** Recognition and localized subtitle returned for one audio window. */
data class AudioSubtitleResult(
    val transcript: String,
    val translatedText: String,
    val sourceLanguage: String
)

/** Sends short 16 kHz mono PCM chunks to Vercel for direct translated subtitle generation. */
object AudioChunkTranslationClient {
    /** Best-effort serverless warm-up; never blocks audio capture or the UI. */
    fun warmup(endpoint: String, apiKey: String) {
        Thread({
            var connection: HttpURLConnection? = null
            try {
                val base = endpoint.trim().trimEnd('/')
                connection = (URL("$base/audio-translate").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 2500
                    readTimeout = 2500
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("X-API-Key", apiKey)
                }
                connection.outputStream.use {
                    it.write("{\\"warmup\\":true}".toByteArray(StandardCharsets.UTF_8))
                }
                // A 200 confirms the warm-up path; errors are intentionally
                // ignored because this is only an optimization.
                connection.responseCode
            } catch (_: Exception) {
                // Real audio requests remain responsible for reporting errors.
            } finally {
                connection?.disconnect()
            }
        }, "LiveSubServerWarmup").apply { isDaemon = true; start() }
    }

    // One worker preserves dialogue context: each completed translation updates
    // SubtitleContextMemory before the next audio window snapshots recent context.
    // A bounded queue absorbs short inference slowdowns without unbounded memory use.
    private val sequence = AtomicLong(0L)
    private val deliveryLock = Any()
    private val completed = TreeMap<Long, Pair<(Result<AudioSubtitleResult>) -> Unit, Result<AudioSubtitleResult>>>()
    private var nextDelivery = 0L

    private fun deliverInOrder(
        id: Long,
        callback: (Result<AudioSubtitleResult>) -> Unit,
        result: Result<AudioSubtitleResult>
    ) {
        synchronized(deliveryLock) {
            completed[id] = callback to result
            while (true) {
                val ready = completed.remove(nextDelivery) ?: break
                nextDelivery++
                ready.first(ready.second)
            }
        }
    }

    private val requests = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        // Keep the backlog short. Older queued audio is skipped rather than
        // displaying subtitles for a scene that has already moved on.
        LinkedBlockingQueue<Runnable>(3),
        { task -> Thread(task, "LiveSubAudioSubtitle").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )

    fun translateAudio(
        endpoint: String,
        apiKey: String,
        pcm: ByteArray,
        targetLanguage: String,
        sourceLanguageProvider: () -> String,
        recentContextProvider: () -> List<String>,
        sessionIsCurrent: () -> Boolean,
        callback: (Result<AudioSubtitleResult>) -> Unit
    ) {
        val requestId = sequence.getAndIncrement()
        val queuedAtNanos = System.nanoTime()
        try {
        requests.execute {
            var connection: HttpURLConnection? = null
            try {
                if (!sessionIsCurrent() ||
                    System.nanoTime() - queuedAtNanos > TimeUnit.SECONDS.toNanos(7)) {
                    deliverInOrder(
                        requestId, callback,
                        Result.failure(IllegalStateException("Skipped old audio; waiting for current dialogue."))
                    )
                    return@execute
                }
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
                    put("source_language", sourceLanguageProvider())
                    put("recent_context", JSONArray(recentContextProvider().takeLast(3)))
                }.toString()
                connection = (URL("$base/audio-translate").openConnection() as HttpURLConnection).apply {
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
                val payload = JSONObject(response)
                val translated = payload.optString("translated_text").trim()
                val transcript = payload.optString("transcript").trim()
                val sourceLanguage = payload.optString("source_language", "und").trim()
                if (!sessionIsCurrent()) {
                    deliverInOrder(
                        requestId, callback,
                        Result.failure(IllegalStateException("Audio session changed; old result ignored."))
                    )
                } else {
                    deliverInOrder(
                        requestId,
                        callback,
                        Result.success(AudioSubtitleResult(transcript, translated, sourceLanguage))
                    )
                }
            } catch (error: Exception) {
                deliverInOrder(requestId, callback, Result.failure(error))
            } finally {
                connection?.disconnect()
            }
        }
        } catch (error: Exception) {
            deliverInOrder(requestId, callback, Result.failure(error))
        }
    }
}
