package com.livesub.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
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
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import dev.ffmpegkit.tesseract.TesseractOCR
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import java.net.HttpURLConnection

/**
 * Explicit, user-initiated selected-text translation.
 * Translation models are downloaded once, then supported pairs can work offline.
 */
class TextTranslationActivity : Activity() {
    // Keep this list aligned with Google's currently supported on-device TranslateLanguage API.
    private val languages = listOf(
        "Afrikaans" to "af", "Albanian" to "sq", "Arabic" to "ar",
        "Belarusian" to "be", "Bengali" to "bn", "Bulgarian" to "bg",
        "Catalan" to "ca", "Chinese" to "zh", "Croatian" to "hr",
        "Czech" to "cs", "Danish" to "da", "Dutch" to "nl",
        "English" to "en", "Esperanto" to "eo", "Estonian" to "et",
        "Finnish" to "fi", "French" to "fr", "Galician" to "gl",
        "Georgian" to "ka", "German" to "de", "Greek" to "el",
        "Gujarati" to "gu", "Haitian Creole" to "ht", "Hebrew" to "he",
        "Hindi" to "hi", "Hungarian" to "hu", "Icelandic" to "is",
        "Indonesian" to "id", "Irish" to "ga", "Italian" to "it",
        "Japanese" to "ja", "Kannada" to "kn", "Korean" to "ko",
        "Latvian" to "lv", "Lithuanian" to "lt", "Macedonian" to "mk",
        "Malay" to "ms", "Maltese" to "mt", "Marathi" to "mr",
        "Norwegian" to "no", "Persian" to "fa", "Polish" to "pl",
        "Portuguese" to "pt", "Romanian" to "ro", "Russian" to "ru",
        "Slovak" to "sk", "Slovenian" to "sl", "Spanish" to "es",
        "Swahili" to "sw", "Swedish" to "sv", "Tagalog" to "tl",
        "Tamil" to "ta", "Telugu" to "te", "Thai" to "th",
        "Turkish" to "tr", "Ukrainian" to "uk", "Urdu" to "ur",
        "Vietnamese" to "vi", "Welsh" to "cy"
    )
    private val supportedLanguages by lazy {
        languages.filter { TranslateLanguage.fromLanguageTag(it.second) != null }
    }
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var target: Spinner
    private lateinit var source: Spinner
    private lateinit var ocrLanguage: Spinner
    private val ocrScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ocrLanguages = listOf(
        "Afrikaans" to "afr", "Amharic" to "amh", "Arabic" to "ara",
        "Assamese" to "asm", "Azerbaijani" to "aze", "Belarusian" to "bel",
        "Bengali" to "ben", "Tibetan" to "bod", "Bosnian" to "bos",
        "Bulgarian" to "bul", "Catalan" to "cat", "Cebuano" to "ceb",
        "Chinese (Simplified)" to "chi_sim", "Chinese (Traditional)" to "chi_tra",
        "Croatian" to "hrv", "Czech" to "ces", "Danish" to "dan",
        "German" to "deu", "Greek" to "ell", "English" to "eng",
        "Esperanto" to "epo", "Estonian" to "est", "Persian" to "fas",
        "Finnish" to "fin", "French" to "fra", "Irish" to "gle",
        "Gujarati" to "guj", "Haitian Creole" to "hat", "Hebrew" to "heb",
        "Hindi" to "hin", "Hungarian" to "hun", "Armenian" to "hye",
        "Indonesian" to "ind", "Icelandic" to "isl", "Italian" to "ita",
        "Japanese" to "jpn", "Javanese" to "jav", "Kannada" to "kan",
        "Georgian" to "kat", "Kazakh" to "kaz", "Khmer" to "khm",
        "Korean" to "kor", "Lao" to "lao", "Latin" to "lat",
        "Latvian" to "lav", "Lithuanian" to "lit", "Malayalam" to "mal",
        "Marathi" to "mar", "Macedonian" to "mkd", "Maltese" to "mlt",
        "Mongolian" to "mon", "Burmese" to "mya", "Nepali" to "nep",
        "Dutch" to "nld", "Norwegian" to "nor", "Oriya" to "ori",
        "Punjabi" to "pan", "Polish" to "pol", "Portuguese" to "por",
        "Pashto" to "pus", "Romanian" to "ron", "Russian" to "rus",
        "Slovak" to "slk", "Slovenian" to "slv",
        "Albanian" to "sqi", "Serbian" to "srp", "Spanish" to "spa",
        "Swahili" to "swa", "Swedish" to "swe", "Tamil" to "tam",
        "Telugu" to "tel", "Thai" to "tha", "Turkish" to "tur",
        "Ukrainian" to "ukr", "Urdu" to "urd", "Uzbek" to "uzb",
        "Vietnamese" to "vie", "Yiddish" to "yid"
    )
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
        val prefs = getSharedPreferences("livesub_settings", MODE_PRIVATE)
        val blueTheme = prefs.getString("app_theme", "black") == "blue"
        val bg = if (blueTheme) 0xFF071B35.toInt() else 0xFF090D16.toInt()
        val surface = if (blueTheme) 0xFF102B4C.toInt() else 0xFF171F2D.toInt()
        val accent = 0xFF278BFF.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 24, 22, 28)
            setBackgroundColor(bg)
        }
        fun heading(value: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 9, 0, 9)
        }
        fun actionButton(label: String, action: () -> Unit, primary: Boolean = false) =
            Button(this).apply {
                text = label
                textSize = 14f
                isAllCaps = false
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = 14f
                    setColor(if (primary) accent else surface)
                    setStroke(1, if (primary) accent else 0xFF315477.toInt())
                }
                minHeight = 52
                setOnClickListener { action() }
            }
        root.addView(heading("LiveSub", 30f))
        root.addView(heading("TEXT & PHOTO TRANSLATION", 13f, 0xFF75B7FF.toInt()))
        root.addView(actionButton(
            "Theme: " + if (blueTheme) "Ocean Blue  •  Change" else "Midnight Black  •  Change",
            {
                val current = input.text.toString()
                prefs.edit().putString("app_theme", if (blueTheme) "black" else "blue").apply()
                buildUi(current)
            }
        ))
        root.addView(heading("TEXT TRANSLATION", 17f, 0xFF75B7FF.toInt()))
        root.addView(heading("Selected or pasted text", 14f))
        input = EditText(this).apply {
            setText(selected)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFFB8C7DC.toInt())
            setHint("Paste or type text here")
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            minLines = 3
            gravity = android.view.Gravity.TOP
            setPadding(14, 14, 14, 14)
            background = GradientDrawable().apply {
                setColor(surface)
                cornerRadius = 12f
                setStroke(1, 0xFF315477.toInt())
            }
        }
        root.addView(input, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(heading("Source language", 14f))
        source = Spinner(this)
        source.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Auto detect") + supportedLanguages.map { it.first })
        root.addView(source)
        root.addView(heading("Translate into", 14f))
        target = Spinner(this)
        target.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, supportedLanguages.map { it.first })
        target.setSelection(supportedLanguages.indexOfFirst { it.second == "en" }.coerceAtLeast(0))
        root.addView(target)
        root.addView(actionButton("TRANSLATE TEXT  →", { translateText() }, true),
            LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 10; bottomMargin = 8 })
        root.addView(heading("PHOTO / SCREENSHOT OCR", 17f, 0xFF75B7FF.toInt()))
        root.addView(heading("Choose the language visible in your photo", 13f))
        ocrLanguage = Spinner(this)
        ocrLanguage.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, ocrLanguages.map { it.first })
        root.addView(ocrLanguage)
        ocrLanguage.setSelection(ocrLanguages.indexOfFirst { it.second == "eng" }.coerceAtLeast(0))
        root.addView(actionButton("SELECT PHOTO & EXTRACT TEXT  →", {
            val picker = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }
            startActivityForResult(Intent.createChooser(picker, "Choose a photo"), REQUEST_PHOTO)
        }), LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 8 })
        status = heading("Language models download when first needed. Installed models can then be reused offline on this phone.", 12f, 0xFFFFD18A.toInt())
        root.addView(status)
        root.addView(heading("TRANSLATED RESULT", 17f, 0xFF75B7FF.toInt()))
        output = heading("", 18f)
        output.setTextIsSelectable(true)
        root.addView(output, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = 6
            bottomMargin = 8
        })
        root.addView(actionButton("COPY TRANSLATION", {
            val value = output.text.toString()
            if (value.isNotBlank()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("LiveSub translation", value))
                status.text = "Copied. Paste it into your chat."
            }
        }))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    @Deprecated("Android activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PHOTO || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            // Decode bounds first and downsample large photos for low-memory phones.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                status.text = "Could not read this photo."
                return
            }
            var sample = 1
            while (bounds.outWidth / sample > 1920 || bounds.outHeight / sample > 1920) sample *= 2
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOptions)
            }
            if (bitmap == null) {
                status.text = "Could not open this photo."
                return
            }
            showCropSelection(bitmap)
        } catch (error: Exception) {
            status.text = "Could not open this photo: " + (error.localizedMessage ?: "try again")
        }
    }


    private fun showCropSelection(bitmap: Bitmap) {
        val cropView = CropSelectionView(this, bitmap)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Select text area")
            .setMessage("Drag across the part of the photo or screenshot you want LiveSub to read.")
            .setView(cropView)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Read selected area", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val cropped = cropView.getCroppedBitmap()
                if (cropped == null) {
                    status.text = "Select a region first."
                    return@setOnClickListener
                }
                dialog.dismiss()
                recognizeBitmap(cropped)
            }
        }
        dialog.show()
    }

    private fun recognizeBitmap(bitmap: Bitmap) {
        val (languageName, languageCode) = ocrLanguages[ocrLanguage.selectedItemPosition]
        status.text = "Preparing " + languageName + " OCR model…"
        ocrScope.launch {
            val ocr = TesseractOCR()
            try {
                val installed = withContext(Dispatchers.IO) {
                    ocr.getAvailableLanguages(this@TextTranslationActivity)
                }
                if (languageCode != "eng" && languageCode !in installed) {
                    status.text = "Downloading " + languageName + " OCR pack (one-time)…"
                    val modelFile = withContext(Dispatchers.IO) {
                        // Download to a temporary file; addLanguage copies it into persistent tessdata storage.
                        val modelDirectory = cacheDir
                        val destination = File(modelDirectory, languageCode + ".traineddata")
                        if (!destination.exists() || destination.length() < 10_000L) {
                            val temporary = File(modelDirectory, languageCode + ".traineddata.part")
                            temporary.delete()
                            val connection = URL(
                                "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/" +
                                    languageCode + ".traineddata"
                            ).openConnection() as HttpURLConnection
                            try {
                                connection.connectTimeout = 20000
                                connection.readTimeout = 60000
                                connection.requestMethod = "GET"
                                connection.connect()
                                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                                    throw IllegalStateException(
                                        "This OCR language pack is unavailable (HTTP " +
                                            connection.responseCode + "). Choose another language."
                                    )
                                }
                                connection.inputStream.use { source ->
                                    temporary.outputStream().use { target -> source.copyTo(target) }
                                }
                                if (temporary.length() < 10_000L) {
                                    temporary.delete()
                                    throw IllegalStateException("Downloaded OCR pack is incomplete.")
                                }
                                if (destination.exists()) destination.delete()
                                if (!temporary.renameTo(destination)) {
                                    temporary.copyTo(destination, overwrite = true)
                                    temporary.delete()
                                }
                            } finally {
                                connection.disconnect()
                            }
                        }
                        if (!destination.exists() || destination.length() < 10_000L) {
                            throw IllegalStateException("OCR language pack is missing or incomplete. Try again.")
                        }
                        destination
                    }
                    if (languageCode != "eng") {
                        ocr.addLanguage(this@TextTranslationActivity, languageCode, modelFile)
                    }
                    // addLanguage copies into persistent filesDir/tesseract/tessdata storage.
                    modelFile.delete()
                }
                status.text = "Reading selected area in " + languageName + "…"
                ocr.initialize(this@TextTranslationActivity, languageCode)
                val result = ocr.recognize(bitmap)
                input.setText(result.text)
                status.text = if (result.text.isBlank()) {
                    "No readable " + languageName + " text found. Try a clearer photo."
                } else {
                    languageName + " text extracted (" + result.confidence + "% OCR confidence). Choose a target language and translate."
                }
            } catch (error: Exception) {
                status.text = "Photo OCR failed: " + (error.localizedMessage ?: "check internet and try again")
            } finally {
                ocr.release()
            }
        }
    }

    private class CropSelectionView(context: Context, private val bitmap: Bitmap) : View(context) {
        private val imageRect = RectF()
        private val selection = RectF()
        private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.RED
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private var startX = 0f
        private var startY = 0f
        private var selecting = false

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val desiredHeight = (420f * resources.displayMetrics.density).toInt()
            val measuredWidth = MeasureSpec.getSize(widthMeasureSpec)
            val measuredHeight = resolveSize(desiredHeight, heightMeasureSpec)
            setMeasuredDimension(measuredWidth, measuredHeight)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (bitmap.width == 0 || bitmap.height == 0) return
            val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            val drawWidth = bitmap.width * scale
            val drawHeight = bitmap.height * scale
            val left = (width - drawWidth) / 2f
            val top = (height - drawHeight) / 2f
            imageRect.set(left, top, left + drawWidth, top + drawHeight)
            canvas.drawBitmap(bitmap, null, imageRect, imagePaint)
            if (!selection.isEmpty) canvas.drawRect(selection, borderPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!imageRect.contains(event.x, event.y)) return false
                    startX = event.x
                    startY = event.y
                    selection.set(startX, startY, startX, startY)
                    selecting = true
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> if (selecting) {
                    selection.set(
                        startX.coerceIn(imageRect.left, imageRect.right),
                        startY.coerceIn(imageRect.top, imageRect.bottom),
                        event.x.coerceIn(imageRect.left, imageRect.right),
                        event.y.coerceIn(imageRect.top, imageRect.bottom)
                    )
                    selection.sort()
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    selecting = false
                    return true
                }
            }
            return true
        }

        fun getCroppedBitmap(): Bitmap? {
            if (imageRect.isEmpty || selection.width() < 8f || selection.height() < 8f) return null
            val scaleX = bitmap.width / imageRect.width()
            val scaleY = bitmap.height / imageRect.height()
            val left = ((selection.left - imageRect.left) * scaleX).toInt().coerceIn(0, bitmap.width - 1)
            val top = ((selection.top - imageRect.top) * scaleY).toInt().coerceIn(0, bitmap.height - 1)
            val right = ((selection.right - imageRect.left) * scaleX).toInt().coerceIn(left + 1, bitmap.width)
            val bottom = ((selection.bottom - imageRect.top) * scaleY).toInt().coerceIn(top + 1, bitmap.height)
            return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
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
        val resizeHandle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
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
        fun adjustSize(widthDelta: Int = 0, heightDelta: Int = 0) {
            val currentHeight = if (params.height > 0) params.height else panel.height
            params.width = (params.width + widthDelta).coerceIn(220, resources.displayMetrics.widthPixels)
            params.height = (currentHeight + heightDelta).coerceIn(130, (resources.displayMetrics.heightPixels * 0.8f).toInt())
            try { floatingManager?.updateViewLayout(panel, params) } catch (_: Exception) {}
        }
        listOf(
            "W−" to { adjustSize(widthDelta = -40) },
            "W+" to { adjustSize(widthDelta = 40) },
            "H−" to { adjustSize(heightDelta = -40) },
            "H+" to { adjustSize(heightDelta = 40) }
        ).forEach { (label, action) ->
            resizeHandle.addView(Button(this).apply {
                text = label
                textSize = 10f
                minWidth = 0
                minimumWidth = 0
                setPadding(8, 0, 8, 0)
                setOnClickListener { action() }
            })
        }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var initialDistance = 0f
        var initialWidth = params.width
        var initialHeight = 0
        title.setOnTouchListener { _, event ->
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
                        initialHeight = panel.height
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
                        try { floatingManager?.updateViewLayout(panel, params) } catch (_: Exception) {}
                    } else {
                        params.x = (startX + event.rawX - downX).toInt().coerceAtLeast(0)
                        params.y = (startY + event.rawY - downY).toInt().coerceAtLeast(0)
                        try { floatingManager?.updateViewLayout(panel, params) } catch (_: Exception) {}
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
        val targetCode = TranslateLanguage.fromLanguageTag(supportedLanguages[target.selectedItemPosition].second)
        if (targetCode == null) {
            status.text = "This target language is not supported by the installed translation library."
            return
        }
        val chosenSource = if (source.selectedItemPosition == 0) null
            else TranslateLanguage.fromLanguageTag(supportedLanguages[source.selectedItemPosition - 1].second)
        if (source.selectedItemPosition > 0 && chosenSource == null) {
            status.text = "That source language is not supported."
            return
        }
        if (chosenSource != null) {
            translateWithSource(value, chosenSource, targetCode)
            return
        }
        status.text = "Detecting source language…"
        val identifier = LanguageIdentification.getClient()
        identifier.identifyLanguage(value)
            .addOnSuccessListener { detected ->
                if (detected == "und") {
                    status.text = "Could not identify the source language. Add more text or choose the source language manually."
                } else {
                    translateWithSource(value, TranslateLanguage.fromLanguageTag(detected), targetCode)
                }
                identifier.close()
            }
            .addOnFailureListener { error ->
                status.text = "Language detection failed: ${error.localizedMessage ?: "try again"}"
                identifier.close()
            }
    }

    private fun translateWithSource(value: String, sourceCode: String?, targetCode: String) {
        if (sourceCode == null) {
            status.text = "This source language is not supported by on-device translation. Choose one of the listed languages manually."
            return
        }
        if (sourceCode == targetCode) {
            output.text = value
            status.text = "Text is already in the selected language."
            return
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

    companion object {
        private const val REQUEST_PHOTO = 71
    }

    override fun onDestroy() {
        removeFloatingTranslation()
        translator?.close()
        translator = null
        ocrScope.cancel()
        super.onDestroy()
    }
}