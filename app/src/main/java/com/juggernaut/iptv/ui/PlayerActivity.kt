package com.juggernaut.iptv.ui

import android.os.Bundle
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val primaryUrl = intent.getStringExtra("STREAM_URL").orEmpty()
        val fallbacks = intent.getStringArrayListExtra("FALLBACKS").orEmpty()
        val rawTitle = intent.getStringExtra("TITLE") ?: "Live Stream"

        // Strip any old branding defensively
        channelTitle = rawTitle
            .replace("JUGGERNAUT • ", "", ignoreCase = true)
            .replace("JUGGERNAUT", "", ignoreCase = true)
            .trim()
            .ifBlank { "Live Stream" }

        streamQueue.add(primaryUrl)
        streamQueue.addAll(fallbacks)

        binding.tvOverlayInfo.text = channelTitle
        startPlayback()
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
                        binding.tvOverlayInfo.text = "Switching to backup feed #${currentIndex + 1}..."
                        startPlayback()
                    } else {
                        binding.tvOverlayInfo.text = "Reconnecting $channelTitle..."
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
