package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var root: LinearLayout
    private var player: ExoPlayer? = null
    private var playerView: PlayerView? = null
    private var playingTitle = ""
    private var firstFocus: View? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        val sv = ScrollView(this).apply {
            isFocusable = false; isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(root)
        }
        setContentView(sv)
        build()
    }

    override fun onResume() { super.onResume(); if (::root.isInitialized) build() }
    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }

    private fun build() {
        root.removeAllViews()
        firstFocus = null

        // Brand header + date compact on one row
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = "յׁׅυׁׅᧁׁᧁׁꫀׁׅܻꭈׁׅꪀׁׅɑׁׅ֮υׁׅtׁׅ  ꩇׁׅ݊ꫀׁׅܻժׁׅ݊ꪱׁׅɑׁׅ֮ ᝯׁꫀׁׅܻꪀׁׅtׁׅꫀׁׅܻꭈׁׅ"
            textSize = 18f; setTextColor(Color.parseColor("#22D3EE")); setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        headerRow.addView(TextView(this).apply {
            text = SimpleDateFormat("MM/dd/yyyy • h:mm a", Locale.US).format(Date())
            textSize = 12f; setTextColor(Color.parseColor("#94A3B8"))
        })
        root.addView(headerRow)

        // Compact EPG bar
        val epgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B3B4A")); setStroke(dp(1), Color.parseColor("#22D3EE")); cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }
        val epgTv = TextView(this).apply {
            text = "EPG: ${IptvRepository.epgStatusText}"; textSize = 11f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        epgRow.addView(epgTv)
        val epgBtnBg = GradientDrawable().apply { setColor(Color.parseColor("#22D3EE")); cornerRadius = dp(8).toFloat() }
        val epgBtn = TextView(this).apply {
            text = "🔄 Refresh EPG"; textSize = 11f; setTextColor(Color.BLACK); setTypeface(null, Typeface.BOLD)
            background = epgBtnBg; setPadding(dp(10), dp(4), dp(10), dp(4))
            tvFocus(this, epgBtnBg)
            setOnClickListener {
                val p = prefs.getPortal() ?: return@setOnClickListener
                epgTv.text = "EPG: Refreshing..."
                lifecycleScope.launch {
                    val (ok, msg) = withContext(Dispatchers.IO) { IptvRepository.reloadEpgOnly(p) }
                    epgTv.text = "EPG: $msg"
                    if (ok) build()
                }
            }
        }
        epgRow.addView(epgBtn)
        root.addView(epgRow)

        // Compact Hero / Last Watched / Inline player
        val last = prefs.getLastWatched()
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                Color.parseColor("#0F172A"), Color.parseColor("#1E1B4B")
            )).apply { cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.parseColor("#334155")) }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }
        if (player != null) {
            playerView = PlayerView(this).apply {
                player = this@HomeActivity.player
                layoutParams = LinearLayout.LayoutParams(dp(160), dp(90))
            }
            hero.addView(playerView)
            hero.addView(TextView(this).apply {
                text = "  NOW PLAYING • $playingTitle"; textSize = 12f; setTextColor(Color.parseColor("#22D3EE"))
            })
        } else {
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            val (nowS, nextS) = if (last != null) IptvRepository.getNowAndNext(last.epgChannelId, last.category, last.name) else "Ready" to ""
            textCol.addView(TextView(this).apply {
                text = last?.name ?: "No channel selected yet"; textSize = 15f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); maxLines = 1
            })
            textCol.addView(TextView(this).apply {
                text = if (last != null) "$nowS • $nextS" else "Live TV • ${IptvRepository.liveItems.size} channels"
                textSize = 11f; setTextColor(Color.parseColor("#94A3B8")); maxLines = 1
            })
            hero.addView(textCol)
            val btnKeepBg = GradientDrawable().apply { setColor(Color.parseColor("#22D3EE")); cornerRadius = dp(10).toFloat() }
            hero.addView(TextView(this).apply {
                text = "▶ Watch"; textSize = 12f; setTextColor(Color.BLACK); setTypeface(null, Typeface.BOLD)
                background = btnKeepBg; setPadding(dp(12), dp(6), dp(12), dp(6))
                tvFocus(this, btnKeepBg)
                setOnClickListener { if (last != null) playInline(last) else openBrowser(ContentType.LIVE) }
            })
        }
        root.addView(hero)

        // Compact 4-column x 2-row tiles to fit on one screen
        root.addView(tileRow(
            TileData("📺", "Live TV", "${IptvRepository.liveItems.size} ch", "#1D4ED8", "#3B82F6") { openBrowser(ContentType.LIVE) },
            TileData("🎬", "Movies", "VOD", "#DC2626", "#F97316") { openBrowser(ContentType.VOD) },
            TileData("📼", "Series", "Shows", "#7C3AED", "#A855F7") { openBrowser(ContentType.SERIES) },
            TileData("📅", "TV Guide", "EPG", "#059669", "#10B981") { startActivity(Intent(this, TvGuideActivity::class.java)) }
        ))
        root.addView(tileRow(
            TileData("🏆", "Sports", "NFL • NBA • UFC", "#0F766E", "#14B8A6") { startActivity(Intent(this, SportsActivity::class.java)) },
            TileData("⏺", "Record", "Saved", "#BE185D", "#EC4899") { startActivity(Intent(this, RecordingsActivity::class.java)) },
            TileData("🔍", "Search", "Find", "#D97706", "#F59E0B") { openBrowser(ContentType.LIVE) },
            TileData("⚙", "Portals", "Playlists", "#334155", "#475569") { startActivity(Intent(this, PortalManagerActivity::class.java)) }
        ))

        // Compact Favourites / Recent
        val favUrls = prefs.getFavourites()
        val favs = IptvRepository.liveItems.filter { favUrls.contains(it.streamUrl) }.take(6)
        root.addView(sectionTitle("★ Favourites"))
        root.addView(cardsRow(favs, "Tap a channel and favourite to see it here"))

        val recent = prefs.getRecentItems().take(6)
        root.addView(sectionTitle("🕒 Recently watched"))
        root.addView(cardsRow(recent, "Channels you open will appear here"))

        // Bottom nav
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(Color.parseColor("#0F172A")); cornerRadius = dp(18).toFloat() }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        }
        listOf("🏠 Home", "📺 Live", "🏆 Sports", "📅 Guide", "⚙ Portal").forEachIndexed { i, lbl ->
            val navBg = GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = dp(12).toFloat(); setStroke(0, Color.TRANSPARENT) }
            nav.addView(TextView(this).apply {
                text = lbl; textSize = 12f
                setTextColor(if (i == 0) Color.parseColor("#22D3EE") else Color.parseColor("#94A3B8"))
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = navBg; tvFocus(this, navBg)
                setOnClickListener {
                    when (i) {
                        1 -> openBrowser(ContentType.LIVE)
                        2 -> startActivity(Intent(this@HomeActivity, SportsActivity::class.java))
                        3 -> startActivity(Intent(this@HomeActivity, TvGuideActivity::class.java))
                        4 -> startActivity(Intent(this@HomeActivity, PortalManagerActivity::class.java))
                    }
                }
            })
        }
        root.addView(nav)

        root.post { firstFocus?.requestFocus() }
    }

    private fun tvFocus(v: View, bg: GradientDrawable) {
        v.isFocusable = true; v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, hasFocus ->
            bg.setStroke(dp(if (hasFocus) 4 else 1), if (hasFocus) Color.WHITE else Color.parseColor("#334155"))
            view.animate().scaleX(if (hasFocus) 1.04f else 1f).scaleY(if (hasFocus) 1.04f else 1f).setDuration(90).start()
            view.alpha = if (hasFocus) 1f else 0.88f
        }
    }

    private fun sectionTitle(t: String) = TextView(this).apply {
        text = t; textSize = 14f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); setPadding(0, dp(10), 0, dp(4))
    }

    private fun playInline(item: MediaItemModel) {
        if (player == null) player = ExoPlayer.Builder(this).build()
        player?.apply { setMediaItem(MediaItem.fromUri(item.streamUrl)); prepare(); playWhenReady = true }
        playingTitle = item.name; prefs.addRecentItem(item); build()
    }

    private fun openBrowser(type: ContentType) {
        startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", type.name))
    }

    // 4-column row of compact tiles
    private fun tileRow(vararg tiles: TileData) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(6), 0, 0)
        tiles.forEachIndexed { idx, t ->
            val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                Color.parseColor(t.c1), Color.parseColor(t.c2)
            )).apply { cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.parseColor("#334155")) }
            val card = LinearLayout(this@HomeActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                background = bg; setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, dp(82)).apply {
                    weight = 1f
                    setMargins(if (idx == 0) 0 else dp(6), 0, 0, 0)
                }
                tvFocus(this, bg)
                if (firstFocus == null) firstFocus = this
                setOnClickListener { t.click() }
            }
            card.addView(TextView(this@HomeActivity).apply { text = t.icon; textSize = 18f; setTextColor(Color.WHITE) })
            card.addView(TextView(this@HomeActivity).apply {
                text = t.title; textSize = 14f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); maxLines = 1
            })
            card.addView(TextView(this@HomeActivity).apply {
                text = t.sub; textSize = 10f; setTextColor(Color.parseColor("#E2E8F0")); maxLines = 1
            })
            addView(card)
        }
    }

    private fun cardsRow(items: List<MediaItemModel>, hint: String) = HorizontalScrollView(this).apply {
        isFocusable = false
        val row = LinearLayout(this@HomeActivity).apply { orientation = LinearLayout.HORIZONTAL }
        if (items.isEmpty()) {
            row.addView(TextView(this@HomeActivity).apply { text = hint; textSize = 12f; setTextColor(Color.parseColor("#64748B")); setPadding(dp(6), dp(6), dp(6), dp(6)) })
        } else items.forEach { item ->
            val cardBg = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke(dp(1), Color.parseColor("#334155")); cornerRadius = dp(12).toFloat() }
            val card = LinearLayout(this@HomeActivity).apply {
                orientation = LinearLayout.VERTICAL; background = cardBg
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(dp(200), -2).apply { rightMargin = dp(10) }
                tvFocus(this, cardBg)
                setOnClickListener { playInline(item) }
            }
            card.addView(TextView(this@HomeActivity).apply { text = item.name; textSize = 13f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); maxLines = 1 })
            card.addView(TextView(this@HomeActivity).apply { text = item.category; textSize = 10f; setTextColor(Color.parseColor("#22D3EE")); maxLines = 1 })
            row.addView(card)
        }
        addView(row)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    data class TileData(val icon: String, val title: String, val sub: String, val c1: String, val c2: String, val click: () -> Unit)
}
