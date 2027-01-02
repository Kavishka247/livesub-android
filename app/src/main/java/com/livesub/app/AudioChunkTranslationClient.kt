package com.livesub.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.TreeMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class AudioSubtitleResult(
    val transcript: String,
    val translatedText: String,
    val sourceLanguage: String
)

/** Cloudflare Workers AI two-stage pipeline: Whisper transcription, then M2M100 translation. */
object AudioChunkTranslationClient {
    fun warmup(endpoint: String, apiKey: String) {
        Thread({
            try {
                request(endpoint, "/health", apiKey, "GET", null, 4000)
            } catch (_: Exception) {
                // Warm-up is optional; the first real request reports actionable errors.
            }
        }, "LiveSubServerWarmup").apply { isDaemon = true; start() }
    }

    private fun request(
        endpoint: String,
        path: String,
        apiKey: String,
        method: String,
        body: String?,
        timeoutMs: Int
    ): JSONObject {
        val base = endpoint.trim().trimEnd('/')
        val uri = URI(base)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
            uri.query == null && uri.fragment == null) {
            "Enter a valid HTTPS LiveSub server address"
        }
        val connection = (URL("$base$path").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.connectTimeout = 6000
            connection.readTimeout = timeoutMs
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("X-API-Key", apiKey)
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try { JSONObject(raw).optString("detail").take(180) }
                    catch (_: Exception) { "" }
                error(if (detail.isNotBlank()) "LiveSub server HTTP $status: $detail"
                    else "LiveSub server returned HTTP $status")
            }
            return JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }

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

    // Keep only one waiting audio window. If inference falls behind, discard
    // the oldest queued window so subtitles stay close to the currently playing video.
    private class PendingAudioRequest(
        val onDropped: () -> Unit,
        val work: () -> Unit
    ) : Runnable {
        override fun run() = work()
    }

    private val requests = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(1),
        { task -> Thread(task, "LiveSubAudioSubtitle").apply { isDaemon = true } },
        { task, executor ->
            val oldest = executor.queue.poll()
            if (oldest is PendingAudioRequest) oldest.onDropped()
            if (!executor.isShutdown) executor.execute(task)
        }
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
        try {
            requests.execute(PendingAudioRequest(
                onDropped = {
                    deliverInOrder(requestId, callback, Result.failure(
                        IllegalStateException("Audio backlog skipped an older segment to keep subtitles live.")
                    ))
                },
                work = {
                try {
                    if (!sessionIsCurrent()) {
                        deliverInOrder(requestId, callback,
                            Result.failure(IllegalStateException("Audio session changed; old audio ignored.")))
                        return@execute
                    }
                    val transcribeBody = JSONObject().apply {
                        put("audio_base64", Base64.encodeToString(pcm, Base64.NO_WRAP))
                        val selectedSource = sourceLanguageProvider()
                        if (selectedSource.isNotBlank() && selectedSource != "auto") {
                            put("source_language", selectedSource.substringBefore("-"))
                        }
                        put("recent_context", JSONArray(recentContextProvider().takeLast(3)))
                    }.toString()
                    val asr = request(endpoint, "/transcribe", apiKey, "POST", transcribeBody, 30000)
                    val transcript = asr.optString("recognized_text").trim()
                    var detected = asr.optString("source_language").trim().substringBefore("-").lowercase()
                    if (detected.isBlank()) detected = sourceLanguageProvider().substringBefore("-").lowercase()
                    if (transcript.isBlank()) {
                        deliverInOrder(requestId, callback,
                            Result.failure(IllegalStateException("Whisper did not detect speech in this audio chunk.")))
                        return@execute
                    }
                    if (detected.isBlank() || detected == "auto" || detected == "und") {
                        deliverInOrder(requestId, callback,
                            Result.failure(IllegalStateException("Speech was transcribed, but its language was not detected. Select the spoken language manually and retry.")))
                        return@execute
                    }
                    val translateBody = JSONObject().apply {
                        put("text", transcript.take(1200))
                        put("source_language", detected)
                        put("target_language", targetLanguage.substringBefore("-"))
                        put("recent_context", JSONArray(recentContextProvider().takeLast(3)))
                    }.toString()
                    val translated = request(endpoint, "/translate", apiKey, "POST", translateBody, 30000)
                        .optString("translated_text").trim()
                    if (translated.isBlank()) error("Translation model returned an empty result")
                    if (!sessionIsCurrent()) {
                        deliverInOrder(requestId, callback,
                            Result.failure(IllegalStateException("Audio session changed; old result ignored.")))
                    } else {
                        deliverInOrder(requestId, callback,
                            Result.success(AudioSubtitleResult(transcript, translated, detected)))
                    }
                } catch (error: Exception) {
                    deliverInOrder(requestId, callback, Result.failure(error))
                }
                }
            }))
        } catch (error: Exception) {
            deliverInOrder(requestId, callback, Result.failure(error))
        }
    }
}
