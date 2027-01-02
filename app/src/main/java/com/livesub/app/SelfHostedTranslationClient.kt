package com.livesub.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets

/** Optional client for a privately hosted LiveSub model endpoint. */
object SelfHostedTranslationClient {
    private data class TranslationJob(
        val endpoint: String,
        val apiKey: String,
        val text: String,
        val targetLanguage: String,
        val sourceLanguage: String,
        val recentContext: List<String>,
        val callback: (Result<String>) -> Unit
    )

    // Keep at most one request in flight and one newest pending hypothesis.
    // Streaming ASR emits revised partials; queuing every revision made the
    // overlay display "Translating with AI…" while obsolete requests piled up.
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
        synchronized(queueLock) {
            pendingJob = TranslationJob(
                endpoint, apiKey, text, targetLanguage, sourceLanguage,
                recentContext.takeLast(6), callback
            )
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
            require(uri.scheme == "https") {
                "Remote translation endpoints must use HTTPS"
            }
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
            connection = URL("$base/translate").openConnection() as HttpURLConnection
            synchronized(queueLock) { activeConnection = connection }
            connection.apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-API-Key", job.apiKey)
            }
            connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try {
                    JSONObject(response).optString("detail").take(160)
                } catch (_: Exception) { "" }
                error(if (status == 401) {
                    "AI server rejected the saved API key (HTTP 401). Check the key in LiveSub server settings."
                } else if (detail.isNotBlank()) {
                    "Translation server HTTP $status: $detail"
                } else {
                    "Translation server returned HTTP $status"
                })
            }
            val translated = JSONObject(response).optString("translated_text").trim()
            if (translated.isEmpty()) error("Translation server returned an empty result")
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
                    val detail = try {
                        JSONObject(response).optString("detail").take(180)
                    } catch (_: Exception) { "" }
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
