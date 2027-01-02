package com.livesub.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class AudioSubtitleResult(
    val transcript: String,
    val translatedText: String,
    val sourceLanguage: String
)

/** Cloud ASR fallback for source languages without the on-device streaming model. */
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
        val connection = URL("$base$path").openConnection() as HttpURLConnection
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
    private val latestRequestId = AtomicLong(-1L)
    private val submissionLock = Any()

    // One active request plus one newest pending request. When a slow Whisper
    // request falls behind, discard the older pending chunk rather than
    // translating audio from many seconds ago.
    private val requests = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(1),
        { task -> Thread(task, "LiveSubAudioSubtitle").apply { isDaemon = true } },
        { task, executor ->
            if (executor.isShutdown) throw RejectedExecutionException("Audio translation worker is stopped")
            executor.queue.poll()
            if (!executor.queue.offer(task)) {
                throw RejectedExecutionException("Could not queue the newest audio chunk")
            }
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
        latestRequestId.set(requestId)
        fun complete(result: Result<AudioSubtitleResult>) {
            if (latestRequestId.get() == requestId && sessionIsCurrent()) callback(result)
        }

        val task = Runnable {
            try {
                if (latestRequestId.get() != requestId || !sessionIsCurrent()) return@Runnable
                val transcribeBody = JSONObject().apply {
                    put("audio_base64", Base64.encodeToString(pcm, Base64.NO_WRAP))
                    val selectedSource = sourceLanguageProvider()
                    if (selectedSource.isNotBlank() && selectedSource != "auto") {
                        put("source_language", selectedSource.substringBefore("-"))
                    }
                    put("recent_context", JSONArray(recentContextProvider().takeLast(3)))
                }.toString()
                val asr = request(endpoint, "/transcribe", apiKey, "POST", transcribeBody, 30000)
                if (latestRequestId.get() != requestId || !sessionIsCurrent()) return@Runnable
                val transcript = asr.optString("recognized_text").trim()
                var detected = asr.optString("source_language").trim().substringBefore("-").lowercase()
                if (detected.isBlank()) detected = sourceLanguageProvider().substringBefore("-").lowercase()
                if (transcript.isBlank()) {
                    complete(Result.failure(IllegalStateException("Speech was not detected in this audio window.")))
                    return@Runnable
                }
                if (detected.isBlank() || detected == "auto" || detected == "und") {
                    complete(Result.failure(IllegalStateException("Speech was transcribed, but its language was not detected. Select the spoken language manually and retry.")))
                    return@Runnable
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
                complete(Result.success(AudioSubtitleResult(transcript, translated, detected)))
            } catch (error: Exception) {
                complete(Result.failure(error))
            }
        }
        try {
            synchronized(submissionLock) {
                requests.execute(task)
            }
        } catch (error: Exception) {
            complete(Result.failure(error))
        }
    }
}
