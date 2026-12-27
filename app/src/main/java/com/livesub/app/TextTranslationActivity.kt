package com.livesub.app

import android.app.Activity
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.view.ViewGroup
import android.widget.*
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.TranslateLanguage

/**
 * Explicit, user-initiated selected-text translation.
 * Translation models are downloaded once, then supported pairs can work offline.
 */
class TextTranslationActivity : Activity() {
    private val languages = listOf(
        "English" to "en", "Tamil" to "ta",
        "Hindi" to "hi", "French" to "fr", "Spanish" to "es",
        "German" to "de", "Japanese" to "ja", "Korean" to "ko",
        "Arabic" to "ar", "Chinese" to "zh", "Portuguese" to "pt",
        "Russian" to "ru", "Italian" to "it", "Dutch" to "nl",
        "Turkish" to "tr", "Thai" to "th", "Vietnamese" to "vi",
        "Indonesian" to "id", "Malay" to "ms"
    )
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var target: Spinner
    private lateinit var status: TextView
    private var translator: Translator? = null
    private var floatingManager: WindowManager? = null
    private var floatingView: LinearLayout? = null
    private var floatingParams: WindowManager.LayoutParams? = null
    private var pendingFloatingTranslation: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val selected = if (intent?.action == Intent.ACTION_PROCESS_TEXT) {
            intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        } else ""
        buildUi(selected)
    }

    private fun buildUi(selected: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(0xFF101827.toInt())
        }
        fun heading(value: String, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 8, 0, 8)
        }
        root.addView(heading("LiveSub text translation", 24f))
        root.addView(heading("Selected text", 15f))
        input = EditText(this).apply {
            setText(selected)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFB8C7DC.toInt())
            setHint("Paste or type text here")
            minLines = 3
            gravity = android.view.Gravity.TOP
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xFF263449.toInt())
        }
        root.addView(input, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(heading("Translate into", 15f))
        target = Spinner(this)
        target.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, languages.map { it.first })
        target.setSelection(0)
        root.addView(target)
        val translate = Button(this).apply {
            text = "Translate offline"
            setOnClickListener { translateText() }
        }
        root.addView(translate, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(Button(this).apply {
            text = "Extract text from photo"
            setOnClickListener {
                val picker = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }
                startActivityForResult(Intent.createChooser(picker, "Choose a photo"), REQUEST_PHOTO)
            }
        }, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        status = heading("Models download the first time. After download, supported languages can work offline.", 13f)
        status.setTextColor(0xFFFFD18A.toInt())
        root.addView(status)
        root.addView(heading("Translation", 15f))
        output = heading("", 18f)
        output.setTextIsSelectable(true)
        root.addView(output, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(Button(this).apply {
            text = "Copy translation"
            setOnClickListener {
                val value = output.text.toString()
                if (value.isNotBlank()) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("LiveSub translation", value))
                    status.text = "Copied. Paste it into your chat."
                }
            }
        }, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    @Deprecated("Android activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PHOTO || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        status.text = "Reading text from photo on this phone…"
        try {
            val image = InputImage.fromFilePath(this, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    input.setText(result.text)
                    status.text = if (result.text.isBlank()) "No readable text found in this photo." else "Photo text extracted. Choose a language and translate."
                    recognizer.close()
                }
                .addOnFailureListener { error ->
                    status.text = "Photo text extraction failed: " + (error.localizedMessage ?: "try another image")
                    recognizer.close()
                }
        } catch (error: Exception) {
            status.text = "Could not open this photo: " + (error.localizedMessage ?: "try again")
        }
    }

    private fun showFloatingTranslation(value: String) {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            pendingFloatingTranslation = value
            status.text = "Allow LiveSub floating-window permission, then return here."
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        removeFloatingTranslation()
        floatingManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 12)
            background = GradientDrawable().apply {
                setColor(0xF018202D.toInt())
                cornerRadius = 14f
                setStroke(3, Color.RED)
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "LiveSub translation"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(4, 4, 4, 4)
        }
        val close = TextView(this).apply {
            text = "×"
            textSize = 25f
            setTextColor(Color.RED)
            gravity = Gravity.CENTER
            setPadding(12, 0, 8, 0)
            setOnClickListener {
                removeFloatingTranslation()
                finish()
            }
        }
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(close)
        val translatedText = TextView(this).apply {
            text = value
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(6, 8, 6, 8)
            setTextIsSelectable(true)
        }
        panel.addView(header)
        val textScroll = ScrollView(this).apply { addView(translatedText) }
        panel.addView(textScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val resizeHandle = TextView(this).apply {
            text = "↘ Resize"
            textSize = 12f
            gravity = Gravity.END
            setTextColor(Color.RED)
            setPadding(8, 6, 4, 2)
        }
        panel.addView(resizeHandle)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.78f).toInt().coerceAtLeast(240),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = (resources.displayMetrics.heightPixels * 0.35f).toInt()
        }
        floatingParams = params
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var initialDistance = 0f
        var initialWidth = params.width
        var initialHeight = 0
        panel.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (event.pointerCount >= 2) {
                        val dx = event.getX(0) - event.getX(1)
                        val dy = event.getY(0) - event.getY(1)
                        initialDistance = kotlin.math.sqrt(dx * dx + dy * dy)
                        initialWidth = params.width
                        initialHeight = view.height
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount >= 2 && initialDistance > 0f) {
                        val dx = event.getX(0) - event.getX(1)
                        val dy = event.getY(0) - event.getY(1)
                        val distance = kotlin.math.sqrt(dx * dx + dy * dy)
                        val scale = (distance / initialDistance).coerceIn(0.65f, 1.8f)
                        params.width = (initialWidth * scale).toInt().coerceIn(220, resources.displayMetrics.widthPixels)
                        params.height = (initialHeight * scale).toInt().coerceIn(130, (resources.displayMetrics.heightPixels * 0.8f).toInt())
                        try { floatingManager?.updateViewLayout(view, params) } catch (_: Exception) {}
                    } else {
                        params.x = (startX + event.rawX - downX).toInt().coerceAtLeast(0)
                        params.y = (startY + event.rawY - downY).toInt().coerceAtLeast(0)
                        try { floatingManager?.updateViewLayout(view, params) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    initialDistance = 0f
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    initialDistance = 0f
                    true
                }
                else -> true
            }
        }
        var resizeStartX = 0f
        var resizeStartY = 0f
        var resizeStartWidth = params.width
        var resizeStartHeight = 0
        resizeHandle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resizeStartX = event.rawX
                    resizeStartY = event.rawY
                    resizeStartWidth = params.width
                    resizeStartHeight = panel.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.width = (resizeStartWidth + event.rawX - resizeStartX).toInt().coerceIn(220, resources.displayMetrics.widthPixels)
                    params.height = (resizeStartHeight + event.rawY - resizeStartY).toInt().coerceIn(130, (resources.displayMetrics.heightPixels * 0.8f).toInt())
                    try { floatingManager?.updateViewLayout(panel, params) } catch (_: Exception) {}
                    true
                }
                else -> true
            }
        }
        floatingView = panel
        try {
            floatingManager?.addView(panel, params)
        } catch (_: Exception) {
            floatingView = null
            status.text = "Could not display floating translation."
        }
    }

    override fun onResume() {
        super.onResume()
        if (android.provider.Settings.canDrawOverlays(this)) {
            pendingFloatingTranslation?.let { value ->
                pendingFloatingTranslation = null
                showFloatingTranslation(value)
            }
        }
    }

    private fun removeFloatingTranslation() {
        floatingView?.let { view ->
            try { floatingManager?.removeView(view) } catch (_: Exception) {}
        }
        floatingView = null
        floatingParams = null
        floatingManager = null
    }

    private fun translateText() {
        val value = input.text.toString().trim()
        if (value.isEmpty()) {
            status.text = "Enter or select some text first."
            return
        }
        val targetTag = languages[target.selectedItemPosition].second
        val targetCode = TranslateLanguage.fromLanguageTag(targetTag)
        if (targetCode == null) {
            status.text = "This target language is not supported by the installed translation library."
            return
        }
        status.text = "Detecting source language…"
        LanguageIdentification.getClient().identifyLanguage(value)
            .addOnSuccessListener { detected ->
                val sourceTag = if (detected == "und") "en" else detected
                val sourceCode = TranslateLanguage.fromLanguageTag(sourceTag)
                if (sourceCode == null || sourceCode == targetCode) {
                    if (sourceCode == targetCode) {
                        output.text = value
                        status.text = "Text is already in the selected language."
                    } else {
                        status.text = "Could not identify a supported source language. Please use English text or try again."
                    }
                    return@addOnSuccessListener
                }
                translator?.close()
                translator = Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(sourceCode)
                        .setTargetLanguage(targetCode)
                        .build()
                )
                status.text = "Preparing language model. First download needs internet; later use can be offline."
                translator?.downloadModelIfNeeded(DownloadConditions.Builder().build())
                    ?.addOnSuccessListener {
                        status.text = "Translating on this phone…"
                        translator?.translate(value)
                            ?.addOnSuccessListener { translated ->
                                output.text = translated
                                status.text = "Translation complete on this phone."
                                showFloatingTranslation(translated)
                            }
                            ?.addOnFailureListener { error ->
                                status.text = "Translation failed: ${error.localizedMessage ?: "try again"}"
                            }
                    }
                    ?.addOnFailureListener { error ->
                        status.text = "Could not download language model: ${error.localizedMessage ?: "check internet"}"
                    }
            }
            .addOnFailureListener { error ->
                status.text = "Language detection failed: ${error.localizedMessage ?: "try again"}"
            }
    }

    companion object {
        private const val REQUEST_PHOTO = 71
    }

    override fun onDestroy() {
        removeFloatingTranslation()
        translator?.close()
        translator = null
        super.onDestroy()
    }
}