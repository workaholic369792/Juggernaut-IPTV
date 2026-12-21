package com.juggernaut.iptv.ui

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.juggernaut.iptv.databinding.ActivityPlayerBinding

class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private var player: ExoPlayer? = null
    private val streamQueue = mutableListOf<String>()
    private var currentIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        enableFullScreen()

        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Permanently hide channel name overlay
        binding.tvOverlayInfo.visibility = View.GONE
        binding.tvOverlayInfo.text = ""

        val primaryUrl = intent.getStringExtra("STREAM_URL").orEmpty()
        val fallbacks = intent.getStringArrayListExtra("FALLBACKS").orEmpty()

        streamQueue.add(primaryUrl)
        streamQueue.addAll(fallbacks)

        startPlayback()
    }

    private fun enableFullScreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableFullScreen()
    }

    override fun onResume() {
        super.onResume()
        enableFullScreen()
    }

    private fun startPlayback() {
        val url = streamQueue.getOrNull(currentIndex) ?: return
        player?.release()

        player = ExoPlayer.Builder(this).build().also { exo ->
            binding.playerView.player = exo
            exo.setMediaItem(MediaItem.fromUri(url))
            exo.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (currentIndex + 1 < streamQueue.size) {
                        currentIndex++
                        startPlayback()
                    } else {
                        exo.prepare()
                        exo.playWhenReady = true
                    }
                }
            })
            exo.prepare()
            exo.playWhenReady = true
        }
    }

    override fun onStop() {
        super.onStop()
        player?.release()
        player = null
    }
}
