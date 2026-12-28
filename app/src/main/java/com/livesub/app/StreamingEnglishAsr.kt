package com.livesub.app

import android.content.Context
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

/** Incremental on-device English ASR. PCM is processed locally and never uploaded here. */
class StreamingEnglishAsr(context: Context) {
    data class Update(val text: String, val isFinal: Boolean)
    private val modelDir = File(context.filesDir, "models/livesub-streaming-en-int8")
    private var recognizer: OnlineRecognizer? = null
    private var stream: OnlineStream? = null

    fun prepare() {
        if (recognizer != null) return
        modelDir.mkdirs()
        val files = listOf(
            ModelFile("encoder.int8.onnx", "https://huggingface.co/akm9191/sherpa-onnx-streaming-zipformer-en-int8/resolve/main/encoder.int8.onnx", "563fde436d16cf7607cf408cd6b30909819d03162652ef389c2450ced3f45ac1"),
            ModelFile("decoder.int8.onnx", "https://huggingface.co/akm9191/sherpa-onnx-streaming-zipformer-en-int8/resolve/main/decoder.int8.onnx", "98da299f471e38bb4e1a8df579b8cc9122d6039576a77e357b3c60f17dd83b02"),
            ModelFile("joiner.int8.onnx", "https://huggingface.co/akm9191/sherpa-onnx-streaming-zipformer-en-int8/resolve/main/joiner.int8.onnx", "d944208d660d67c8d72cd2acaeac971fa5ceb8c80e76c1968148846fedd6e297"),
            ModelFile("tokens.txt", "https://huggingface.co/akm9191/sherpa-onnx-streaming-zipformer-en-int8/resolve/main/tokens.txt", "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb")
        )
        files.forEach { downloadAndVerify(it) }
        val model = OnlineTransducerModelConfig(
            encoder = File(modelDir, "encoder.int8.onnx").absolutePath,
            decoder = File(modelDir, "decoder.int8.onnx").absolutePath,
            joiner = File(modelDir, "joiner.int8.onnx").absolutePath
        )
        val modelConfig = OnlineModelConfig(
            transducer = model,
            tokens = File(modelDir, "tokens.txt").absolutePath,
            numThreads = 2,
            provider = "cpu",
            modelType = "zipformer"
        )
        recognizer = OnlineRecognizer(config = OnlineRecognizerConfig(modelConfig = modelConfig))
        stream = recognizer!!.createStream()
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
        activeStream.acceptWaveform(samples, 16000)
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

    private data class ModelFile(val name: String, val url: String, val sha256: String)
    private fun downloadAndVerify(file: ModelFile) {
        val destination = File(modelDir, file.name)
        if (destination.exists() && sha256(destination) == file.sha256) return
        val temp = File(modelDir, file.name + ".download")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(file.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "LiveSub-Android")
            }
            if (connection.responseCode !in 200..299) error("Model download failed (${connection.responseCode})")
            connection.inputStream.use { input -> FileOutputStream(temp).use { output -> input.copyTo(output) } }
            check(sha256(temp) == file.sha256) { "Model file verification failed: ${file.name}" }
            if (destination.exists()) destination.delete()
            check(temp.renameTo(destination)) { "Could not save model file: ${file.name}" }
        } finally {
            connection?.disconnect()
            if (temp.exists()) temp.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
}
