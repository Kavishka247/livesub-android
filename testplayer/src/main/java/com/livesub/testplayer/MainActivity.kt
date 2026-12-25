package com.livesub.testplayer

import android.app.Activity
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.util.Log
import android.widget.TextView

class MainActivity : Activity() {
    private var player: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val label = TextView(this).apply {
            text = "LiveSub real speech video test player"
            textSize = 20f
            setPadding(32, 48, 32, 32)
        }
        setContentView(label)
        val url = intent.getStringExtra("url")
            ?: "https://diffio.ai/media/press/remove-background-noise-from-outdoor-interview-video_editorial_30s.mp4?v=ea8d8aab33"
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setDataSource(url)
            setOnPreparedListener {
                Log.i("LiveSubTestPlayer", "Real human-speech video prepared; playback starting")
                it.start()
            }
            setOnCompletionListener {
                Log.i("LiveSubTestPlayer", "Test video playback completed")
            }
            setOnErrorListener { _, what, extra ->
                Log.e("LiveSubTestPlayer", "Video playback error what=$what extra=$extra")
                true
            }
            prepareAsync()
        }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
