package com.livesub.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/** Optional client for a privately hosted LiveSub model endpoint. */
object SelfHostedTranslationClient {
    fun translate(
        endpoint: String,
        text: String,
        targetLanguage: String,
        sourceLanguage: String,
        recentContext: List<String>,
        callback: (Result<String>) -> Unit
    ) {
        Thread({
            var connection: HttpURLConnection? = null
            try {
                val base = endpoint.trim().trimEnd('/')
                val localLoopback = base.startsWith("http://127.0.0.1:") || base.startsWith("http://localhost:")
                require(base.startsWith("https://") || localLoopback) { "Remote translation endpoints must use HTTPS" }
                val body = JSONObject().apply {
                    put("text", text)
                    put("target_language", targetLanguage.substringBefore("-"))
                    put("source_language", sourceLanguage.substringBefore("-"))
                    put("recent_context", JSONArray(recentContext))
                    put("glossary", JSONObject())
                }.toString()
                connection = (URL("$base/translate").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 3500
                    readTimeout = 12000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status !in 200..299) error("Translation server returned HTTP $status")
                val translated = JSONObject(response).optString("translated_text").trim()
                if (translated.isEmpty()) error("Translation server returned an empty result")
                callback(Result.success(translated))
            } catch (error: Exception) {
                callback(Result.failure(error))
            } finally {
                connection?.disconnect()
            }
        }, "LiveSubPrivateTranslation").start()
    }
}
