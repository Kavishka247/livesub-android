package com.livesub.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.*
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
 
class MainActivity : Activity() {
    private val langs = listOf(
        "Sinhala" to "si-LK", "English" to "en-US", "Tamil" to "ta-IN",
        "Hindi" to "hi-IN", "Spanish" to "es-ES", "French" to "fr-FR",
        "German" to "de-DE", "Japanese" to "ja-JP", "Korean" to "ko-KR",
        "Arabic" to "ar-SA", "Chinese (Mandarin)" to "zh-CN", "Portuguese" to "pt-PT",
        "Russian" to "ru-RU", "Italian" to "it-IT", "Bengali" to "bn-BD",
        "Dutch" to "nl-NL", "Turkish" to "tr-TR", "Thai" to "th-TH",
        "Vietnamese" to "vi-VN", "Indonesian" to "id-ID", "Malay" to "ms-MY",
        "Urdu" to "ur-PK", "Ukrainian" to "uk-UA", "Polish" to "pl-PL",
        "Swedish" to "sv-SE", "Danish" to "da-DK", "Finnish" to "fi-FI",
        "Norwegian" to "no-NO", "Greek" to "el-GR", "Hebrew" to "he-IL",
        "Czech" to "cs-CZ", "Romanian" to "ro-RO", "Hungarian" to "hu-HU",
        "Bulgarian" to "bg-BG", "Croatian" to "hr-HR", "Serbian" to "sr-RS",
        "Slovak" to "sk-SK", "Marathi" to "mr-IN", "Gujarati" to "gu-IN",
        "Kannada" to "kn-IN", "Telugu" to "te-IN", "Malayalam" to "ml-IN",         "Afrikaans" to "af-ZA", "Amharic" to "am-ET", "Asturian" to "ast-ES",
        "Azerbaijani" to "az-AZ", "Bashkir" to "ba-RU", "Belarusian" to "be-BY",
        "Bosnian" to "bs-BA", "Breton" to "br-FR", "Catalan" to "ca-ES",
        "Cebuano" to "ceb-PH", "Welsh" to "cy-GB", "Estonian" to "et-EE",
        "Fulah" to "ff-SN", "Western Frisian" to "fy-NL", "Irish" to "ga-IE",
        "Scottish Gaelic" to "gd-GB", "Galician" to "gl-ES", "Hausa" to "ha-NG",
        "Armenian" to "hy-AM", "Igbo" to "ig-NG", "Ilocano" to "ilo-PH",
        "Icelandic" to "is-IS", "Javanese" to "jv-ID", "Georgian" to "ka-GE",
        "Kazakh" to "kk-KZ", "Khmer" to "km-KH", "Luganda" to "lg-UG",
        "Lingala" to "ln-CD", "Lao" to "lo-LA", "Lithuanian" to "lt-LT",
        "Latvian" to "lv-LV", "Luxembourgish" to "lb-LU", "Malagasy" to "mg-MG",
        "Macedonian" to "mk-MK", "Mongolian" to "mn-MN", "Burmese" to "my-MM",
        "Nepali" to "ne-NP", "Northern Sotho" to "ns-ZA", "Occitan" to "oc-FR",
        "Punjabi" to "pa-IN", "Pashto" to "ps-AF", "Sindhi" to "sd-IN",
        "Slovenian" to "sl-SI", "Somali" to "so-SO", "Albanian" to "sq-AL",
        "Swati" to "ss-SZ", "Sundanese" to "su-ID", "Swahili" to "sw-KE",
        "Tagalog" to "tl-PH", "Tswana" to "tn-ZA", "Uzbek" to "uz-UZ",
        "Wolof" to "wo-SN", "Xhosa" to "xh-ZA", "Yiddish" to "yi-IL",
        "Yoruba" to "yo-NG", "Zulu" to "zu-ZA",
        "Persian" to "fa-IR"
    )
    private lateinit var target: Spinner
    private lateinit var source: Spinner
    private val sourceOptions by lazy { listOf("Auto detect" to "auto") + langs }
    private lateinit var status: TextView
    private lateinit var modelProgress: ProgressBar
    private lateinit var modelStatus: TextView
    private lateinit var modelButton: Button
    private lateinit var textInput: EditText
    private lateinit var translationOutput: TextView
    private lateinit var updateStatus: TextView
    private lateinit var installUpdateButton: Button
    private var downloadedUpdateFile: File? = null
    private var onlineTranslationAllowed = false
    private val settings by lazy { getSharedPreferences("livesub_settings", MODE_PRIVATE) }
    private var serverStatus: TextView? = null
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(0xFF101827.toInt())
        }
        fun text(s: String, size: Float, color: Int = 0xFFFFFFFF.toInt()) =
            TextView(this).apply { text=s; textSize=size; setTextColor(color); setPadding(0, dp(8), 0, dp(8)) }
        root.addView(text("LiveSub", 30f))
        root.addView(text("Floating live subtitles & translation", 15f, 0xFFB8C7DC.toInt()))
        root.addView(text("Spoken language", 14f))
        source = Spinner(this)
        root.addView(source)
        source.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sourceOptions.map { it.first })
        val savedSource = settings.getString("source_locale", "auto")
        source.setSelection(sourceOptions.indexOfFirst { it.second == savedSource }.coerceAtLeast(0))
        source.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                settings.edit().putString("source_locale", sourceOptions[position].second).apply()
            }
        }
        root.addView(text("Translate into", 14f))
        target = Spinner(this)
        root.addView(target)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, langs.map { it.first })
        target.adapter = adapter
        target.setSelection(langs.indexOfFirst { it.second == settings.getString("target_locale", "si-LK") }.coerceAtLeast(0))
        target.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                settings.edit().putString("target_locale", langs[position].second).apply()
            }
        }

        val allow = Button(this).apply {
            text = "Allow floating window"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity))
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                else status.text = "Floating window permission is ready."
            }
        }
        val server = Button(this).apply {
            text = "Configure LiveSub AI server"
            setOnClickListener { configureServer() }
        }
        serverStatus = text("AI server: " + if (settings.getString("translation_endpoint", "").isNullOrBlank()) "Not connected" else "Address saved", 13f, 0xFFFFD18A.toInt())
        val testServer = Button(this).apply {
            text = "Test AI server connection"
            setOnClickListener {
                val endpoint = settings.getString("translation_endpoint", BuildConfig.LIVESUB_API_URL)?.trim().orEmpty()
                if (endpoint.isBlank()) {
                    status.text = "Add an AI server address first."
                } else {
                    status.text = "Checking AI server and model readiness…"
                    SelfHostedTranslationClient.checkHealth(endpoint, settings.getString("translation_api_key", "").orEmpty()) { result ->
                        runOnUiThread {
                            result.onSuccess { status.text = it }
                                .onFailure { status.text = "AI server check failed: ${it.message ?: "Not reachable"}" }
                        }
                    }
                }
            }
        }
        modelStatus = text("AI model: Not downloaded (about 682 MB)", 13f, 0xFFB8C7DC.toInt())
        modelProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        modelButton = Button(this).apply {
            text = "Download / prepare streaming AI model"
            setOnClickListener { downloadStreamingModel() }
        }
        root.addView(text("App updates", 19f))
        updateStatus = text("App update: checking is manual", 13f, 0xFFB8C7DC.toInt())
        val checkUpdates = Button(this).apply {
            text = "Check for app updates"
            setOnClickListener { checkForAppUpdates() }
        }
        installUpdateButton = Button(this).apply {
            text = "Install downloaded update"
            visibility = android.view.View.GONE
            setOnClickListener { installDownloadedUpdate() }
        }
        root.addView(text("Text translation", 19f))
        textInput = EditText(this).apply {
            hint = "Type or paste text to translate"
            minLines = 3
            maxLines = 6
            gravity = android.view.Gravity.TOP
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AAAC0.toInt())
            setBackgroundColor(0xFF1B2A40.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        translationOutput = text("Translation will appear here", 15f, 0xFF8FE3B0.toInt())
        val translateText = Button(this).apply {
            text = "Translate text"
            setOnClickListener { translateText(textInput.text.toString()) }
        }
        val choosePhoto = Button(this).apply {
            text = "Translate text in a photo"
            setOnClickListener {
                val pick = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }
                startActivityForResult(Intent.createChooser(pick, "Choose a photo"), REQUEST_PHOTO)
            }
        }
        val screenTranslate = Button(this).apply {
            text = "Translate current phone screen"
            setOnClickListener {
                val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                val componentShort = "$packageName/.ScreenTranslationAccessibilityService"
                val componentFull = "$packageName/$packageName.ScreenTranslationAccessibilityService"
                if (!enabled.contains(componentShort, ignoreCase = true) && !enabled.contains(componentFull, ignoreCase = true)) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Enable LiveSub screen translation")
                        .setMessage("Android Accessibility access is required to read visible text after you press Translate current phone screen. LiveSub reads the current screen only on your request and uses on-device translation. Enable LiveSub in Accessibility settings, then return here.")
                        .setPositiveButton("Open settings") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    sendBroadcast(Intent(ScreenTranslationAccessibilityService.ACTION_TRANSLATE_SCREEN).setPackage(packageName))
                    status.text = "Reading and translating the current screen…"
                }
            }
        }
        val startMic = Button(this).apply {
            text = "Start using microphone"
            setOnClickListener { startMicrophoneMode() }
        }
        val startPlayback = Button(this).apply {
            text = "Translate audio from video apps"
            setOnClickListener { requestPlaybackCapture() }
        }
        val stop = Button(this).apply {
            text = "Stop"
            setOnClickListener {
                stopService(Intent(this@MainActivity, SubtitleOverlayService::class.java))
                status.text = "Stopped"
            }
        }
        status = text("Status: Ready", 14f, 0xFF8FE3B0.toInt())
        listOf(allow, server, testServer, serverStatus!!, modelButton, modelProgress, modelStatus, updateStatus, checkUpdates, installUpdateButton, textInput, translateText, choosePhoto, translationOutput, screenTranslate, startMic, startPlayback, stop, status).forEach {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin=dp(8) })
        }
        root.addView(text("Video-app audio mode needs Android 13 or newer and your approval of the screen/audio capture prompt. Some apps block capture, so it may not work with every video.", 13f, 0xFFD5DEEA.toInt()))
        root.addView(text("Microphone mode listens through the phone microphone. Video-app mode uses Android playback capture where allowed. Video audio mode sends audio chunks to your configured online AI server. Some apps block playback capture, so audio may not be available from every app.", 12f, 0xFFFFD18A.toInt()))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun checkForAppUpdates() {
        updateStatus.text = "Checking LiveSub releases…"
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("https://api.github.com/repos/Kavishka247/livesub-android/releases?per_page=30").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "LiveSub-Android")
                }
                if (connection.responseCode !in 200..299) error("GitHub returned HTTP ${connection.responseCode}")
                val releases = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
                if (releases.length() == 0) error("No published LiveSub update is available yet.")
                var selectedRelease: org.json.JSONObject? = null
                var remoteCode = -1L
                for (i in 0 until releases.length()) {
                    val candidate = releases.getJSONObject(i)
                    val candidateCode = candidate.optString("tag_name").removePrefix("build-").toLongOrNull() ?: continue
                    if (candidateCode > remoteCode) {
                        remoteCode = candidateCode
                        selectedRelease = candidate
                    }
                }
                val release = selectedRelease ?: error("No valid LiveSub app release was found.")
                val tag = release.optString("tag_name")
                @Suppress("DEPRECATION")
                val currentInfo = packageManager.getPackageInfo(packageName, 0)
                val currentCode = if (Build.VERSION.SDK_INT >= 28) currentInfo.longVersionCode else currentInfo.versionCode.toLong()
                val assets = release.optJSONArray("assets") ?: JSONArray()
                var apkUrl: String? = null
                var apkSize = 0L
                var apkDigest: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        apkSize = asset.optLong("size", 0L)
                        apkDigest = asset.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 }
                        break
                    }
                }
                if (remoteCode <= currentCode) {
                    runOnUiThread { updateStatus.text = "LiveSub is up to date (version code $currentCode)." }
                } else if (apkUrl.isNullOrBlank()) {
                    error("A newer version was found, but its APK is not attached.")
                } else {
                    val sizeText = if (apkSize > 0L) " (~${apkSize / (1024 * 1024)} MB)" else ""
                    runOnUiThread {
                        AlertDialog.Builder(this)
                            .setTitle("LiveSub update available")
                            .setMessage("Version ${release.optString("name", tag)} is available$sizeText. Download it now? Your downloaded AI model is stored separately from the APK and is retained during a normal in-place update.")
                            .setPositiveButton("Download") { _, _ -> downloadAppUpdate(apkUrl!!, "LiveSub-$tag.apk", apkDigest) }
                            .setNegativeButton("Later", null)
                            .show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { updateStatus.text = "Update check failed: ${e.message ?: "Check your internet connection"}" }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun downloadAppUpdate(downloadUrl: String, fileName: String, expectedSha256: String?) {
        installUpdateButton.isEnabled = false
        updateStatus.text = "Downloading app update…"
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 120000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "LiveSub-Android")
                }
                if (connection.responseCode !in 200..299) error("APK download failed (HTTP ${connection.responseCode})")
                val total = connection.contentLengthLong
                val folder = File(cacheDir, "updates").apply { mkdirs() }
                val outputFile = File(folder, fileName)
                connection.inputStream.use { input ->
                    outputFile.outputStream().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var received = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            received += count
                            val percent = if (total > 0L) (received * 100L / total).toInt() else -1
                            runOnUiThread {
                                updateStatus.text = if (percent >= 0) "Downloading app update: $percent%  •  ${received / (1024 * 1024)} MB" else "Downloaded ${received / (1024 * 1024)} MB…"
                            }
                        }
                        output.flush()
                    }
                }
                check(outputFile.length() > 1024L * 1024L) { "Downloaded APK is too small or incomplete." }
                if (!expectedSha256.isNullOrBlank()) {
                    val digest = MessageDigest.getInstance("SHA-256")
                    outputFile.inputStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                        }
                    }
                    val actual = digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                    check(actual.equals(expectedSha256, ignoreCase = true)) { "APK integrity check failed. Please download it again." }
                }
                downloadedUpdateFile = outputFile
                runOnUiThread {
                    updateStatus.text = "Update downloaded. Tap Install downloaded update."
                    installUpdateButton.visibility = android.view.View.VISIBLE
                    installUpdateButton.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread { updateStatus.text = "Update download failed: ${e.message ?: "Try again"}" }
            } finally {
                connection?.disconnect()
                runOnUiThread { installUpdateButton.isEnabled = true }
            }
        }.start()
    }

    private fun installDownloadedUpdate() {
        val apk = downloadedUpdateFile
        if (apk == null || !apk.exists()) {
            updateStatus.text = "Download an update first."
            installUpdateButton.visibility = android.view.View.GONE
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("Allow LiveSub updates")
                .setMessage("Android requires permission to install updates downloaded by LiveSub. Allow installs for LiveSub, then tap Install downloaded update again.")
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            updateStatus.text = "Could not open Android installer: ${e.message}"
        }
    }

    private fun translateText(rawText: String) {
        val value = rawText.trim()
        if (value.isEmpty()) {
            status.text = "Enter text or extract text from a photo first."
            return
        }
        val targetCode = TranslateLanguage.fromLanguageTag(langs[target.selectedItemPosition].second.substringBefore("-"))
        if (targetCode == null) {
            status.text = "The selected target language is not supported by on-device text translation."
            return
        }
        translationOutput.text = "Detecting language and preparing translation model…"
        val sourceTag = sourceOptions[source.selectedItemPosition].second
        val identify = { detectedTag: String ->
            val sourceCode = TranslateLanguage.fromLanguageTag(detectedTag.substringBefore("-"))
            if (sourceCode == null) {
                runOnUiThread { translationOutput.text = "This source language is not supported by the on-device translation model." }
            } else if (sourceCode == targetCode) {
                runOnUiThread { translationOutput.text = value }
            } else {
                val translator = Translation.getClient(
                    TranslatorOptions.Builder().setSourceLanguage(sourceCode).setTargetLanguage(targetCode).build()
                )
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                    .addOnSuccessListener {
                        translator.translate(value)
                            .addOnSuccessListener { result ->
                                runOnUiThread { translationOutput.text = result }
                                translator.close()
                            }
                            .addOnFailureListener { error ->
                                runOnUiThread { translationOutput.text = "Translation failed: ${error.message}" }
                                translator.close()
                            }
                    }
                    .addOnFailureListener { error ->
                        runOnUiThread { translationOutput.text = "Language model download failed: ${error.message}" }
                        translator.close()
                    }
            }
        }
        if (sourceTag == "auto") {
            LanguageIdentification.getClient().identifyLanguage(value)
                .addOnSuccessListener { code ->
                    if (code == "und") runOnUiThread { translationOutput.text = "Could not detect the source language. Select it manually." }
                    else identify(code)
                }
                .addOnFailureListener { error -> runOnUiThread { translationOutput.text = "Language detection failed: ${error.message}" } }
        } else identify(sourceTag)
    }

    private fun recognizePhoto(uri: Uri) {
        status.text = "Reading text from photo…"
        try {
            val image = InputImage.fromFilePath(this, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    recognizer.close()
                    val extracted = result.text.trim()
                    if (extracted.isEmpty()) {
                        status.text = "No readable text found in this photo."
                    } else {
                        textInput.setText(extracted)
                        status.text = "Photo text extracted. Translating…"
                        translateText(extracted)
                    }
                }
                .addOnFailureListener { error ->
                    recognizer.close()
                    status.text = "Photo text recognition failed: ${error.message}"
                }
        } catch (error: Exception) {
            status.text = "Could not open photo: ${error.message}"
        }
    }

    private fun downloadStreamingModel() {
        val locale = sourceOptions[source.selectedItemPosition].second
        if (!StreamingMultilingualAsr.supports(locale)) {
            modelStatus.text = "This language is not supported by the downloaded streaming model."
            return
        }
        modelButton.isEnabled = false
        modelProgress.progress = 0
        modelStatus.text = "Preparing the streaming model…"
        Thread {
            val asr = StreamingMultilingualAsr(this, locale)
            try {
                asr.prepare(
                    onStatus = { message -> runOnUiThread { modelStatus.text = message } },
                    onProgress = { downloaded, total ->
                        val percent = if (total <= 0L) 0 else ((downloaded * 100L) / total).toInt()
                        val downloadedMb = downloaded / (1024L * 1024L)
                        val totalMb = total / (1024L * 1024L)
                        runOnUiThread {
                            modelProgress.progress = percent.coerceIn(0, 100)
                            modelStatus.text = "AI model download: $percent%  •  $downloadedMb / $totalMb MB"
                        }
                    }
                )
                runOnUiThread {
                    modelProgress.progress = 100
                    modelStatus.text = "Streaming AI model ready. It stays on this phone during normal app updates."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    modelStatus.text = "Model setup failed: ${e.message ?: "Check internet and storage"}"
                }
            } finally {
                asr.close()
                runOnUiThread { modelButton.isEnabled = true }
            }
        }.start()
    }

    private fun ensurePermissionsAndOverlay(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
            status.text = "Allow microphone/audio permission, then try again."
            return false
        }
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Allow floating window permission first."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return false
        }
        return true
    }

    private fun selectedServiceIntent(action: String) = Intent(this, SubtitleOverlayService::class.java).apply {
        this.action = action
        putExtra(SubtitleOverlayService.EXTRA_SOURCE, sourceOptions[source.selectedItemPosition].second)
        putExtra(SubtitleOverlayService.EXTRA_TARGET, langs[target.selectedItemPosition].second)
        putExtra(SubtitleOverlayService.EXTRA_ALLOW_ONLINE_TRANSLATION, onlineTranslationAllowed)
    }

    private fun configureServer() {
        val field = EditText(this).apply {
            setSingleLine(true)
            hint = "https://your-private-server.example"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(settings.getString("translation_endpoint", "").orEmpty().let { saved -> if (saved.isBlank() || saved.contains("livesub-translation.vercel.app") || saved.contains("livesub-translation.kavishkaakalanka274.workers.dev")) BuildConfig.LIVESUB_API_URL else saved })
        }
        val keyField = EditText(this).apply {
            setSingleLine(true)
            hint = "Private server API key"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(settings.getString("translation_api_key", ""))
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(field)
            addView(keyField)
        }
        AlertDialog.Builder(this)
            .setTitle("LiveSub AI server")
            .setMessage("Enter the secured HTTPS server address and its private API key. The key is saved on this phone only. Never share it in chat or publish it.")
            .setView(fields)
            .setPositiveButton("Save") { _, _ ->
                val value = field.text.toString().trim().trimEnd('/')
                val key = keyField.text.toString().trim()
                val secure = value.startsWith("https://")
                if (value.isEmpty() || secure) {
                    settings.edit()
                        .putString("translation_endpoint", value)
                        .putString("translation_api_key", key)
                        .apply()
                    serverStatus?.text = "AI server: " + if (value.isEmpty()) "Not connected" else "Address saved"
                    status.text = "AI server settings saved. The server must be running and reachable."
                } else {
                    status.text = "Use a secured HTTPS server address."
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // Online translation sends recognized subtitle text to the configured server.
    // The user must explicitly consent before starting an online translation session.
    private fun confirmOnlineTranslation(onContinue: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("Allow online AI translation?")
            .setMessage("Video audio will be sent in short chunks over HTTPS to your configured LiveSub server for speech recognition and translation. Do not use this with private or sensitive conversations.")
            .setPositiveButton("Allow and continue") { _, _ ->
                onlineTranslationAllowed = true
                onContinue()
            }
            .setNegativeButton("Cancel") { _, _ ->
                onlineTranslationAllowed = false
                status.text = "Online translation was not enabled."
            }
            .show()
    }

    private fun startMicrophoneMode() {
        if (!ensurePermissionsAndOverlay()) return
        confirmOnlineTranslation {
            val i = selectedServiceIntent(SubtitleOverlayService.ACTION_START)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            status.text = "Starting microphone subtitles…"
        }
    }

    private fun requestPlaybackCapture() {
        if (Build.VERSION.SDK_INT < 33) {
            status.text = "Video-app audio recognition requires Android 13 or newer. Use microphone mode on this Android version."
            return
        }
        if (Build.VERSION.SDK_INT < 29) {
            status.text = "Android playback capture is not supported on this Android version."
            return
        }
        if (!ensurePermissionsAndOverlay()) return
        confirmOnlineTranslation {
            val manager = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_PLAYBACK_CAPTURE)
            status.text = "Approve the Android screen/audio capture prompt to continue."
        }
    }

    @Deprecated("Android activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PHOTO) {
            if (resultCode == RESULT_OK && data?.data != null) recognizePhoto(data.data!!)
            return
        }
        if (requestCode != REQUEST_PLAYBACK_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            status.text = "Audio capture was not approved."
            return
        }
        val i = selectedServiceIntent(SubtitleOverlayService.ACTION_START_PLAYBACK).apply {
            putExtra(SubtitleOverlayService.EXTRA_PROJECTION_RESULT, resultCode)
            putExtra(SubtitleOverlayService.EXTRA_PROJECTION_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        status.text = "Starting video-app audio capture…"
    }

    companion object {
        private const val REQUEST_PLAYBACK_CAPTURE = 12
        private const val REQUEST_PHOTO = 13
    }
}
