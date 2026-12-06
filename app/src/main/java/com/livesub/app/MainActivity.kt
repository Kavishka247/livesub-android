package com.livesub.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.core.app.ActivityCompat

class MainActivity : Activity() {
    private val langs = listOf(
        "English" to "en-US", "Sinhala" to "si-LK", "Tamil" to "ta-IN",
        "Hindi" to "hi-IN", "Spanish" to "es-ES", "French" to "fr-FR",
        "German" to "de-DE", "Japanese" to "ja-JP", "Korean" to "ko-KR",
        "Arabic" to "ar-SA", "Chinese" to "zh-CN", "Portuguese" to "pt-PT",
        "Russian" to "ru-RU", "Italian" to "it-IT", "Bengali" to "bn-BD"
    )
    private lateinit var source: Spinner
    private lateinit var target: Spinner
    private lateinit var status: TextView
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 10)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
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
        root.addView(text("Translate into", 14f))
        target = Spinner(this)
        root.addView(target)
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, langs.map { it.first })
        source.adapter = adapter
        target.adapter = adapter
        source.setSelection(0)
        target.setSelection(1)

        val allow = Button(this).apply {
            text = "Allow floating window"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity))
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                else status.text = "Floating window permission is ready."
            }
        }
        val start = Button(this).apply {
            text = "Start live subtitles"
            setOnClickListener { startLive() }
        }
        val stop = Button(this).apply {
            text = "Stop"
            setOnClickListener { stopService(Intent(this@MainActivity, SubtitleOverlayService::class.java)); status.text="Stopped" }
        }
        status = text("Status: Ready", 14f, 0xFF8FE3B0.toInt())
        listOf(allow, start, stop, status).forEach {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin=dp(8) })
        }
        root.addView(text("How to use: choose the spoken and target languages, allow the floating window, then tap Start. Keep the phone near the sound source. Switch to a video app; subtitles appear in a floating bar.", 13f, 0xFFD5DEEA.toInt()))
        root.addView(text("Limitations: this version listens through the phone microphone, not directly from another app's internal audio. Results depend on Android speech recognition availability and the selected language. Some apps or device settings may prevent background microphone use.", 12f, 0xFFFFD18A.toInt()))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun startLive() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 10)
            status.text = "Allow microphone permission, then tap Start again."
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Allow floating window permission first."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val i = Intent(this, SubtitleOverlayService::class.java).apply {
            action = SubtitleOverlayService.ACTION_START
            putExtra(SubtitleOverlayService.EXTRA_SOURCE, langs[source.selectedItemPosition].second)
            putExtra(SubtitleOverlayService.EXTRA_TARGET, langs[target.selectedItemPosition].second)
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        status.text = "Starting microphone and floating subtitles…"
    }
}