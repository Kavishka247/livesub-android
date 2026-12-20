package com.livesub.app

import android.app.*
import android.app.Activity
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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

// Live capture pipeline: partial speech updates are debounced before translation.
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
    private var autoDetectSource = true
    @Volatile private var speechLanguageDetected = false
    private val contextMemory = SubtitleContextMemory()
    private var lastPhrase = ""
    private val mainHandler = Handler(Looper.getMainLooper())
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
                autoDetectSource = sourceLocale == "auto"
                speechLanguageDetected = false
                contextMemory.clear()
                targetLocale = intent.getStringExtra(EXTRA_TARGET) ?: "si-LK"
                allowOnlineTranslation = intent.getBooleanExtra(EXTRA_ALLOW_ONLINE_TRANSLATION, false)
                lastPhrase = ""
                stopPlaybackCapture()
                beginRecognition()
            }
            ACTION_START_PLAYBACK -> {
                promoteToForeground(true)
                sourceLocale = intent.getStringExtra(EXTRA_SOURCE) ?: "auto"
                autoDetectSource = sourceLocale == "auto"
                speechLanguageDetected = false
                contextMemory.clear()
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
            textSize = 19f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xE6000000.toInt())
                cornerRadius = 14f
                setStroke(1, 0x33FFFFFF)
            }
            setPadding(20, 14, 20, 14)
            gravity = Gravity.CENTER
            setLineSpacing(3f, 1.0f)
            setShadowLayer(2f, 0f, 1f, Color.BLACK)
            includeFontPadding = false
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

    private fun showText(value: String) { subtitle?.post { subtitle?.text = SubtitleContextMemory.formatForOverlay(value) } }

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
                    "onPartialResults" -> handle(args?.firstOrNull() as? Bundle, false)
                    "onResults", "onSegmentResults" -> {
                        handle(args?.firstOrNull() as? Bundle, true)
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
        subtitle?.postDelayed({ if (active && recognizer === sr) try { sr.startListening(recognitionIntent()) } catch (_: Exception) {} }, 180)
    }

    @Suppress("DEPRECATION")
    private fun beginPlaybackCapture(startIntent: Intent) {
        if (Build.VERSION.SDK_INT < 33) {
            showText("Internal audio capture requires Android 13 or newer.")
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
            playbackRecord = record
            playbackMicRecord = null

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING)
                throw IllegalStateException("Android did not start playback audio capture")
            playbackCaptureActive = true
            val preferences = getSharedPreferences("livesub_settings", MODE_PRIVATE)
            val endpoint = preferences.getString("translation_endpoint", "").orEmpty().trim().let { saved -> if (saved.isBlank() || saved.contains("livesub-translation.vercel.app") || saved.contains("livesub-translation.kavishkaakalanka274.workers.dev")) BuildConfig.LIVESUB_API_URL else saved }
            val apiKey = preferences.getString("translation_api_key", "").orEmpty()
            if (endpoint.isBlank() || apiKey.isBlank())
                throw IllegalStateException("Connect the LiveSub server and save its API key first.")

            playbackThread = Thread({
                val readBuffer = ByteArray(4096)
                // Three-second windows with a half-second overlap reduce first-cue delay while preserving words
                // that cross a chunk boundary. The backend uses recent subtitle context
                // to avoid repeating dialogue already displayed from the overlap.
                val chunkSize = SAMPLE_RATE * 2 * 3
                val overlapBytes = SAMPLE_RATE // 0.5 seconds of 16-bit mono PCM
                val chunk = ByteArray(chunkSize)
                var filled = 0
                try {
                    while (playbackCaptureActive) {
                        val count = record.read(readBuffer, 0, readBuffer.size, AudioRecord.READ_BLOCKING)
                        if (count > 0) {
                            val usable = count and -2
                            var offset = 0
                            while (offset < usable) {
                                val copy = minOf(chunkSize - filled, usable - offset)
                                System.arraycopy(readBuffer, offset, chunk, filled, copy)
                                filled += copy
                                offset += copy
                                if (filled == chunkSize) {
                                    val audioChunk = chunk.copyOf()
                                    // Do not discard quiet dialogue: send every captured chunk.
                                    // The server returns an empty subtitle for genuine silence.
                                    AudioChunkTranslationClient.translateAudio(
                                        endpoint, apiKey, audioChunk, targetLocale,
                                        { contextMemory.recentDialoguePairs() }
                                    ) { result ->
                                        result.onSuccess { subtitleResult ->
                                            val translated = subtitleResult.translatedText
                                            if (translated.isNotBlank()) {
                                                val sourceText = subtitleResult.transcript.ifBlank { translated }
                                                contextMemory.remember(sourceText, translated)
                                                mainHandler.post {
                                                    showText(SubtitleContextMemory.formatForOverlay(translated))
                                                }
                                            }
                                        }.onFailure { error ->
                                            mainHandler.post {
                                                showText("LiveSub audio translation: ${error.message ?: "request failed"}")
                                            }
                                        }
                                    }
                                    System.arraycopy(
                                        chunk, chunkSize - overlapBytes, chunk, 0, overlapBytes
                                    )
                                    filled = overlapBytes
                                }
                            }
                        } else if (count < 0) {
                            throw IllegalStateException("Playback audio read failed: $count")
                        }
                    }
                } catch (e: Exception) {
                    if (playbackCaptureActive)
                        mainHandler.post { showText("Audio stream stopped: ${e.message ?: "capture error"}") }
                } finally {
                    playbackCaptureActive = false
                    try { record.stop() } catch (_: Exception) {}
                    try { record.release() } catch (_: Exception) {}
                    if (playbackRecord === record) playbackRecord = null
                }
            }, "LiveSubWhisperAudioCapture").apply { isDaemon = true; start() }
            showText("LiveSub AI is listening to video audio…")
        } catch (e: Exception) {
            showText("Could not start internal audio: ${e.message ?: "unsupported device"}")
            stopPlaybackCapture()
            stopSelf()
        }
    }

    // Playback audio now follows a two-stage pipeline: Whisper ASR, then
    // multilingual text translation. Detect language from the recognized words.
    private fun translatePlaybackTranscript(transcript: String, endpoint: String, apiKey: String) {
        val scriptLanguage = detectIndicScriptLanguage(transcript)
        val configuredLanguage = sourceLocale.takeIf { it.isNotBlank() && it != "auto" }
        val knownLanguage = scriptLanguage ?: configuredLanguage
        if (knownLanguage != null) {
            translatePlaybackText(transcript, knownLanguage, endpoint, apiKey)
            return
        }

        try {
            if (languageIdentifier == null) languageIdentifier = LanguageIdentification.getClient()
            languageIdentifier?.identifyLanguage(transcript)
                ?.addOnSuccessListener { detected ->
                    if (detected.isNullOrBlank() || detected == "und") {
                        showText("Could not identify the spoken language in this audio segment.")
                    } else {
                        translatePlaybackText(transcript, detected, endpoint, apiKey)
                    }
                }
                ?.addOnFailureListener {
                    showText("Spoken-language detection failed for this audio segment.")
                }
        } catch (_: Exception) {
            showText("Spoken-language detection is unavailable.")
        }
    }

    private fun translatePlaybackText(transcript: String, sourceTag: String, endpoint: String, apiKey: String) {
        SelfHostedTranslationClient.translate(
            endpoint,
            apiKey,
            transcript,
            targetLocale,
            sourceTag,
            contextMemory.recentSourceDialogue()
        ) { translationResult ->
            mainHandler.post {
                translationResult.onSuccess { translated ->
                    if (translated.isNotBlank()) {
                        contextMemory.remember(transcript, translated)
                        showText(SubtitleContextMemory.formatForOverlay(translated))
                    }
                }.onFailure { error ->
                    showText("LiveSub translation: ${error.message ?: "request failed"}")
                }
            }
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
        if (detected != null) {
            sourceLocale = when (detected.substringBefore("-").lowercase()) {
                "ta" -> "ta-IN"
                "ml" -> "ml-IN"
                else -> detected
            }
            speechLanguageDetected = true
        }
    }

    // Prefer the actual writing system when the recognizer returns native-script
    // Tamil or Malayalam. Provider language labels can otherwise be missing or wrong.
    private fun detectIndicScriptLanguage(text: String): String? {
        var tamil = 0
        var malayalam = 0
        text.codePoints().forEach { cp ->
            when (cp) {
                in 0x0B80..0x0BFF -> tamil++
                in 0x0D00..0x0D7F -> malayalam++
            }
        }
        return when {
            tamil >= 2 && tamil > malayalam -> "ta-IN"
            malayalam >= 2 && malayalam > tamil -> "ml-IN"
            else -> null
        }
    }

    private var pendingPartialText: String = ""
    private var pendingPartialBundle: Bundle? = null
    private val partialCommit = Runnable {
        val candidate = pendingPartialText
        val metadata = pendingPartialBundle
        if (candidate.isNotBlank() && candidate != lastPhrase &&
            candidate.split(Regex("\\s+")).size >= 3 && candidate.length >= 14) {
            processPhrase(candidate, metadata)
        }
        pendingPartialText = ""
        pendingPartialBundle = null
    }

    private fun handle(bundle: Bundle?, isFinal: Boolean = true) {
        val phrase = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()?.trim()
        if (phrase.isNullOrBlank() || phrase == lastPhrase) return

        if (isFinal) {
            mainHandler.removeCallbacks(partialCommit)
            pendingPartialText = ""
            pendingPartialBundle = null
            processPhrase(phrase, bundle)
            return
        }

        // Translate a stable, meaningful partial hypothesis instead of waiting
        // for the recognizer's often much later final callback. The short debounce
        // avoids flashing unstable one-word hypotheses.
        if (phrase.split(Regex("\\s+")).size < 2 || phrase.length < 8) return
        pendingPartialText = phrase
        pendingPartialBundle = Bundle(bundle)
        mainHandler.removeCallbacks(partialCommit)
        mainHandler.postDelayed(partialCommit, 350L)
    }

    private fun processPhrase(phrase: String, bundle: Bundle?) {
        if (phrase.isBlank() || phrase == lastPhrase) return
        lastPhrase = phrase
        if (autoDetectSource) {
            val scriptLanguage = detectIndicScriptLanguage(phrase)
            if (scriptLanguage != null) {
                sourceLocale = scriptLanguage
                speechLanguageDetected = true
                translateRecognizedPhrase(phrase, scriptLanguage)
                return
            }
            updateDetectedLanguage(bundle)
            if (!speechLanguageDetected) {
                identifyLanguageFromText(phrase)
                return
            }
        } else {
            updateDetectedLanguage(bundle)
        }
        translateRecognizedPhrase(phrase, sourceLocale)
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
                        // Keep the detected language for the rest of this capture session.
                        // Re-identifying every subtitle cue adds latency and can discard cues
                        // while earlier language-identification callbacks are still running.
                        speechLanguageDetected = true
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
        val requestId = ++translationRequestId
        val preferences = getSharedPreferences("livesub_settings", MODE_PRIVATE)
        val endpoint = preferences.getString("translation_endpoint", "").orEmpty().trim().let { saved -> if (saved.isBlank() || saved.contains("livesub-translation.vercel.app") || saved.contains("livesub-translation.kavishkaakalanka274.workers.dev")) BuildConfig.LIVESUB_API_URL else saved }
        val apiKey = preferences.getString("translation_api_key", "").orEmpty()
        if (endpoint.isNotEmpty() && apiKey.isNotBlank()) {
            showText("Translating with LiveSub AI…")
            SelfHostedTranslationClient.translate(
                endpoint,
                apiKey,
                phrase,
                targetLocale,
                sourceTag,
                contextMemory.recentSourceDialogue()
            ) { result ->
                mainHandler.post {
                    result.onSuccess { translated ->
                        // Server requests are serialized in speech order; display every
                        // completed cue instead of hiding earlier sentences when a newer
                        // speech callback increments translationRequestId.
                        contextMemory.remember(phrase, translated)
                        showText(SubtitleContextMemory.formatForOverlay(translated))
                    }.onFailure {
                        if (requestId == translationRequestId) {
                            translateWithOnDeviceModel(phrase, sourceTag, requestId)
                        }
                    }
                }
            }
            return
        }
        translateWithOnDeviceModel(phrase, sourceTag, requestId)
    }

    private fun translateWithOnDeviceModel(phrase: String, sourceTag: String, requestId: Long) {
        val from = TranslateLanguage.fromLanguageTag(sourceTag.substringBefore("-"))
        val to = TranslateLanguage.fromLanguageTag(targetLocale.substringBefore("-"))
        if (from == null || to == null) {
            if (allowOnlineTranslation) translateOnline(phrase, sourceTag, targetLocale, requestId)
            else showText("This language needs an available translation model or a configured LiveSub server.")
            return
        }
        if (from == to) {
            contextMemory.remember(phrase, phrase)
            showText(phrase)
            return
        }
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
                    if (requestId == translationRequestId) {
                        contextMemory.remember(phrase, result)
                        showText(result)
                    }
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
                    connectTimeout = 2500
                    readTimeout = 4500
                }
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val translated = json.optJSONObject("responseData")?.optString("translatedText").orEmpty()
                val statusCode = json.optInt("responseStatus", 0)
                if (statusCode == 200 && translated.isNotBlank()) {
                    contextMemory.remember(phrase, translated)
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
        mainHandler.removeCallbacks(partialCommit)
        pendingPartialText = ""
        pendingPartialBundle = null
        contextMemory.clear()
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
