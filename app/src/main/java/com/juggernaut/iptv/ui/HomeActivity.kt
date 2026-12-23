package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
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
    private lateinit var tvEpgStatus: TextView
    private lateinit var llFavourites: LinearLayout
    private lateinit var btnRefreshEpg: TextView

    private var lastEpgRefreshMs: Long = 0L
    private val epgIntervalMs = 8 * 60 * 60 * 1000L // 8 hours
    private val prefsKeyLastEpg = "LAST_EPG_REFRESH_MS"

    private val epgTicker = object : Runnable {
        override fun run() {
            maybeAutoRefreshEpg()
            tvDate.postDelayed(this, 30 * 60 * 1000L) // check every 30 min
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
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
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) }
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

        val epgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B1620"))
                setStroke(dp(1), Color.parseColor("#1E3A4C"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) }
        }

        tvEpgStatus = TextView(this).apply {
            text = "EPG: Built-in guide active"
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }

        btnRefreshEpg = TextView(this).apply {
            text = "↻ Refresh EPG"
            textSize = 13f
            setTextColor(Color.BLACK)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22D3EE"))
                cornerRadius = dp(10).toFloat()
            }
            isFocusable = true
            setOnClickListener { refreshEpg(manual = true) }
        }

        epgRow.addView(tvEpgStatus)
        epgRow.addView(btnRefreshEpg)
        root.addView(epgRow)

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) }
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        row1.addView(makeCard("📺", "Live TV & Guide", "Channels + EPG", "#2563EB", "#3B82F6") {
            startActivity(Intent(this@HomeActivity, TvGuideActivity::class.java))
        })
        row1.addView(makeCard("🎬", "Movies", "VOD", "#DC2626", "#EF4444") {
            startActivity(Intent(this@HomeActivity, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.VOD.name))
        })
        row1.addView(makeCard("📼", "Series", "Shows", "#7C3AED", "#8B5CF6") {
            startActivity(Intent(this@HomeActivity, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.SERIES.name))
        })
        grid.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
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

        root.addView(TextView(this).apply {
            text = "★ Favourites"
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(8))
        })

        llFavourites = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        val favScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        favScroll.addView(llFavourites)
        root.addView(favScroll)

        setContentView(root)
        updateClock()
        refreshFavourites()
        maybeAutoRefreshEpg()
    }

    override fun onResume() {
        super.onResume()
        updateClock()
        refreshFavourites()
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
            refreshEpg(manual = false)
        }
    }

    private fun refreshEpg(manual: Boolean) {
        val active = prefs.getSavedPortals().firstOrNull { it.id == prefs.getActivePortalId() }
            ?: prefs.getSavedPortals().firstOrNull()
        if (active == null) {
            tvEpgStatus.text = "EPG: No active playlist"
            return
        }

        if (tvEpgStatus.text.contains("Refreshing") || tvEpgStatus.text.contains("Auto-updating")) return

        tvEpgStatus.text = if (manual) "EPG: Refreshing..." else "EPG: Auto-updating..."

        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                // Do NOT clearAll() — keep current guide alive
                IptvRepository.loadAllContent(active.toConfig())
            }
            if (res.isSuccess && (IptvRepository.liveItems.isNotEmpty() || IptvRepository.rawLive.isNotEmpty())) {
                lastEpgRefreshMs = System.currentTimeMillis()
                getSharedPreferences("juggernaut_prefs", MODE_PRIVATE)
                    .edit().putLong(prefsKeyLastEpg, lastEpgRefreshMs).apply()
                tvEpgStatus.text = "EPG: Built-in guide active"
            } else {
                // Keep old EPG if refresh failed or returned empty
                tvEpgStatus.text = "EPG: Built-in guide active"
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
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(0, dp(96), 1f).apply {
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
            textSize = 22f
            setPadding(0, 0, 0, dp(4))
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

    private fun refreshFavourites() {
        llFavourites.removeAllViews()
        val favs = prefs.getFavourites()
        val allLive = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        val favItems = allLive.filter { favs.contains(it.streamUrl) }

        if (favItems.isEmpty()) {
            llFavourites.addView(TextView(this).apply {
                text = "Tap a channel and favourite to see it here"
                textSize = 14f
                setTextColor(Color.parseColor("#64748B"))
                setPadding(0, dp(8), 0, 0)
            })
            return
        }

        favItems.forEach { item ->
            val row = TextView(this).apply {
                text = "★  ${item.name}"
                textSize = 15f
                setTextColor(Color.WHITE)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                isFocusable = true
                setOnClickListener {
                    startActivity(Intent(this@HomeActivity, PlayerActivity::class.java).apply {
                        putExtra("STREAM_URL", item.streamUrl)
                        putExtra("TITLE", item.name)
                    })
                }
            }
            llFavourites.addView(row)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
