package com.livesub.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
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
        "Sinhala" to "si", "English" to "en", "Tamil" to "ta",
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
        translator?.close()
        translator = null
        super.onDestroy()
    }
}