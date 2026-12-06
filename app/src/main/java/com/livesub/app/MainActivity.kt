package com.livesub.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.provider.Settings
import android.net.Uri
import android.view.Gravity
import android.widget.*
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

class MainActivity : Activity() {
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private lateinit var sourceSpinner: Spinner
    private lateinit var targetSpinner: Spinner
    private lateinit var status: TextView
    private lateinit var original: TextView
    private lateinit var translated: TextView
    private val languages = listOf(
        "English" to ("en" to "en-US"),
        "Sinhala" to ("si" to "si-LK"),
        "Tamil" to ("ta" to "ta-IN"),
        "Hindi" to ("hi" to "hi-IN"),
        "Spanish" to ("es" to "es-ES"),
        "French" to ("fr" to "fr-FR"),
        "German" to ("de" to "de-DE"),
        "Japanese" to ("ja" to "ja-JP"),
        "Korean" to ("ko" to "ko-KR"),
        "Arabic" to ("ar" to "ar-SA"),
        "Chinese" to ("zh" to "zh-CN"),
        "Portuguese" to ("pt" to "pt-PT"),
        "Russian" to ("ru" to "ru-RU"),
        "Italian" to ("it" to "it-IT"),
        "Bengali" to ("bn" to "bn-BD")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Speech recognition is unavailable on this phone.", Toast.LENGTH_LONG).show()
        }
        buildUi()
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(0xFF101827.toInt())
        }
        fun label(text: String, size: Float, color: Int = 0xFFFFFFFF.toInt()) =
            TextView(this).apply { this.text = text; textSize = size; setTextColor(color); setPadding(0, 10, 0, 10) }

        root.addView(label("LiveSub", 30f))
        root.addView(label("Live speech subtitles and translation", 15f, 0xFFB8C7DC.toInt()))
        root.addView(label("Spoken language", 14f))
        sourceSpinner = Spinner(this)
        root.addView(sourceSpinner)
        root.addView(label("Translate into", 14f))
        targetSpinner = Spinner(this)
        root.addView(targetSpinner)
        val names = languages.map { it.first }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        sourceSpinner.adapter = adapter
        targetSpinner.adapter = adapter
        sourceSpinner.setSelection(0)
        targetSpinner.setSelection(1)

        val start = Button(this).apply {
            text = "Start live subtitles"
            setOnClickListener { startListening() }
        }
        val stop = Button(this).apply {
            text = "Stop"
            setOnClickListener { stopListening() }
        }
        val overlay = Button(this).apply {
            text = "Allow floating overlay"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    startService(Intent(this@MainActivity, SubtitleOverlayService::class.java))
                    Toast.makeText(this@MainActivity, "Floating subtitle window enabled.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        status = label("Status: Ready", 14f, 0xFF8FE3B0.toInt())
        original = label("Original speech will appear here.", 16f)
        translated = label("Translation will appear here.", 19f, 0xFF8FE3FF.toInt())
        listOf(start, stop, overlay, status, label("Recognized speech", 14f), original,
            label("Translation", 14f), translated).forEach { root.addView(it) }
        root.addView(label("Important: this version listens through the phone microphone. It does not directly capture protected/internal audio from every video app. Keep this screen open while listening.", 12f, 0xFFFFD18A.toInt()))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
            status.text = "Status: Allow microphone permission first."
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "Status: Speech recognition is not available."
            return
        }
        stopListening()
        val source = languages[sourceSpinner.selectedItemPosition].second.second
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { status.text = "Status: Listening…" }
                override fun onBeginningOfSpeech() { status.text = "Status: Hearing speech…" }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { status.text = "Status: Processing…" }
                override fun onError(error: Int) {
                    if (listening) sr.startListening(recognitionIntent(source))
                    else status.text = "Status: Recognition stopped (code $error)."
                }
                override fun onResults(results: Bundle?) { handleResults(results, source) }
                override fun onPartialResults(partialResults: Bundle?) { handleResults(partialResults, source) }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            listening = true
            sr.startListening(recognitionIntent(source))
        }
    }

    private fun recognitionIntent(locale: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    private fun handleResults(bundle: Bundle?, sourceLocale: String) {
        val text = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
        original.text = text
        val targetCode = languages[targetSpinner.selectedItemPosition].second.first
        val sourceCode = languages[sourceSpinner.selectedItemPosition].second.first
        val source = TranslateLanguage.fromLanguageTag(sourceCode)
        val target = TranslateLanguage.fromLanguageTag(targetCode)
        if (source == null || target == null || source == target) {
            translated.text = if (source == target) text else "This language pair is not supported."
            sendOverlay(translated.text.toString())
            return
        }
        val translator = Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(source).setTargetLanguage(target).build())
        status.text = "Status: Preparing translation model…"
        translator.downloadModelIfNeeded().addOnSuccessListener {
            translator.translate(text).addOnSuccessListener { result ->
                translated.text = result
                status.text = "Status: Live translation"
                sendOverlay(result)
                translator.close()
            }.addOnFailureListener {
                translated.text = "Translation failed. Check your internet connection and try again."
                translator.close()
            }
        }.addOnFailureListener {
            status.text = "Status: Could not download language model."
            translator.close()
        }
    }

    private fun sendOverlay(text: String) {
        sendBroadcast(Intent("com.livesub.UPDATE_SUBTITLE").putExtra("subtitle", text).setPackage(packageName))
    }

    private fun stopListening() {
        listening = false
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        status.text = "Status: Stopped"
    }

    override fun onDestroy() {
        stopListening()
        super.onDestroy()
    }
}
