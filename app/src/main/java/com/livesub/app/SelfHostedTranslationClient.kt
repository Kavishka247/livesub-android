package com.livesub.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Optional client for a privately hosted LiveSub model endpoint. */
object SelfHostedTranslationClient {
    // Speech recognizers can emit many partial/final cues. Keep one request running
    // and only one waiting; dropping an obsolete queued cue is safer than building
    // an unbounded backlog that makes subtitles appear tens of seconds late.
    private val requests = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1),
        { task -> Thread(task, "LiveSubPrivateTranslation").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    )

    fun translate(
        endpoint: String,
        apiKey: String,
        text: String,
        targetLanguage: String,
        sourceLanguage: String,
        recentContext: List<String>,
        callback: (Result<String>) -> Unit
    ) {
        requests.execute {
            var connection: HttpURLConnection? = null
            try {
                val base = endpoint.trim().trimEnd('/')
                require(apiKey.isNotBlank()) { "Enter the private server API key" }
                val uri = URI(base)
                require(uri.scheme == "https") {
                    "Remote translation endpoints must use HTTPS"
                }
                require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) {
                    "Enter a valid server address without credentials or query parameters"
                }
                val body = JSONObject().apply {
                    put("text", text)
                    put("target_language", targetLanguage.substringBefore("-"))
                    put("source_language", sourceLanguage.substringBefore("-"))
                    put("recent_context", JSONArray(recentContext.takeLast(6)))
                    put("glossary", JSONObject())
                }.toString()
                connection = URL("$base/translate").openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "POST"
                    connectTimeout = 3500
                    readTimeout = 12000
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
                    val detail = try {
                        JSONObject(response).optString("detail").take(160)
                    } catch (_: Exception) { "" }
                    error(if (detail.isNotBlank()) "Translation server: $detail" else "Translation server returned HTTP $status")
                }
                val translated = JSONObject(response).optString("translated_text").trim()
                if (translated.isEmpty()) error("Translation server returned an empty result")
                callback(Result.success(translated))
            } catch (error: Exception) {
                callback(Result.failure(error))
            } finally {
                connection?.disconnect()
            }
        }
    }

    fun checkHealth(endpoint: String, apiKey: String, callback: (Result<String>) -> Unit) {
        Thread({
            var connection: HttpURLConnection? = null
            try {
                val base = endpoint.trim().trimEnd('/')
                require(apiKey.isNotBlank()) { "Enter the private server API key" }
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
                if (!json.optBoolean("ready", false)) error("AI server is reachable, but its translation model is not ready")
                callback(Result.success("AI server connected. Translation model reports ready."))
            } catch (error: Exception) {
                callback(Result.failure(error))
            } finally {
                connection?.disconnect()
            }
        }, "LiveSubHealthCheck").apply { isDaemon = true }.start()
    }
}
