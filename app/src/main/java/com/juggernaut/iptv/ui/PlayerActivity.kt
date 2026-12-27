package com.juggernaut.iptv.ui

import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadControl
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.os.Handler
import android.os.Looper

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var mediaItem: MediaItem
    private val handler = Handler(Looper.getMainLooper())
    private var retryCount = 0
    private val maxRetries = 10
    private val retryDelayMs = 2000L

    private fun applyFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyFullscreen()

        val streamUrl = intent.getStringExtra("STREAM_URL").orEmpty()
        val title = intent.getStringExtra("TITLE").orEmpty()

        playerView = PlayerView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            useController = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        setContentView(playerView)

        if (streamUrl.isNotBlank()) {
            mediaItem = MediaItem.fromUri(streamUrl)
        } else {
            finish()
            return
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("IPTVSmarters/1.0")
            .setConnectTimeoutMs(30000)
            .setReadTimeoutMs(30000)
            .setAllowCrossProtocolRedirects(true)

        // Live-friendly buffer settings (min/max buffer, playback buffer, rebuffer buffer)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2000, 12000, 1500, 2500)
            .build()

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setLoadControl(loadControl)
            .build()

        player = exo
        playerView.player = exo

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        retryCount = 0 // reset on success
                    }
                    Player.STATE_ENDED -> {
                        // Stream ended unexpectedly -> reconnect
                        reconnect()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                super.onPlayerError(error)
                reconnect()
            }
        })

        exo.setMediaItem(mediaItem)
        exo.prepare()
        exo.playWhenReady = true

        if (title.isNotBlank()) {
            supportActionBar?.title = title
        }
    }

    private fun reconnect() {
        if (retryCount >= maxRetries) return
        retryCount++
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            player?.let { exo ->
                exo.stop()
                exo.setMediaItem(mediaItem)
                exo.prepare()
                exo.playWhenReady = true
            }
        }, retryDelayMs)
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}
