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
            setPadding(dp(28), dp(28), dp(28), dp(12))
        }
        val sv = ScrollView(this).apply {
            isFocusable = false
            isFocusableInTouchMode = false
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

        root.addView(TextView(this).apply {
            text = "♠️𝓙ⓤᎶꚽᴇ尺𝕟Δ🆄ᵗ MᴇĐ𝐢🅐 𝙲ꍟ𝓃Γ𝔢Ⓡ ♠️"
            textSize = 24f; setTextColor(Color.parseColor("#22D3EE")); setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })
        root.addView(TextView(this).apply {
            text = SimpleDateFormat("MM/dd/yyyy • h:mm a", Locale.US).format(Date())
            textSize = 15f; setTextColor(Color.parseColor("#94A3B8")); setPadding(0, 0, 0, 14)
        })

        val epgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B3B4A")); setStroke(dp(2), Color.parseColor("#22D3EE")); cornerRadius = dp(18).toFloat()
            }
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        val epgTv = TextView(this).apply {
            text = "EPG: ${IptvRepository.epgStatusText}"; textSize = 13f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        epgRow.addView(epgTv)
        val epgBtn = TextView(this).apply {
            text = "🔄 Refresh EPG"; textSize = 13f; setTextColor(Color.BLACK); setTypeface(null, Typeface.BOLD)
            val bg = GradientDrawable().apply { setColor(Color.parseColor("#22D3EE")); cornerRadius = dp(14).toFloat() }
            background = bg
            setPadding(dp(16), dp(10), dp(16), dp(10))
            tvFocus(this, bg)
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
        if (firstFocus == null) firstFocus = epgBtn

        val last = prefs.getLastWatched()
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                Color.parseColor("#0F172A"), Color.parseColor("#1E1B4B")
            )).apply { cornerRadius = dp(28).toFloat(); setStroke(dp(1), Color.parseColor("#334155")) }
            background = bg
            setPadding(dp(28), dp(24), dp(28), dp(24))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        }
        if (player != null) {
            hero.addView(TextView(this).apply {
                text = "NOW PLAYING • $playingTitle"; textSize = 13f; setTextColor(Color.parseColor("#22D3EE")); setPadding(0, 0, 0, dp(10))
            })
            playerView = PlayerView(this).apply { player = this@HomeActivity.player; layoutParams = LinearLayout.LayoutParams(-1, dp(440)) }
            hero.addView(playerView)
        } else {
            val (nowS, nextS) = if (last != null) IptvRepository.getNowAndNext(last.epgChannelId, last.category, last.name) else "Ready" to ""
            hero.addView(TextView(this).apply {
                text = if (last != null) "LAST WATCHED • ${last.category}" else "READY TO STREAM"; textSize = 13f; setTextColor(Color.parseColor("#22D3EE"))
            })
            hero.addView(TextView(this).apply {
                text = last?.name ?: "No channel selected yet"; textSize = 24f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); setPadding(0, dp(8), 0, dp(4))
            })
            hero.addView(TextView(this).apply {
                text = if (last != null) "Now: $nowS • $nextS" else "Live TV • ${IptvRepository.liveItems.size} channels active"
                textSize = 13f; setTextColor(Color.parseColor("#94A3B8")); setPadding(0, 0, 0, dp(18))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val btnKeepBg = GradientDrawable().apply { setColor(Color.parseColor("#22D3EE")); cornerRadius = dp(20).toFloat(); setStroke(dp(2), Color.parseColor("#0891B2")) }
            val btnKeep = TextView(this).apply {
                text = "▶ Keep watching"; textSize = 15f; setTextColor(Color.BLACK); gravity = Gravity.CENTER
                background = btnKeepBg; setPadding(dp(28), dp(16), dp(28), dp(16))
                tvFocus(this, btnKeepBg)
                setOnClickListener { if (last != null) playInline(last) else openBrowser(ContentType.LIVE) }
            }
            val btnListBg = GradientDrawable().apply { setColor(Color.parseColor("#1E293B")); setStroke(dp(2), Color.parseColor("#475569")); cornerRadius = dp(20).toFloat() }
            val btnList = TextView(this).apply {
                text = "☰ Channel list"; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = btnListBg; setPadding(dp(28), dp(16), dp(28), dp(16))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(14) }
                tvFocus(this, btnListBg)
                setOnClickListener { openBrowser(ContentType.LIVE) }
            }
            row.addView(btnKeep); row.addView(btnList)
            hero.addView(row)
        }
        root.addView(hero)

        root.addView(tileRow(
            TileData("📺", "Live TV", "${IptvRepository.liveItems.size} channels", "#1D4ED8", "#3B82F6") { openBrowser(ContentType.LIVE) },
            TileData("🎬", "Movies", "Discover", "#DC2626", "#F97316") { openBrowser(ContentType.VOD) }
        ))
        root.addView(tileRow(
            TileData("📼", "Series", "Discover", "#7C3AED", "#A855F7") { openBrowser(ContentType.SERIES) },
            TileData("📅", "TV Guide", "What's on now", "#059669", "#10B981") { startActivity(Intent(this, TvGuideActivity::class.java)) }
        ))
        root.addView(tileRow(
            TileData("🏆", "Sports", "NFL • UFC • PFL", "#0F766E", "#14B8A6") { startActivity(Intent(this, SportsActivity::class.java)) },
            TileData("⏺", "Recordings", "Scheduled & saved", "#BE185D", "#EC4899") { startActivity(Intent(this, RecordingsActivity::class.java)) }
        ))
        root.addView(tileRow(
            TileData("🔍", "Search", "Find anything", "#D97706", "#F59E0B") { openBrowser(ContentType.LIVE) },
            TileData("⚙", "Groups / Portal", "Channels & login", "#334155", "#475569") { startActivity(Intent(this, GroupPickerActivity::class.java)) }
        ))

        val favUrls = prefs.getFavourites()
        val favs = IptvRepository.liveItems.filter { favUrls.contains(it.streamUrl) }.take(6)
        root.addView(sectionTitle("★ Favourites"))
        root.addView(cardsRow(favs, "Tap a channel and favourite to see it here"))

        val recent = prefs.getRecentItems().take(6)
        root.addView(sectionTitle("🕒 Recently watched"))
        root.addView(cardsRow(recent, "Channels you open will appear here"))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(Color.parseColor("#0F172A")); cornerRadius = dp(26).toFloat() }
            setPadding(dp(18), dp(12), dp(18), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28) }
        }
        listOf("🏠 Home", "📺 Live", "🏆 Sports", "📅 Guide", "⚙ Portal").forEachIndexed { i, lbl ->
            val navBg = GradientDrawable().apply {
                setColor(Color.TRANSPARENT); cornerRadius = dp(18).toFloat(); setStroke(0, Color.TRANSPARENT)
            }
            val navItem = TextView(this).apply {
                text = lbl; textSize = 14f
                setTextColor(if (i == 0) Color.parseColor("#22D3EE") else Color.parseColor("#94A3B8"))
                setPadding(dp(18), dp(10), dp(18), dp(10))
                background = navBg
                tvFocus(this, navBg)
                setOnClickListener {
                    when (i) {
                        1 -> openBrowser(ContentType.LIVE)
                        2 -> startActivity(Intent(this@HomeActivity, SportsActivity::class.java))
                        3 -> startActivity(Intent(this@HomeActivity, TvGuideActivity::class.java))
                        4 -> startActivity(Intent(this@HomeActivity, LoginActivity::class.java).putExtra("EDIT_PORTAL", true))
                    }
                }
            }
            nav.addView(navItem)
        }
        root.addView(nav)

        root.post { firstFocus?.requestFocus() }
    }

    private fun tvFocus(v: View, bg: GradientDrawable) {
        v.isFocusable = true
        v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, hasFocus ->
            bg.setStroke(if (hasFocus) dp(6) else dp(2), if (hasFocus) Color.WHITE else Color.parseColor("#334155"))
            view.animate()
                .scaleX(if (hasFocus) 1.06f else 1f)
                .scaleY(if (hasFocus) 1.06f else 1f)
                .setDuration(100)
                .start()
            view.alpha = if (hasFocus) 1f else 0.88f
        }
    }

    private fun sectionTitle(t: String) = TextView(this).apply {
        text = t; textSize = 20f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); setPadding(0, dp(24), 0, dp(10))
    }

    private fun playInline(item: MediaItemModel) {
        if (player == null) player = ExoPlayer.Builder(this).build()
        player?.apply { setMediaItem(MediaItem.fromUri(item.streamUrl)); prepare(); playWhenReady = true }
        playingTitle = item.name; prefs.addRecentItem(item); build()
    }

    private fun openBrowser(type: ContentType) {
        startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", type.name))
    }

    private fun tileRow(l: TileData, r: TileData) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(16), 0, 0)
        addView(makeTile(l, true)); addView(makeTile(r, false))
    }

    private fun makeTile(t: TileData, left: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
            Color.parseColor(t.c1), Color.parseColor(t.c2)
        )).apply { cornerRadius = dp(24).toFloat(); setStroke(dp(2), Color.parseColor("#334155")) }
        background = bg
        setPadding(dp(24), dp(20), dp(24), dp(20))
        layoutParams = LinearLayout.LayoutParams(0, dp(190)).apply {
            weight = 1f; setMargins(if (left) 0 else dp(14), 0, if (left) dp(14) else 0, 0)
        }
        tvFocus(this, bg)
        if (firstFocus == null) firstFocus = this
        setOnClickListener { t.click() }
        addView(TextView(this@HomeActivity).apply { text = t.icon; textSize = 26f; setTextColor(Color.WHITE) })
        addView(TextView(this@HomeActivity).apply {
            text = t.title; textSize = 20f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); setPadding(0, dp(10), 0, dp(4))
        })
        addView(TextView(this@HomeActivity).apply { text = t.sub; textSize = 13f; setTextColor(Color.parseColor("#E2E8F0")) })
    }

    private fun cardsRow(items: List<MediaItemModel>, hint: String) = HorizontalScrollView(this).apply {
        isFocusable = false
        val row = LinearLayout(this@HomeActivity).apply { orientation = LinearLayout.HORIZONTAL }
        if (items.isEmpty()) {
            row.addView(TextView(this@HomeActivity).apply { text = hint; textSize = 13f; setTextColor(Color.parseColor("#64748B")); setPadding(dp(8), dp(8), dp(8), dp(8)) })
        } else items.forEach { item ->
            val cardBg = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke(dp(2), Color.parseColor("#334155")); cornerRadius = dp(20).toFloat() }
            val card = LinearLayout(this@HomeActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg
                setPadding(dp(20), dp(18), dp(20), dp(18))
                layoutParams = LinearLayout.LayoutParams(dp(260), -2).apply { rightMargin = dp(16) }
                tvFocus(this, cardBg)
                setOnClickListener { playInline(item) }
            }
            card.addView(TextView(this@HomeActivity).apply { text = item.name; textSize = 16f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); maxLines = 1 })
            card.addView(TextView(this@HomeActivity).apply { text = item.category; textSize = 12f; setTextColor(Color.parseColor("#22D3EE")); setPadding(0, dp(6), 0, dp(10)) })
            card.addView(TextView(this@HomeActivity).apply { text = "▶ Watch"; textSize = 13f; setTextColor(Color.parseColor("#94A3B8")) })
            row.addView(card)
        }
        addView(row)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    data class TileData(val icon: String, val title: String, val sub: String, val c1: String, val c2: String, val click: () -> Unit)
}
