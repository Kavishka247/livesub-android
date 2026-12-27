package com.livesub.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.TreeMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class AudioSubtitleResult(
    val transcript: String,
    val translatedText: String,
    val sourceLanguage: String
)

/** Two-stage live subtitle pipeline: Whisper speech recognition followed by contextual film-dialogue translation. */
object AudioChunkTranslationClient {
    /** Remove only a confirmed repeated leading phrase caused by overlapping capture windows. */
    private fun removeLeadingOverlap(transcript: String, recentContext: List<String>): String {
        val current = transcript.trim()
        val last = recentContext.lastOrNull() ?: return current
        val previous = Regex("(?im)^Source:\\s*([^\\n]+)").find(last)?.groupValues?.getOrNull(1).orEmpty()
        if (previous.isBlank()) return current
        val tokenRegex = Regex("[\\p{L}\\p{N}]+(?:['’][\\p{L}]+)?")
        val previousTokens = tokenRegex.findAll(previous).toList()
        val currentTokens = tokenRegex.findAll(current).toList()
        val max = minOf(14, previousTokens.size, currentTokens.size)
        var overlap = 0
        for (size in max downTo 3) {
            val a = previousTokens.takeLast(size).map { it.value.lowercase() }
            val b = currentTokens.take(size).map { it.value.lowercase() }
            if (a == b) { overlap = size; break }
        }
        if (overlap == 0) return current
        val end = currentTokens[overlap - 1].range.last + 1
        return current.substring(end).trim().trimStart(',', '.', ';', ':', '!', '?', '—', '-')
    }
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

    private val requests = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(8),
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
        try {
            requests.execute {
                try {
                    if (!sessionIsCurrent()) {
                        deliverInOrder(requestId, callback,
                            Result.failure(IllegalStateException("Audio session changed; old audio ignored.")))
                        return@execute
                    }
                    val recentContext = recentContextProvider().takeLast(3)
                    val transcribeBody = JSONObject().apply {
                        put("audio_base64", Base64.encodeToString(pcm, Base64.NO_WRAP))
                        val selectedSource = sourceLanguageProvider()
                        if (selectedSource.isNotBlank() && selectedSource != "auto") {
                            put("source_language", selectedSource.substringBefore("-"))
                        }
                        put("recent_context", JSONArray(recentContext))
                    }.toString()
                    val asr = request(endpoint, "/transcribe", apiKey, "POST", transcribeBody, 30000)
                    val rawTranscript = asr.optString("recognized_text", asr.optString("transcript")).trim()
                    val transcript = removeLeadingOverlap(rawTranscript, recentContext)
                    var detected = asr.optString("source_language").trim().substringBefore("-").lowercase()
                    if (detected.isBlank()) detected = sourceLanguageProvider().substringBefore("-").lowercase()
                    if (transcript.isBlank()) {
                        // This window repeated only the previous dialogue; do not show it twice.
                        deliverInOrder(requestId, callback,
                            Result.success(AudioSubtitleResult("", "", detected)))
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
                        put("recent_context", JSONArray(recentContext))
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
        } catch (error: Exception) {
            deliverInOrder(requestId, callback, Result.failure(error))
        }
    }
}
