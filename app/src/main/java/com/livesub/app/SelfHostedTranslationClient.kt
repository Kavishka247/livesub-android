package com.livesub.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets

/** Client for the LiveSub translation endpoint, including incremental SSE output. */
object SelfHostedTranslationClient {
    private data class TranslationJob(
        val endpoint: String,
        val apiKey: String,
        val text: String,
        val targetLanguage: String,
        val sourceLanguage: String,
        val recentContext: List<String>,
        val streaming: Boolean,
        val onPartial: ((String) -> Unit)?,
        val callback: (Result<String>) -> Unit
    )

    // Streaming ASR revises the current phrase repeatedly. Keep only the
    // newest pending hypothesis so obsolete phrases cannot build a backlog.
    private val queueLock = Any()
    private var pendingJob: TranslationJob? = null
    private var workerRunning = false
    private var activeConnection: HttpURLConnection? = null

    fun translate(
        endpoint: String,
        apiKey: String,
        text: String,
        targetLanguage: String,
        sourceLanguage: String,
        recentContext: List<String>,
        callback: (Result<String>) -> Unit
    ) {
        enqueue(TranslationJob(endpoint, apiKey, text, targetLanguage, sourceLanguage,
            recentContext.takeLast(6), false, null, callback))
    }

    fun translateStreaming(
        endpoint: String,
        apiKey: String,
        text: String,
        targetLanguage: String,
        sourceLanguage: String,
        recentContext: List<String>,
        onPartial: (String) -> Unit,
        callback: (Result<String>) -> Unit
    ) {
        enqueue(TranslationJob(endpoint, apiKey, text, targetLanguage, sourceLanguage,
            recentContext.takeLast(6), true, onPartial, callback))
    }

    private fun enqueue(job: TranslationJob) {
        synchronized(queueLock) {
            pendingJob = job
            // Cancel the obsolete in-flight SSE response so the newest phrase
            // does not wait behind a translation for an older ASR hypothesis.
            activeConnection?.disconnect()
            if (!workerRunning) {
                workerRunning = true
                Thread({ drainLatestQueue() }, "LiveSubLatestTranslation").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }

    private fun drainLatestQueue() {
        while (true) {
            val job = synchronized(queueLock) {
                val next = pendingJob
                pendingJob = null
                if (next == null) workerRunning = false
                next
            } ?: return
            executeTranslation(job)
        }
    }

    private fun executeTranslation(job: TranslationJob) {
        var connection: HttpURLConnection? = null
        try {
            val base = job.endpoint.trim().trimEnd('/')
            val uri = URI(base)
            require(uri.scheme == "https") { "Remote translation endpoints must use HTTPS" }
            require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) {
                "Enter a valid server address without credentials or query parameters"
            }
            val body = JSONObject().apply {
                put("text", job.text)
                put("target_language", job.targetLanguage.substringBefore("-"))
                put("source_language", job.sourceLanguage.substringBefore("-"))
                put("recent_context", JSONArray(job.recentContext))
                put("glossary", JSONObject())
            }.toString()

            fun open(path: String): HttpURLConnection {
                val conn = URL("$base$path").openConnection() as HttpURLConnection
                synchronized(queueLock) { activeConnection = conn }
                conn.apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", if (path.endsWith("-stream")) "text/event-stream" else "application/json")
                    setRequestProperty("X-API-Key", job.apiKey)
                }
                conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                return conn
            }

            connection = open(if (job.streaming) "/translate-stream" else "/translate")
            var status = connection.responseCode
            // Older custom servers may only implement /translate. Preserve
            // compatibility by falling back to the normal JSON endpoint.
            if (job.streaming && status == HttpURLConnection.HTTP_NOT_FOUND) {
                connection.disconnect()
                connection = open("/translate")
                status = connection.responseCode
            }
            val responseStream = if (status in 200..299) connection.inputStream else connection.errorStream
            if (status !in 200..299) {
                val response = responseStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = try { JSONObject(response).optString("detail").take(160) }
                    catch (_: Exception) { "" }
                error(if (status == 401) {
                    "AI server rejected the saved API key (HTTP 401). Check the key in LiveSub server settings."
                } else if (detail.isNotBlank()) {
                    "Translation server HTTP $status: $detail"
                } else {
                    "Translation server returned HTTP $status"
                })
            }

            val contentType = connection.contentType.orEmpty()
            val translated = if (job.streaming && contentType.contains("text/event-stream", ignoreCase = true)) {
                readEventStream(responseStream ?: error("Translation stream was empty"), job.onPartial)
            } else {
                val response = responseStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                JSONObject(response).optString("translated_text").trim()
            }
            if (translated.isBlank()) error("Translation server returned an empty result")
            job.callback(Result.success(translated))
        } catch (error: Exception) {
            job.callback(Result.failure(error))
        } finally {
            synchronized(queueLock) {
                if (activeConnection === connection) activeConnection = null
            }
            connection?.disconnect()
        }
    }

    private fun readEventStream(stream: java.io.InputStream, onPartial: ((String) -> Unit)?): String {
        val fullText = StringBuilder()
        BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val json = try { JSONObject(data) } catch (_: Exception) { continue }
                val choices = json.optJSONArray("choices")
                val delta = choices?.optJSONObject(0)?.optJSONObject("delta")
                val piece = delta?.optString("content").orEmpty()
                    .ifBlank { json.optString("response") }
                if (piece.isNotEmpty()) {
                    fullText.append(piece)
                    onPartial?.invoke(fullText.toString().trim())
                }
            }
        }
        return fullText.toString().trim()
    }

    fun checkHealth(endpoint: String, apiKey: String, callback: (Result<String>) -> Unit) {
        Thread({
            var connection: HttpURLConnection? = null
            try {
                val base = endpoint.trim().trimEnd('/')
                val uri = URI(base)
                require(uri.scheme == "https") { "Remote translation endpoints must use HTTPS" }
                require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) {
                    "Enter a valid server address without credentials or query parameters"
                }
                connection = URL("$base/health").openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "GET"
                    connectTimeout = 3500
                    readTimeout = 5000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("X-API-Key", apiKey)
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status !in 200..299) {
                    val detail = try { JSONObject(response).optString("detail").take(180) }
                        catch (_: Exception) { "" }
                    if (status == 401) {
                        error("HTTP 401: The API key saved in LiveSub does not match the server's LIVESUB_API_KEY secret. Check that both values are identical.")
                    }
                    error(if (detail.isNotBlank()) "AI server HTTP $status: $detail" else "AI server returned HTTP $status")
                }
                val json = JSONObject(response)
                if (!json.optBoolean("ready", false)) error("AI server is reachable, but AI provider configuration is missing")
                if (!json.optBoolean("client_key_valid", false)) {
                    error("The LiveSub API key saved on this phone does not match the server's LIVESUB_API_KEY.")
                }
                callback(Result.success("LiveSub server and app API key are connected. A live audio request is still required to verify Whisper and translation inference."))
            } catch (error: Exception) {
                callback(Result.failure(error))
            } finally {
                connection?.disconnect()
            }
        }, "LiveSubHealthCheck").apply { isDaemon = true }.start()
    }
}
