package com.livesub.app

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.TextView
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the repository's newest build-N release and downloads its APK.
 * App data (including saved settings and downloaded ML Kit models) is not cleared
 * by a normal Android package update.
 */
class AppUpdateManager(private val activity: Activity) {
    private val handler = Handler(Looper.getMainLooper())
    private val downloads = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun checkAndDownload(onStatus: (String) -> Unit) {
        onStatus("Checking for LiveSub updates…")
        Thread {
            try {
                val connection = URL("https://api.github.com/repos/Kavishka247/livesub-android/releases?per_page=1")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "LiveSub-Android-Updater")
                val json = try {
                    if (connection.responseCode !in 200..299) error("GitHub update check failed (HTTP ${connection.responseCode})")
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
                val releases = JSONArray(json)
                if (releases.length() == 0) error("No LiveSub release is available yet.")
                val release = releases.getJSONObject(0)
                val tag = release.optString("tag_name")
                val latestBuild = Regex("^build-(\\d+)$").matchEntire(tag)?.groupValues?.get(1)?.toLongOrNull()
                    ?: error("The latest LiveSub release has an unsupported version tag.")
                if (latestBuild <= BuildConfig.LIVESUB_BUILD_NUMBER.toLong()) {
                    handler.post { onStatus("LiveSub is up to date (build ${BuildConfig.LIVESUB_BUILD_NUMBER}).") }
                    return@Thread
                }
                val assets = release.optJSONArray("assets") ?: error("The update release has no APK asset.")
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
                val downloadUrl = apkUrl ?: error("The latest release does not contain an APK.")
                handler.post {
                    if (!activity.packageManager.canRequestPackageInstalls()) {
                        onStatus("Allow LiveSub to install updates, then tap Check for Updates again.")
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")))
                        return@post
                    }
                    onStatus("Update build $latestBuild found. Starting APK download…")
                    val request = DownloadManager.Request(Uri.parse(downloadUrl))
                        .setTitle("LiveSub update")
                        .setDescription("Downloading LiveSub build $latestBuild")
                        .setMimeType("application/vnd.android.package-archive")
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, "livesub-update.apk")
                    val id = downloads.enqueue(request)
                    monitorDownload(id, latestBuild, onStatus)
                }
            } catch (error: Exception) {
                handler.post { onStatus("Update check failed: ${error.message ?: "Please try again."}") }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun monitorDownload(id: Long, build: Long, onStatus: (String) -> Unit) {
        val poll = object : Runnable {
            override fun run() {
                val query = DownloadManager.Query().setFilterById(id)
                downloads.query(query).use { cursor ->
                    if (!cursor.moveToFirst()) {
                        onStatus("Could not find the update download.")
                        return
                    }
                    val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    when (status) {
                        DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED -> {
                            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            val soFar = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                            val percent = if (total > 0) (soFar * 100 / total).toInt() else 0
                            onStatus("Downloading LiveSub update: $percent%")
                            handler.postDelayed(this, 500)
                        }
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            val uri = downloads.getUriForDownloadedFile(id)
                            if (uri == null) {
                                onStatus("Download finished, but Android could not open the APK.")
                            } else {
                                onStatus("Download complete. Opening Android installer…")
                                val install = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "application/vnd.android.package-archive")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                activity.startActivity(install)
                            }
                        }
                        DownloadManager.STATUS_FAILED -> {
                            val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                            onStatus("APK download failed (code $reason). Please try again.")
                        }
                    }
                }
            }
        }
        handler.post(poll)
    }
}
