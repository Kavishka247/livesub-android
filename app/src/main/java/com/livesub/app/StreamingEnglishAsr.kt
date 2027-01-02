package com.livesub.app

import android.content.Context
import android.os.StatFs
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** On-device multilingual incremental playback ASR (Nemotron 3.5 INT8). */
class StreamingMultilingualAsr(context: Context, sourceLanguage: String) {
    data class Update(val text: String, val isFinal: Boolean)

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val MODEL_REPO =
            "https://huggingface.co/csukuangfj2/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11/resolve/main"

        private val supportedLanguages = setOf(
            "en", "es", "fr", "it", "pt", "nl", "de", "tr", "ru", "ar",
            "hi", "ja", "ko", "vi", "uk", "pl", "sv", "cs", "nb", "no", "da",
            "bg", "fi", "hr", "sk", "zh", "hu", "ro", "et"
        )

        fun supports(sourceLanguage: String): Boolean {
            val code = sourceLanguage.trim().substringBefore("-").lowercase()
            return code == "auto" || code in supportedLanguages
        }

        private fun modelLanguage(sourceLanguage: String): String {
            val code = sourceLanguage.trim().substringBefore("-").lowercase()
            return when (code) {
                "", "auto" -> "auto"
                "no" -> "nb"
                else -> code
            }
        }
    }

    private val modelDir = File(context.filesDir, "models/livesub-nemotron35-560ms-int8")
    private val language = modelLanguage(sourceLanguage)
    private var recognizer: OnlineRecognizer? = null
    private var stream: OnlineStream? = null

    fun prepare(onStatus: (String) -> Unit = {}, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        if (recognizer != null) return
        modelDir.mkdirs()
        val files = listOf(
            ModelFile("encoder.int8.onnx", "$MODEL_REPO/encoder.int8.onnx", 657601403L,
                "012e9321373af99021415e0b0eb3ec827b4be3153be6f30d9b448fe65e896e68"),
            ModelFile("decoder.int8.onnx", "$MODEL_REPO/decoder.int8.onnx", 14978075L,
                "19f9c98fc6d0a2c33a65a43b36fdb2e914c26c0aa9764be3aebc502a1e982fb0"),
            ModelFile("joiner.int8.onnx", "$MODEL_REPO/joiner.int8.onnx", 9504438L,
                "4101c7c679a0bc30483794b27a059e34e79232aa2068d78d51231a22c8b0d7ce"),
            ModelFile("tokens.txt", "$MODEL_REPO/tokens.txt", 131440L,
                "729cc103155bafa785f9cd45746cd41cabe97eab7182fc04d594129587958f8a")
        )
        val missingBytes = files.filterNot { isVerified(File(modelDir, it.name), it) }
            .sumOf { it.bytes }
        val available = StatFs(modelDir.absolutePath).availableBytes
        check(available >= missingBytes + 64L * 1024L * 1024L) {
            "Not enough free storage for multilingual ASR. About ${missingBytes / (1024 * 1024)} MB is required."
        }
        val totalBytes = files.sumOf { it.bytes }
        var completedBytes = files.filter { isVerified(File(modelDir, it.name), it) }.sumOf { it.bytes }
        onProgress(completedBytes, totalBytes)
        files.forEach { file ->
            if (!isVerified(File(modelDir, file.name), file)) {
                onStatus("Downloading multilingual speech model: ${file.name}…")
                downloadAndVerify(file) { fileDownloaded ->
                    onProgress((completedBytes + fileDownloaded).coerceAtMost(totalBytes), totalBytes)
                }
                completedBytes += file.bytes
                onProgress(completedBytes, totalBytes)
            }
        }

        onStatus("Loading multilingual streaming model…")
        val transducer = OnlineTransducerModelConfig(
            encoder = File(modelDir, "encoder.int8.onnx").absolutePath,
            decoder = File(modelDir, "decoder.int8.onnx").absolutePath,
            joiner = File(modelDir, "joiner.int8.onnx").absolutePath
        )
        val modelConfig = OnlineModelConfig(
            transducer = transducer,
            tokens = File(modelDir, "tokens.txt").absolutePath,
            numThreads = 2,
            provider = "cpu"
        )
        val config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 128),
            modelConfig = modelConfig,
            enableEndpoint = true,
            decodingMethod = "greedy_search"
        )
        recognizer = OnlineRecognizer(config = config)
        stream = recognizer!!.createStream().also {
            it.setOption("language", language)
        }
    }

    @Synchronized
    fun accept(pcm16: ByteArray, byteCount: Int, callback: (Update) -> Unit) {
        val activeRecognizer = recognizer ?: return
        val activeStream = stream ?: return
        val sampleCount = byteCount / 2
        if (sampleCount <= 0) return
        val samples = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val lo = pcm16[i * 2].toInt() and 0xff
            val hi = pcm16[i * 2 + 1].toInt()
            samples[i] = (((hi shl 8) or lo).toShort()).toInt() / 32768.0f
        }
        activeStream.acceptWaveform(samples, SAMPLE_RATE)
        while (activeRecognizer.isReady(activeStream)) activeRecognizer.decode(activeStream)
        val text = activeRecognizer.getResult(activeStream).text.trim()
        val final = activeRecognizer.isEndpoint(activeStream)
        if (text.isNotBlank()) callback(Update(text, final))
        if (final) activeRecognizer.reset(activeStream)
    }

    @Synchronized
    fun close() {
        try { stream?.release() } catch (_: Exception) {}
        stream = null
        try { recognizer?.release() } catch (_: Exception) {}
        recognizer = null
    }

    private data class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String)

    private fun isVerified(file: File, spec: ModelFile): Boolean =
        file.exists() && file.length() == spec.bytes && sha256(file) == spec.sha256

    private fun downloadAndVerify(file: ModelFile, onProgress: (Long) -> Unit) {
        val destination = File(modelDir, file.name)
        // Keep a verified-length partial file so an interrupted large model
        // download can resume instead of consuming the user's data again.
        val temp = File(modelDir, file.name + ".part")
        var connection: HttpURLConnection? = null
        try {
            var offset = temp.takeIf { it.exists() }?.length() ?: 0L
            if (offset > file.bytes) {
                temp.delete()
                offset = 0L
            }
            if (offset == file.bytes) {
                if (sha256(temp) == file.sha256) {
                    if (destination.exists()) destination.delete()
                    check(temp.renameTo(destination)) { "Could not save model file: ${file.name}" }
                    return
                }
                temp.delete()
                offset = 0L
            }

            connection = (URL(file.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 120000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LiveSub-Android")
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0L) setRequestProperty("Range", "bytes=${offset}-")
            }
            val status = connection.responseCode
            if (offset > 0L && status == HttpURLConnection.HTTP_OK) {
                // The server ignored Range; safely restart rather than append
                // a full response to the existing partial file.
                offset = 0L
            } else if (offset > 0L && status != HttpURLConnection.HTTP_PARTIAL) {
                error("Model resume failed ($status): ${file.name}")
            } else if (offset == 0L && status !in 200..299) {
                error("Model download failed ($status): ${file.name}")
            }

            val initialOffset = offset
            onProgress(offset)
            val expectedRemaining = file.bytes - offset
            val contentLength = connection.contentLengthLong
            if (contentLength > 0L && contentLength != expectedRemaining) {
                error("Unexpected model response size: ${file.name}")
            }
            connection.inputStream.use { input ->
                FileOutputStream(temp, offset > 0L).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var downloaded = initialOffset
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        onProgress(downloaded.coerceAtMost(file.bytes))
                    }
                    output.fd.sync()
                }
            }
            check(temp.length() == file.bytes) { "Incomplete model download: ${file.name}" }
            check(sha256(temp) == file.sha256) {
                temp.delete()
                "Model file verification failed: ${file.name}"
            }
            if (destination.exists()) destination.delete()
            check(temp.renameTo(destination)) { "Could not save model file: ${file.name}" }
        } finally {
            connection?.disconnect()
            // Intentionally retain .part on network interruption for resuming.
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }
}
