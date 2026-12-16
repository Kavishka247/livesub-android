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

/** Sends short 16 kHz mono PCM chunks to Vercel for direct translated subtitle generation. */
object AudioChunkTranslationClient {
    private data class Completion(
        val callback: (Result<String>) -> Unit,
        val result: Result<String>
    )

    private val sequenceLock = Any()
    private var submittedSequence = 0L
    private var nextDeliverySequence = 0L
    private val completed = TreeMap<Long, Completion>()

    private fun deliverInOrder(
        sequence: Long,
        callback: (Result<String>) -> Unit,
        result: Result<String>
    ) {
        val ready = ArrayList<Completion>()
        synchronized(sequenceLock) {
            completed[sequence] = Completion(callback, result)
            while (true) {
                val item = completed.remove(nextDeliverySequence) ?: break
                ready.add(item)
                nextDeliverySequence++
            }
        }
        ready.forEach { it.callback(it.result) }
    }

    // Two requests overlap to keep up with speech. The FIFO queue never discards
    // captured dialogue when Gemini is temporarily slower than playback.
    // Results are released in original audio order by deliverInOrder().
    private val requests = ThreadPoolExecutor(
        2, 2, 0L, TimeUnit.MILLISECONDS,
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
        val sequence = synchronized(sequenceLock) { submittedSequence++ }
        requests.execute {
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
                        put("target_language", targetLanguage.substringBefore("-"))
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
                    val recognized = JSONObject(response).optString("translated_text").trim()
                    deliverInOrder(sequence, callback, Result.success(recognized))
                } catch (error: Exception) {
                    deliverInOrder(sequence, callback, Result.failure(error))
                } finally {
                    connection?.disconnect()
                }
        }
    }
}
