package com.livesub.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.*
 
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
        val blueTheme = settings.getString("app_theme", "black") == "blue"
        val bg = if (blueTheme) 0xFF071B35.toInt() else 0xFF090D16.toInt()
        val surface = if (blueTheme) 0xFF102B4C.toInt() else 0xFF171F2D.toInt()
        val accent = 0xFF278BFF.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
            setBackgroundColor(bg)
        }
        fun text(s: String, size: Float, color: Int = 0xFFFFFFFF.toInt(), bold: Boolean = false) =
            TextView(this).apply {
                text = s; textSize = size; setTextColor(color)
                if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dp(7), 0, dp(7))
            }
        fun section(title: String) {
            root.addView(text(title, 15f, 0xFF75B7FF.toInt(), true))
        }
        fun styledButton(label: String, action: () -> Unit, primary: Boolean = false): Button {
            return Button(this).apply {
                text = label
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (primary) accent else surface)
                    setStroke(dp(1), if (primary) accent else 0xFF315477.toInt())
                }
                setPadding(dp(12), dp(8), dp(12), dp(8))
                minHeight = dp(52)
                setOnClickListener { action() }
            }
        }
        root.addView(text("LiveSub", 32f, 0xFFFFFFFF.toInt(), true))
        root.addView(text("LIVE TRANSLATION • FLOATING SUBTITLES", 12f, 0xFF9DB6D1.toInt(), true))
        root.addView(styledButton(
            "Theme: " + if (blueTheme) "Ocean Blue" else "Midnight Black  •  Change",
            {
                settings.edit().putString("app_theme", if (blueTheme) "black" else "blue").apply()
                buildScreen()
            }
        ))
        section("LANGUAGE SETTINGS")
        root.addView(text("Spoken language", 14f, 0xFFE4EDF8.toInt(), true))
        source = Spinner(this)
        source.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sourceOptions.map { it.first })
        root.addView(source)
        val savedSource = settings.getString("source_locale", "auto")
        source.setSelection(sourceOptions.indexOfFirst { it.second == savedSource }.coerceAtLeast(0))
        source.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                settings.edit().putString("source_locale", sourceOptions[position].second).apply()
            }
        }
        root.addView(text("Translate into", 14f, 0xFFE4EDF8.toInt(), true))
        target = Spinner(this)
        target.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, langs.map { it.first })
        root.addView(target)
        target.setSelection(langs.indexOfFirst { it.second == settings.getString("target_locale", "si-LK") }.coerceAtLeast(0))
        target.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                settings.edit().putString("target_locale", langs[position].second).apply()
            }
        }
        section("TEXT & PHOTO TRANSLATION")
        root.addView(styledButton("TEXT TRANSLATION  →", {
            startActivity(Intent(this@MainActivity, TextTranslationActivity::class.java))
        }, true), LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        root.addView(styledButton("PHOTO / SCREENSHOT TRANSLATION  →", {
            startActivity(Intent(this@MainActivity, TextTranslationActivity::class.java))
        }), LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        section("LIVE AUDIO & VIDEO")
        val allow = styledButton("Allow floating window", {
            if (!Settings.canDrawOverlays(this@MainActivity))
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            else status.text = "Floating window permission is ready."
        })
        val startMic = styledButton("Start microphone subtitles", { startMicrophoneMode() }, true)
        val startPlayback = styledButton("Translate audio from video apps", { requestPlaybackCapture() })
        val stop = styledButton("STOP LIVE TRANSLATION", {
            stopService(Intent(this@MainActivity, SubtitleOverlayService::class.java))
            status.text = "Stopped"
        })
        listOf(allow, startMic, startPlayback, stop).forEach {
            root.addView(it, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        section("ADVANCED")
        root.addView(styledButton("ADVANCED SETTINGS  ⚙", { showAdvancedSettings() }))
        serverStatus = text("AI server: " + if (settings.getString("translation_endpoint", "").isNullOrBlank()) "Not connected" else "Address saved", 13f, 0xFFFFD18A.toInt(), true)
        root.addView(serverStatus!!)
        status = text("Status: Ready", 14f, 0xFF8FE3B0.toInt(), true)
        root.addView(status)
        root.addView(text("Video-app audio mode requires Android capture approval. Some apps may block audio capture. Text/photo translation is a separate feature.", 12f, 0xFFAFC2D8.toInt()))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun showAdvancedSettings() {
        val choices = arrayOf("Configure AI server", "Test AI server connection", "Allow floating-window permission")
        AlertDialog.Builder(this)
            .setTitle("LiveSub Advanced")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> configureServer()
                    1 -> {
                        val endpoint = settings.getString("translation_endpoint", BuildConfig.LIVESUB_API_URL)?.trim().orEmpty()
                        if (endpoint.isBlank()) status.text = "Add an AI server address first."
                        else {
                            status.text = "Checking AI server and model readiness…"
                            SelfHostedTranslationClient.checkHealth(endpoint, settings.getString("translation_api_key", "").orEmpty()) { result ->
                                runOnUiThread {
                                    result.onSuccess { status.text = it }
                                        .onFailure { status.text = "AI server check failed: ${it.message ?: "Not reachable"}" }
                                }
                            }
                        }
                    }
                    2 -> if (!Settings.canDrawOverlays(this))
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    else status.text = "Floating window permission is ready."
                }
            }
            .setNegativeButton("Close", null)
            .show()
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
    }
}
