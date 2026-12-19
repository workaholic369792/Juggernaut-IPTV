package com.juggernaut.iptv.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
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
    private var channelTitle = "Live Stream"

    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable {
        if (::binding.isInitialized) {
            binding.tvOverlayInfo.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val primaryUrl = intent.getStringExtra("STREAM_URL").orEmpty()
        val fallbacks = intent.getStringArrayListExtra("FALLBACKS").orEmpty()
        channelTitle = intent.getStringExtra("TITLE") ?: "Live Stream"

        streamQueue.add(primaryUrl)
        streamQueue.addAll(fallbacks)

        showOverlay(channelTitle, 4000L)
        startPlayback()
    }

    private fun showOverlay(text: String, durationMs: Long = 3500L) {
        binding.tvOverlayInfo.text = text
        binding.tvOverlayInfo.visibility = View.VISIBLE
        hideHandler.removeCallbacks(hideRunnable)
        hideHandler.postDelayed(hideRunnable, durationMs)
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
                        showOverlay("Switching to backup feed #${currentIndex + 1}...", 3500L)
                        startPlayback()
                    } else {
                        showOverlay("Reconnecting $channelTitle...", 3500L)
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
        hideHandler.removeCallbacks(hideRunnable)
        player?.release()
        player = null
    }
}
