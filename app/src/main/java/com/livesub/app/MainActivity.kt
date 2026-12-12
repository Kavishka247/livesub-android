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
        "Norwegian" to "nb-NO", "Greek" to "el-GR", "Hebrew" to "he-IL",
        "Czech" to "cs-CZ", "Romanian" to "ro-RO", "Hungarian" to "hu-HU",
        "Bulgarian" to "bg-BG", "Croatian" to "hr-HR", "Serbian" to "sr-RS",
        "Slovak" to "sk-SK", "Marathi" to "mr-IN", "Gujarati" to "gu-IN",
        "Kannada" to "kn-IN", "Telugu" to "te-IN", "Persian" to "fa-IR"
    )
    private lateinit var target: Spinner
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(0xFF101827.toInt())
        }
        fun text(s: String, size: Float, color: Int = 0xFFFFFFFF.toInt()) =
            TextView(this).apply { text=s; textSize=size; setTextColor(color); setPadding(0, dp(8), 0, dp(8)) }
        root.addView(text("LiveSub", 30f))
        root.addView(text("Floating live subtitles & translation", 15f, 0xFFB8C7DC.toInt()))
        root.addView(text("Spoken language: Automatic detection", 14f, 0xFF8FE3B0.toInt()))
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
                    SelfHostedTranslationClient.checkHealth(endpoint) { result ->
                        runOnUiThread {
                            result.onSuccess { status.text = it }
                                .onFailure { status.text = "AI server check failed: ${it.message ?: "Not reachable"}" }
                        }
                    }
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
        listOf(allow, server, testServer, serverStatus!!, startMic, startPlayback, stop, status).forEach {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin=dp(8) })
        }
        root.addView(text("Video-app audio mode needs Android 13 or newer and your approval of the screen/audio capture prompt. Some apps block capture, so it may not work with every video.", 13f, 0xFFD5DEEA.toInt()))
        root.addView(text("Microphone mode listens through the phone microphone. Video-app mode uses Android playback capture where allowed. Speech recognition depends on the speech service installed on your phone; translation models may need downloading.", 12f, 0xFFFFD18A.toInt()))
        setContentView(ScrollView(this).apply { addView(root) })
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
        putExtra(SubtitleOverlayService.EXTRA_SOURCE, "auto")
        putExtra(SubtitleOverlayService.EXTRA_TARGET, langs[target.selectedItemPosition].second)
        putExtra(SubtitleOverlayService.EXTRA_ALLOW_ONLINE_TRANSLATION, onlineTranslationAllowed)
    }

    private fun configureServer() {
        val field = EditText(this).apply {
            setSingleLine(true)
            hint = "https://your-private-server.example"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(settings.getString("translation_endpoint", ""))
        }
        AlertDialog.Builder(this)
            .setTitle("LiveSub AI server address")
            .setMessage("Enter your own secured HTTPS server address. For a server running on this same phone, use http://127.0.0.1:PORT. Do not enter passwords or API keys here.")
            .setView(field)
            .setPositiveButton("Save") { _, _ ->
                val value = field.text.toString().trim().trimEnd('/')
                val local = value.startsWith("http://127.0.0.1:") || value.startsWith("http://localhost:")
                val secure = value.startsWith("https://")
                if (value.isEmpty() || local || secure) {
                    settings.edit().putString("translation_endpoint", value).apply()
                    serverStatus?.text = "AI server: " + if (value.isEmpty()) "Not connected" else "Address saved"
                    status.text = "AI server address saved. The server must be running and reachable."
                } else {
                    status.text = "Use HTTPS for remote servers, or localhost for a same-phone server."
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmOnlineTranslation(onContinue: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("Allow online translation?")
            .setMessage("If no LiveSub AI server is configured, LiveSub may use the basic free MyMemory translation service for unsupported offline language pairs. It has daily limits and is not film-quality. Recognized speech text is sent online. Continue?")
            .setPositiveButton("Allow") { _, _ -> onlineTranslationAllowed = true; onContinue() }
            .setNegativeButton("Offline only") { _, _ -> onlineTranslationAllowed = false; onContinue() }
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
