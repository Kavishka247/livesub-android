package com.livesub.app

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

class SubtitleOverlayService : Service() {
    private var manager: WindowManager? = null
    private var subtitle: TextView? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            subtitle?.text = intent?.getStringExtra("subtitle") ?: ""
        }
    }

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(WINDOW_SERVICE) as WindowManager
        subtitle = TextView(this).apply {
            text = "LiveSub — waiting for speech…"
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(0xDD101827.toInt())
            setPadding(24, 16, 24, 16)
            gravity = Gravity.CENTER
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = 100 }
        manager?.addView(subtitle, params)
        val filter = IntentFilter("com.livesub.UPDATE_SUBTITLE")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(receiver, filter)
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        subtitle?.let { try { manager?.removeView(it) } catch (_: Exception) {} }
        subtitle = null
        manager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
