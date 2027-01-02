package com.livesub.app

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.WindowManager
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

class ScreenTranslationAccessibilityService : AccessibilityService() {
    private var receiverRegistered = false
    private var overlay: TextView? = null
    private var lastSource = ""
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_TRANSLATE_SCREEN) translateCurrentScreen()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val filter = IntentFilter(ACTION_TRANSLATE_SCREEN)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
        receiverRegistered = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun translateCurrentScreen() {
        val root = rootInActiveWindow ?: run {
            showOverlay("No readable screen text found. Open the screen you want to translate and try again.")
            return
        }
        val parts = LinkedHashSet<String>()
        collectText(root, parts, 0)
        val sourceText = parts.joinToString("\n").take(6000).trim()
        if (sourceText.isBlank()) {
            showOverlay("No readable text found on the current screen.")
            return
        }
        val prefs = getSharedPreferences("livesub_settings", MODE_PRIVATE)
        val targetTag = prefs.getString("target_locale", "si-LK") ?: "si-LK"
        val target = TranslateLanguage.fromLanguageTag(targetTag.substringBefore("-"))
        if (target == null) {
            showOverlay("Selected target language is not supported for on-device translation.")
            return
        }
        showOverlay("Reading screen text and preparing translation…")
        val sourceTag = prefs.getString("source_locale", "auto") ?: "auto"
        val detectAndTranslate: (String) -> Unit = { tag ->
            val source = TranslateLanguage.fromLanguageTag(tag.substringBefore("-"))
            if (source == null) {
                showOverlay("This screen's language is not supported by on-device translation.")
            } else if (source == target) {
                showOverlay(sourceText)
            } else {
                val translator = Translation.getClient(
                    TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()
                )
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                    .addOnSuccessListener {
                        translator.translate(sourceText)
                            .addOnSuccessListener { result ->
                                showOverlay(result)
                                translator.close()
                            }
                            .addOnFailureListener { error ->
                                showOverlay("Translation failed: ${error.message}")
                                translator.close()
                            }
                    }
                    .addOnFailureListener { error ->
                        showOverlay("Translation model download failed: ${error.message}")
                        translator.close()
                    }
            }
        }
        if (sourceTag == "auto") {
            LanguageIdentification.getClient().identifyLanguage(sourceText)
                .addOnSuccessListener { code ->
                    if (code == "und") showOverlay("Could not detect the screen language.")
                    else detectAndTranslate(code)
                }
                .addOnFailureListener { showOverlay("Language detection failed.") }
        } else detectAndTranslate(sourceTag)
    }

    private fun collectText(node: AccessibilityNodeInfo, result: MutableSet<String>, depth: Int) {
        if (depth > 18 || result.size >= 100 || !node.isVisibleToUser) return
        node.text?.toString()?.trim()?.takeIf { it.length > 1 }?.let { result.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.length > 1 }?.let { result.add(it) }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectText(child, result, depth + 1)
            child.recycle()
        }
    }

    private fun showOverlay(message: String) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = TextView(this).apply {
            text = message + "\n\nTap to close"
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xEE101827.toInt())
            setPadding(28, 22, 28, 22)
            maxLines = 18
            setOnClickListener { removeOverlay() }
        }
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = 36 }
        removeOverlay()
        overlay = view
        try { wm.addView(view, params) } catch (_: Exception) { overlay = null }
    }

    private fun removeOverlay() {
        val view = overlay ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } catch (_: Exception) {}
        overlay = null
    }

    override fun onDestroy() {
        if (receiverRegistered) try { unregisterReceiver(receiver) } catch (_: Exception) {}
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        const val ACTION_TRANSLATE_SCREEN = "com.livesub.app.TRANSLATE_CURRENT_SCREEN"
    }
}
