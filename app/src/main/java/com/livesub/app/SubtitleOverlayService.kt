package com.livesub.app

import android.app.*
import android.app.Activity
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject
import java.lang.reflect.Proxy

class SubtitleOverlayService : Service() {
    companion object {
        const val ACTION_START = "com.livesub.START"
        const val ACTION_START_PLAYBACK = "com.livesub.START_PLAYBACK"
        const val EXTRA_SOURCE = "source_locale"
        const val EXTRA_TARGET = "target_locale"
        const val EXTRA_PROJECTION_RESULT = "projection_result"
        const val EXTRA_PROJECTION_DATA = "projection_data"
        const val EXTRA_ALLOW_ONLINE_TRANSLATION = "allow_online_translation"
        private const val CHANNEL = "livesub_live"
        private const val NOTIFICATION_ID = 41
        private const val SAMPLE_RATE = 16000
    }

    private var manager: WindowManager? = null
    private var subtitle: TextView? = null
    private var recognizer: SpeechRecognizer? = null
    private var translator: Translator? = null
    private var languageIdentifier: LanguageIdentifier? = null
    private var translatorLanguagePair: String? = null
    @Volatile private var translationRequestId = 0L
    private var sourceLocale = "auto"
    private var targetLocale = "si-LK"
    private var allowOnlineTranslation = false
    private var lastPhrase = ""
    private var active = false

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    @Volatile private var playbackCaptureActive = false
    private var playbackRecord: AudioRecord? = null
    private var playbackMicRecord: AudioRecord? = null
    private var playbackThread: Thread? = null
    private var playbackReadPipe: ParcelFileDescriptor? = null
    private var playbackOutput: OutputStream? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        if (android.provider.Settings.canDrawOverlays(this)) showOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_START -> {
                promoteToForeground(false)
                sourceLocale = intent.getStringExtra(EXTRA_SOURCE) ?: "auto"
                targetLocale = intent.getStringExtra(EXTRA_TARGET) ?: "si-LK"
                allowOnlineTranslation = intent.getBooleanExtra(EXTRA_ALLOW_ONLINE_TRANSLATION, false)
                lastPhrase = ""
                stopPlaybackCapture()
                beginRecognition()
            }
            ACTION_START_PLAYBACK -> {
                promoteToForeground(true)
                sourceLocale = intent.getStringExtra(EXTRA_SOURCE) ?: "en-US"
                targetLocale = intent.getStringExtra(EXTRA_TARGET) ?: "si-LK"
                allowOnlineTranslation = intent.getBooleanExtra(EXTRA_ALLOW_ONLINE_TRANSLATION, false)
                lastPhrase = ""
                beginPlaybackCapture(intent)
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(playback: Boolean) {
        if (Build.VERSION.SDK_INT >= 29) {
            val type = if (playback)
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIFICATION_ID, notification(), type)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "LiveSub subtitles", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val stop = PendingIntent.getService(this, 0,
            Intent(this, SubtitleOverlayService::class.java).setAction("STOP"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("LiveSub is running")
            .setContentText("Live subtitles are active. Tap Stop to finish.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true).build()
    }

    private fun showOverlay() {
        if (subtitle != null) return
        manager = getSystemService(WINDOW_SERVICE) as WindowManager
        subtitle = TextView(this).apply {
            text = "LiveSub — waiting for speech…"
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(0xE6101827.toInt())
            setPadding(22, 16, 22, 16)
            gravity = Gravity.CENTER
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 16
            y = (resources.displayMetrics.heightPixels * 0.70f).toInt()
        }
        subtitle?.maxWidth = (resources.displayMetrics.widthPixels - 32).coerceAtLeast(200)
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        subtitle?.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val maxX = (resources.displayMetrics.widthPixels - view.width).coerceAtLeast(0)
                    val maxY = (resources.displayMetrics.heightPixels - view.height).coerceAtLeast(0)
                    params.x = (startX + event.rawX - downRawX).toInt().coerceIn(0, maxX)
                    params.y = (startY + event.rawY - downRawY).toInt().coerceIn(0, maxY)
                    try { manager?.updateViewLayout(view, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        try { manager?.addView(subtitle, params) } catch (_: Exception) {}
    }

    private fun showText(value: String) { subtitle?.post { subtitle?.text = value } }

    private fun beginRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showText("Speech recognition is not available on this device.")
            return
        }
        recognizer?.destroy()
        active = true
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
            // Use a proxy so newer Android speech services can deliver optional
            // language-detection callbacks without breaking older API versions.
            val listener = Proxy.newProxyInstance(
                RecognitionListener::class.java.classLoader,
                arrayOf(RecognitionListener::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "onReadyForSpeech" -> showText("Listening through microphone…")
                    "onResults", "onPartialResults", "onSegmentResults" -> {
                        handle(args?.firstOrNull() as? Bundle)
                        if (method.name == "onResults") restart(sr)
                    }
                    "onLanguageDetection" -> updateDetectedLanguage(args?.firstOrNull() as? Bundle)
                    "onError" -> {
                        showText("Listening… speech service is reconnecting.")
                        restart(sr)
                    }
                }
                null
            } as RecognitionListener
            sr.setRecognitionListener(listener)
            sr.startListening(recognitionIntent())
        }
    }

    private fun recognitionIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        if (Build.VERSION.SDK_INT >= 34) {
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
        }
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    private fun restart(sr: SpeechRecognizer) {
        if (!active) return
        subtitle?.postDelayed({ if (active && recognizer === sr) try { sr.startListening(recognitionIntent()) } catch (_: Exception) {} }, 450)
    }

    @Suppress("DEPRECATION")
    private fun beginPlaybackCapture(startIntent: Intent) {
        if (Build.VERSION.SDK_INT < 33) {
            showText("Internal audio recognition requires Android 13 or newer.")
            stopSelf()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showText("No compatible speech recognition service is installed.")
            stopSelf()
            return
        }

        val resultCode = startIntent.getIntExtra(EXTRA_PROJECTION_RESULT, Activity.RESULT_CANCELED)
        val consentData = if (Build.VERSION.SDK_INT >= 33)
            startIntent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        else
            startIntent.getParcelableExtra(EXTRA_PROJECTION_DATA) as? Intent
        if (resultCode != Activity.RESULT_OK || consentData == null) {
            showText("Screen/audio capture permission was not received.")
            stopSelf()
            return
        }

        try {
            active = false
            recognizer?.cancel()
            recognizer?.destroy()
            recognizer = null

            val projectionManager = getSystemService(MediaProjectionManager::class.java)
            val projection = projectionManager.getMediaProjection(resultCode, consentData)
            mediaProjection = projection
            projectionCallback = object : MediaProjection.Callback() {
                override fun onStop() {
                    stopPlaybackCapture(stopProjection = false)
                    showText("Android stopped audio capture.")
                    stopSelf()
                }
            }
            projection.registerCallback(projectionCallback!!, Handler(Looper.getMainLooper()))

            val captureConfig = android.media.AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) throw IllegalStateException("AudioRecord format is not supported")

            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuffer * 2, SAMPLE_RATE))
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                throw IllegalStateException("Could not initialize Android playback capture")
            }

            val pipe = ParcelFileDescriptor.createPipe()
            playbackReadPipe = pipe[0]
            playbackOutput = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            playbackRecord = record

            // Also open the phone microphone so the stream can contain both sources.
            // If simultaneous microphone recording is unavailable, keep playback capture running.
            val micRecord = try {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(minBuffer * 2, SAMPLE_RATE))
                    .build()
                    .also { mic ->
                        if (mic.state != AudioRecord.STATE_INITIALIZED) {
                            mic.release()
                            throw IllegalStateException("Microphone recorder is unavailable")
                        }
                        mic.startRecording()
                        if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                            mic.release()
                            throw IllegalStateException("Microphone recorder did not start")
                        }
                    }
            } catch (_: Exception) {
                null
            }
            playbackMicRecord = micRecord

            val sr = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = sr
            val playbackListener = Proxy.newProxyInstance(
                RecognitionListener::class.java.classLoader,
                arrayOf(RecognitionListener::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "onReadyForSpeech" -> showText("Capturing video-app audio…")
                    "onSegmentResults", "onResults", "onPartialResults" ->
                        handle(args?.firstOrNull() as? Bundle)
                    "onLanguageDetection" -> updateDetectedLanguage(args?.firstOrNull() as? Bundle)
                    "onError" -> {
                        showText("This phone's speech service may not support live audio input. Try microphone mode.")
                        stopPlaybackCapture()
                        stopSelf()
                    }
                }
                null
            } as RecognitionListener
            sr.setRecognitionListener(playbackListener)

            val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                if (Build.VERSION.SDK_INT >= 34) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                }
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, playbackReadPipe)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
            sr.startListening(speechIntent)

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING)
                throw IllegalStateException("Android did not start playback audio capture")
            playbackCaptureActive = true
            playbackThread = Thread({
                val playbackBuffer = ByteArray(2048)
                val micBuffer = ByteArray(2048)
                val mixedBuffer = ByteArray(2048)
                try {
                    while (playbackCaptureActive) {
                        val playbackCount = record.read(
                            playbackBuffer, 0, playbackBuffer.size, AudioRecord.READ_NON_BLOCKING
                        )
                        val micCount = micRecord?.read(
                            micBuffer, 0, micBuffer.size, AudioRecord.READ_NON_BLOCKING
                        ) ?: 0

                        when {
                            playbackCount > 0 && micCount > 0 -> {
                                // Keep every sample when the two independent AudioRecord
                                // streams return different byte counts. The previous mixer
                                // wrote only min(playbackCount, micCount), silently dropping
                                // the remainder of the longer read.
                                val count = maxOf(playbackCount, micCount) and -2
                                var index = 0
                                while (index < count) {
                                    val hasPlayback = index + 1 < playbackCount
                                    val hasMic = index + 1 < micCount
                                    val playbackSample = if (hasPlayback)
                                        ((playbackBuffer[index + 1].toInt() shl 8) or
                                            (playbackBuffer[index].toInt() and 0xff)).toShort().toInt()
                                    else 0
                                    val micSample = if (hasMic)
                                        ((micBuffer[index + 1].toInt() shl 8) or
                                            (micBuffer[index].toInt() and 0xff)).toShort().toInt()
                                    else 0
                                    val mixed = when {
                                        hasPlayback && hasMic -> (playbackSample + micSample) / 2
                                        hasPlayback -> playbackSample
                                        hasMic -> micSample
                                        else -> 0
                                    }.coerceIn(-32768, 32767)
                                    mixedBuffer[index] = mixed.toByte()
                                    mixedBuffer[index + 1] = (mixed shr 8).toByte()
                                    index += 2
                                }
                                playbackOutput?.write(mixedBuffer, 0, count)
                            }
                            playbackCount > 0 -> playbackOutput?.write(playbackBuffer, 0, playbackCount and -2)
                            micCount > 0 -> playbackOutput?.write(micBuffer, 0, micCount and -2)
                            playbackCount < 0 -> throw IllegalStateException("Playback audio read failed: $playbackCount")
                            micCount < 0 -> showText("Microphone input stopped; continuing with video audio.")
                            else -> Thread.sleep(5)
                        }
                    }
                } catch (_: Exception) {
                    if (playbackCaptureActive) showText("Audio stream stopped. Check microphone and source-app capture permissions.")
                } finally {
                    try { playbackOutput?.close() } catch (_: Exception) {}
                    playbackOutput = null
                    try { record.stop() } catch (_: Exception) {}
                    try { record.release() } catch (_: Exception) {}
                    if (playbackRecord === record) playbackRecord = null
                    try { micRecord?.stop() } catch (_: Exception) {}
                    try { micRecord?.release() } catch (_: Exception) {}
                    if (playbackMicRecord === micRecord) playbackMicRecord = null
                }
            }, "LiveSubMixedAudio").apply { start() }
            showText(if (micRecord != null)
                "Capturing eligible video audio + microphone…"
            else
                "Capturing eligible video audio. Microphone unavailable on this device.")
        } catch (e: Exception) {
            showText("Could not start internal audio: ${e.message ?: "unsupported device"}")
            stopPlaybackCapture()
            stopSelf()
        }
    }

    private fun stopPlaybackCapture(stopProjection: Boolean = true) {
        playbackCaptureActive = false
        try { playbackRecord?.stop() } catch (_: Exception) {}
        try { playbackMicRecord?.stop() } catch (_: Exception) {}
        try { playbackOutput?.close() } catch (_: Exception) {}
        playbackOutput = null
        try { playbackMicRecord?.release() } catch (_: Exception) {}
        playbackMicRecord = null
        try { playbackReadPipe?.close() } catch (_: Exception) {}
        playbackReadPipe = null
        val projection = mediaProjection
        val callback = projectionCallback
        if (projection != null && callback != null) {
            try { projection.unregisterCallback(callback) } catch (_: Exception) {}
        }
        projectionCallback = null
        mediaProjection = null
        if (stopProjection) try { projection?.stop() } catch (_: Exception) {}
    }

    private fun updateDetectedLanguage(bundle: Bundle?) {
        val detected = bundle?.getString(SpeechRecognizer.DETECTED_LANGUAGE)
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != "und" && it != "auto" }
        if (detected != null) sourceLocale = detected
    }

    private fun handle(bundle: Bundle?) {
        val phrase = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
        if (phrase.isNullOrBlank() || phrase == lastPhrase) return
        lastPhrase = phrase
        updateDetectedLanguage(bundle)
        val fromTag = sourceLocale.takeIf { it.isNotBlank() && it != "auto" }
        if (fromTag == null) {
            identifyLanguageFromText(phrase)
            return
        }
        translateRecognizedPhrase(phrase, fromTag)
    }

    // Fallback: identify the language from recognized words on-device.
    // This does not depend on the speech provider's optional language-detection callback.
    private fun identifyLanguageFromText(phrase: String) {
        showText("Identifying spoken language…")
        val requestId = ++translationRequestId
        try {
            if (languageIdentifier == null) languageIdentifier = LanguageIdentification.getClient()
            languageIdentifier?.identifyLanguage(phrase)
                ?.addOnSuccessListener { languageCode ->
                    if (requestId != translationRequestId) return@addOnSuccessListener
                    if (languageCode.isNullOrBlank() || languageCode == "und") {
                        showText("Could not identify this sentence. Speak a little more clearly or try a longer sentence.")
                    } else {
                        sourceLocale = languageCode
                        translateRecognizedPhrase(phrase, languageCode)
                    }
                }
                ?.addOnFailureListener {
                    if (requestId == translationRequestId)
                        showText("On-device language identification failed. Please try again.")
                }
        } catch (_: Exception) {
            if (requestId == translationRequestId)
                showText("Language identification is unavailable. Please try again.")
        }
    }

    private fun translateRecognizedPhrase(phrase: String, sourceTag: String) {
        val from = TranslateLanguage.fromLanguageTag(sourceTag.substringBefore("-"))
        val to = TranslateLanguage.fromLanguageTag(targetLocale.substringBefore("-"))
        if (from == null || to == null) {
            if (allowOnlineTranslation) translateOnline(phrase, sourceTag, targetLocale, ++translationRequestId)
            else showText("This language needs online translation. Enable it in the app to continue.")
            return
        }
        if (from == to) { showText(phrase); return }
        val requestId = ++translationRequestId
        showText("Translating…")
        try {
            val pair = "${sourceTag.substringBefore("-")}->${targetLocale.substringBefore("-")}"
            if (translator == null || translatorLanguagePair != pair) {
                translator?.close()
                translator = Translation.getClient(
                    TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build()
                )
                translatorLanguagePair = pair
            }
            val activeTranslator = translator ?: run {
                showText("Translation is unavailable.")
                return
            }
            activeTranslator.downloadModelIfNeeded().addOnSuccessListener {
                if (requestId != translationRequestId) return@addOnSuccessListener
                activeTranslator.translate(phrase).addOnSuccessListener { result ->
                    if (requestId == translationRequestId) showText(result)
                }.addOnFailureListener {
                    if (requestId == translationRequestId) {
                        if (allowOnlineTranslation) translateOnline(phrase, sourceTag, targetLocale, requestId)
                        else showText("Local translation failed. Online translation is not enabled.")
                    }
                }
            }.addOnFailureListener {
                if (requestId == translationRequestId) {
                    if (allowOnlineTranslation) translateOnline(phrase, sourceTag, targetLocale, requestId)
                    else showText("Could not download the translation model.")
                }
            }
        } catch (_: Exception) {
            if (requestId == translationRequestId) showText("Translation is unavailable.")
        }
    }

    private fun translateOnline(phrase: String, sourceTag: String, targetTag: String, requestId: Long) {
        val source = sourceTag.substringBefore("-").lowercase()
        val target = targetTag.substringBefore("-").lowercase()
        if (phrase.toByteArray(Charsets.UTF_8).size > 480) {
            showText("Sentence is too long for the free online translation service.")
            return
        }
        showText("Translating online…")
        Thread({
            var connection: HttpURLConnection? = null
            try {
                val q = URLEncoder.encode(phrase, "UTF-8")
                val pair = URLEncoder.encode("$source|$target", "UTF-8")
                connection = (URL("https://api.mymemory.translated.net/get?q=$q&langpair=$pair").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 10000
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val translated = json.optJSONObject("responseData")?.optString("translatedText").orEmpty()
                val statusCode = json.optInt("responseStatus", 0)
                if (statusCode == 200 && translated.isNotBlank()) {
                    showTextIfCurrent(requestId, translated)
                } else {
                    showTextIfCurrent(requestId, "Online translation unavailable or daily free limit reached.")
                }
            } catch (_: Exception) {
                showTextIfCurrent(requestId, "Online translation connection failed. Check internet access.")
            } finally {
                connection?.disconnect()
            }
        }, "LiveSubOnlineTranslate").start()
    }

    private fun showTextIfCurrent(requestId: Long, value: String) {
        if (requestId == translationRequestId) showText(value)
    }

    override fun onDestroy() {
        active = false
        stopPlaybackCapture()
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        translationRequestId++
        translator?.close()
        translator = null
        languageIdentifier?.close()
        languageIdentifier = null
        translatorLanguagePair = null
        subtitle?.let { try { manager?.removeView(it) } catch (_: Exception) {} }
        subtitle = null
        manager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
