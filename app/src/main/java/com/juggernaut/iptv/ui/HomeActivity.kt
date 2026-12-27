package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.ContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

class HomeActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var tvDate: TextView

    private var lastEpgRefreshMs: Long = 0L
    private val epgIntervalMs = 8 * 60 * 60 * 1000L
    private val prefsKeyLastEpg = "LAST_EPG_REFRESH_MS"

    private val epgTicker = object : Runnable {
        override fun run() {
            maybeAutoRefreshEpg()
            tvDate.postDelayed(this, 30 * 60 * 1000L)
        }
    }

    private fun applyFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        applyFullscreen()
        IptvRepository.init(applicationContext)
        prefs = PrefsManager(this)
        lastEpgRefreshMs = getSharedPreferences("juggernaut_prefs", MODE_PRIVATE)
            .getLong(prefsKeyLastEpg, 0L)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#07090D"))
            setPadding(dp(32), dp(20), dp(32), dp(16))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) }
        }

        val logo = TextView(this).apply {
            text = "Juggernaut Media Center"
            textSize = 28f
            setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD))
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        tvDate = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        header.addView(logo)
        header.addView(tvDate)
        root.addView(header)

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(14) }
        }
        row1.addView(makeCard("📺", "Live TV & Guide", "Channels + EPG", "#2563EB", "#3B82F6") {
            startActivity(Intent(this@HomeActivity, TvGuideActivity::class.java))
        })
        row1.addView(makeCard("🎬", "Movies", "VOD", "#DC2626", "#EF4444") {
            startActivity(Intent(this@HomeActivity, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.VOD.name))
        })
        row1.addView(makeCard("📼", "Series", "TV Series", "#7C3AED", "#8B5CF6") {
            startActivity(Intent(this@HomeActivity, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.SERIES.name))
        })
        grid.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        row2.addView(makeCard("🏆", "Sports", "NFL • NBA • UFC", "#0D9488", "#14B8A6") {
            startActivity(Intent(this@HomeActivity, SportsActivity::class.java))
        })
        row2.addView(makeCard("🔍", "Search", "Find", "#D97706", "#F59E0B") {
            startActivity(Intent(this@HomeActivity, TvGuideActivity::class.java).putExtra("OPEN_SEARCH", true))
        })
        row2.addView(makeCard("⚙", "Portals", "Playlists", "#475569", "#64748B") {
            startActivity(Intent(this@HomeActivity, PortalManagerActivity::class.java))
        })
        grid.addView(row2)

        root.addView(grid)

        setContentView(root)
        updateClock()
        maybeAutoRefreshEpg()
    }

    override fun onResume() {
        super.onResume()
        applyFullscreen()
        getSharedPreferences("juggernaut_prefs", MODE_PRIVATE)
            .edit().putString("last_screen", "home").apply()
        updateClock()
        maybeAutoRefreshEpg()
        tvDate.removeCallbacks(epgTicker)
        tvDate.post(epgTicker)
    }

    override fun onPause() {
        super.onPause()
        tvDate.removeCallbacks(epgTicker)
    }

    private fun maybeAutoRefreshEpg() {
        val now = System.currentTimeMillis()
        val elapsed = now - lastEpgRefreshMs
        if (lastEpgRefreshMs == 0L || elapsed >= epgIntervalMs) {
            refreshEpg()
        }
    }

    private fun refreshEpg() {
        val active = prefs.getSavedPortals().firstOrNull { it.id == prefs.getActivePortalId() }
            ?: prefs.getSavedPortals().firstOrNull()
            ?: return
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                IptvRepository.loadAllContent(active.toConfig())
            }
            if (res.isSuccess) {
                lastEpgRefreshMs = System.currentTimeMillis()
                getSharedPreferences("juggernaut_prefs", MODE_PRIVATE)
                    .edit().putLong(prefsKeyLastEpg, lastEpgRefreshMs).apply()
            }
        }
    }

    private fun makeCard(
        icon: String,
        title: String,
        subtitle: String,
        colorStart: String,
        colorEnd: String,
        onClick: () -> Unit
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply {
                rightMargin = dp(12)
            }
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                Color.parseColor(colorStart),
                Color.parseColor(colorEnd)
            )).apply {
                cornerRadius = dp(16).toFloat()
            }
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
        }

        card.addView(TextView(this).apply {
            text = icon
            textSize = 20f
            setPadding(0, 0, 0, dp(2))
        })
        card.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
        })

        card.setOnFocusChangeListener { _, f ->
            card.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(100).start()
        }

        return card
    }

    private fun updateClock() {
        val fmt = SimpleDateFormat("MM/dd/yyyy • h:mm a", Locale.US)
        tvDate.text = fmt.format(Date())
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
