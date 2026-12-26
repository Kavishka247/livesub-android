package com.livesub.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Isolated on-device Whisper.cpp ASR prototype.
 *
 * This class only transcribes PCM16 mono audio at 16 kHz. It does not translate.
 * The model is downloaded once to app-private storage when the user explicitly
 * starts the download. The tiny multilingual model is a proof-of-concept choice,
 * not a film-quality recommendation.
 */
class OnDeviceWhisperTranscriber(private val context: Context) {
    companion object {
        private const val MODEL_NAME = "ggml-tiny.bin"
        private const val MODEL_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin"

        init {
            System.loadLibrary("livesub_whisper")
        }
    }

    data class Transcript(val text: String, val language: String)

    private val modelFile = File(context.filesDir, MODEL_NAME)

    fun isModelReady(): Boolean = modelFile.isFile && modelFile.length() > 1_000_000L

    fun downloadModel(onProgress: (Int) -> Unit, onComplete: (Result<File>) -> Unit) {
        Thread({
            var connection: HttpURLConnection? = null
            val temporary = File(context.filesDir, "$MODEL_NAME.part")
            try {
                connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 60000
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                }
                val status = connection.responseCode
                check(status in 200..299) { "Model download failed: HTTP $status" }
                val total = connection.contentLengthLong
                connection.inputStream.use { input ->
                    FileOutputStream(temporary).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var received = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            received += count
                            if (total > 0) onProgress(((received * 100) / total).toInt().coerceIn(0, 100))
                        }
                        output.fd.sync()
                    }
                }
                check(temporary.length() > 1_000_000L) { "Downloaded model file is incomplete." }
                if (modelFile.exists()) modelFile.delete()
                check(temporary.renameTo(modelFile)) { "Could not save the model file." }
                onComplete(Result.success(modelFile))
            } catch (error: Exception) {
                temporary.delete()
                onComplete(Result.failure(error))
            } finally {
                connection?.disconnect()
            }
        }, "LiveSubWhisperModelDownload").apply { isDaemon = true; start() }
    }

    fun transcribe(pcm16Mono16k: ShortArray, sourceLanguage: String = "auto"): Result<Transcript> =
        runCatching {
            check(isModelReady()) { "Download the offline speech model first." }
            require(pcm16Mono16k.size >= 8000) { "Audio must contain at least 0.5 seconds." }
            val result = JSONObject(
                nativeTranscribe(modelFile.absolutePath, pcm16Mono16k, sourceLanguage)
            )
            check(result.optBoolean("ok")) {
                result.optString("error", "Offline transcription failed.")
            }
            Transcript(
                text = result.optString("text").trim(),
                language = result.optString("language", "und")
            )
        }

    fun release() = nativeRelease()

    private external fun nativeTranscribe(
        modelPath: String,
        pcm16: ShortArray,
        requestedLanguage: String
    ): String

    private external fun nativeRelease()
}
