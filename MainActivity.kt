package com.livesub.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(0xFF0B1425.toInt())
        }
        val title = TextView(this).apply {
            text = "LiveSub"
            textSize = 30f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "REAL-TIME VIDEO TRANSLATOR\n\nOverlay preview — version 0.2"
            textSize = 15f
            setTextColor(0xFFB8D4F5.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(28))
        }
        val permission = Button(this).apply {
            text = "1. Allow display over other apps"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName"))
                    startActivity(intent)
                }
            }
        }
        val start = Button(this).apply {
            text = "2. Start floating subtitle preview"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    val service = Intent(this@MainActivity, SubtitleOverlayService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
                } else {
                    permission.performClick()
                }
            }
        }
        val stop = Button(this).apply {
            text = "Stop floating preview"
            setOnClickListener { stopService(Intent(this@MainActivity, SubtitleOverlayService::class.java)) }
        }
        val note = TextView(this).apply {
            text = "\nThis build demonstrates the floating overlay only. It does not yet listen to or translate video audio."
            textSize = 13f
            setTextColor(0xFFFFD58A.toInt())
            gravity = Gravity.CENTER
        }
        listOf(title, subtitle, permission, start, stop, note).forEach { view ->
            root.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })
        }
        setContentView(root)
    }
}
