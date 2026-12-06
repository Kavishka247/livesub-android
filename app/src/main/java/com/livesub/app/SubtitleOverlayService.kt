package com.livesub.app

import android.app.*
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.TranslateLanguage

class SubtitleOverlayService : Service() {
    companion object {
        const val ACTION_START = "com.livesub.START"
        const val EXTRA_SOURCE = "source_locale"
        const val EXTRA_TARGET = "target_locale"
        private const val CHANNEL = "livesub_live"
        private const val NOTIFICATION_ID = 41
    }
    private var manager: WindowManager? = null
    private var subtitle: TextView? = null
    private var recognizer: SpeechRecognizer? = null
    private var translator: Translator? = null
    private var sourceLocale = "en-US"
    private var targetLocale = "si-LK"
    private var active = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification())
        if (android.provider.Settings.canDrawOverlays(this)) showOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START) {
            sourceLocale = intent.getStringExtra(EXTRA_SOURCE) ?: "en-US"
            targetLocale = intent.getStringExtra(EXTRA_TARGET) ?: "si-LK"
            beginRecognition()
        }
        return START_NOT_STICKY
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
            .setContentTitle("LiveSub is listening")
            .setContentText("Live speech subtitles are active. Tap Stop to finish.")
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
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = 100 }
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
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: android.os.Bundle?) { showText("Listening…") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) { restart(sr) }
                override fun onResults(results: android.os.Bundle?) { handle(results); restart(sr) }
                override fun onPartialResults(partialResults: android.os.Bundle?) { handle(partialResults) }
                override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
            })
            sr.startListening(recognitionIntent())
        }
    }

    private fun recognitionIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, sourceLocale)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    private fun restart(sr: SpeechRecognizer) {
        if (!active) return
        subtitle?.postDelayed({ if (active && recognizer === sr) try { sr.startListening(recognitionIntent()) } catch (_: Exception) {} }, 450)
    }

    private fun handle(bundle: android.os.Bundle?) {
        val phrase = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
        if (phrase.isNullOrBlank()) return
        val from = TranslateLanguage.fromLanguageTag(sourceLocale.substringBefore("-"))
        val to = TranslateLanguage.fromLanguageTag(targetLocale.substringBefore("-"))
        if (from == null || to == null) { showText(phrase); return }
        if (from == to) { showText(phrase); return }
        showText(phrase + "\nTranslating…")
        try {
            translator?.close()
            translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
            translator?.downloadModelIfNeeded()?.addOnSuccessListener {
                translator?.translate(phrase)?.addOnSuccessListener { result ->
                    showText(result)
                }?.addOnFailureListener { showText("Translation error. Check connection.") }
            }?.addOnFailureListener { showText("Could not download language model.") }
        } catch (_: Exception) { showText(phrase) }
    }

    override fun onDestroy() {
        active = false
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        translator?.close()
        translator = null
        subtitle?.let { try { manager?.removeView(it) } catch (_: Exception) {} }
        subtitle = null
        manager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}