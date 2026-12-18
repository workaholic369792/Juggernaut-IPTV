package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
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
import java.util.Calendar
import java.util.Date
import java.util.Locale

class HomeActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var root: LinearLayout
    private var firstFocusView: View? = null

    private var player: ExoPlayer? = null
    private var playerView: PlayerView? = null
    private var currentPlayingTitle: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(28, 28, 28, 12)
        }
        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)

        buildDashboard()
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) buildDashboard()
    }

    private fun currentGreeting(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (hour < 12) "Good morning" else "Good evening"
    }

    private fun buildDashboard() {
        root.removeAllViews()
        firstFocusView = null

        // Fancy Brand Header at top of dashboard
        root.addView(TextView(this).apply {
            text = "♠️𝓙ⓤᎶꚽᴇ尺𝕟Δ🆄ᵗ MᴇĐ𝐢🅐 𝙲ꍟ𝓃Γ𝔢Ⓡ ♠️"
            textSize = 22f
            setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 8)
        })

        // Dynamic Greeting (switches at 12pm)
        root.addView(TextView(this).apply {
            text = currentGreeting()
            textSize = 30f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
        })

        val dateStr = SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date())
        root.addView(TextView(this).apply {
            text = dateStr
            textSize = 15f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 4, 0, 14)
        })

        // EPG Status + Refresh bar
        val epgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111827"))
                setStroke(1, Color.parseColor("#334155"))
                cornerRadius = 16f
            }
            setPadding(18, 10, 18, 10)
        }
        val epgStatusTv = TextView(this).apply {
            text = IptvRepository.epgStatusText
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val epgBtn = TextView(this).apply {
            text = "🔄 Refresh EPG"
            textSize = 12f
            setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(null, Typeface.BOLD)
            setPadding(14, 8, 14, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                setStroke(1, Color.parseColor("#22D3EE"))
                cornerRadius = 12f
            }
            isFocusable = true
            isFocusableInTouchMode = false
            setOnClickListener {
                val portal = prefs.getPortal()
                if (portal == null) {
                    Toast.makeText(this@HomeActivity, "No portal saved", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                epgStatusTv.text = "Refreshing EPG..."
                lifecycleScope.launch {
                    val (ok, msg) = withContext(Dispatchers.IO) {
                        IptvRepository.reloadEpgOnly(portal)
                    }
                    epgStatusTv.text = msg
                    if (ok) buildDashboard()
                }
            }
        }
        epgRow.addView(epgStatusTv)
        epgRow.addView(epgBtn)
        root.addView(epgRow)

        // Hero / Last Watched OR Inline Player
        val last = prefs.getLastWatched()
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                Color.parseColor("#0F172A"), Color.parseColor("#1E1B4B")
            )).apply {
                cornerRadius = 28f
                setStroke(1, Color.parseColor("#334155"))
            }
            setPadding(28, 24, 28, 24)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16 }
        }

        if (player != null) {
            hero.addView(TextView(this).apply {
                text = "NOW PLAYING • $currentPlayingTitle"
                textSize = 13f
                setTextColor(Color.parseColor("#22D3EE"))
                setPadding(0, 0, 0, 10)
            })
            val pv = PlayerView(this).apply {
                player = this@HomeActivity.player
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    440
                )
            }
            playerView = pv
            hero.addView(pv)
        } else {
            val (nowShow, nextShow) = if (last != null) {
                IptvRepository.getNowAndNext(last.epgChannelId, last.category, last.name)
            } else {
                "Ready" to ""
            }
            hero.addView(TextView(this).apply {
                text = if (last != null) "LAST WATCHED • ${last.category}" else "READY TO STREAM"
                textSize = 13f
                setTextColor(Color.parseColor("#22D3EE"))
            })
            hero.addView(TextView(this).apply {
                text = last?.name ?: "No channel selected yet"
                textSize = 24f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 8, 0, 4)
            })
            hero.addView(TextView(this).apply {
                text = if (last != null) "Now: $nowShow  •  $nextShow" else "Live TV • ${IptvRepository.liveItems.size} channels active in selected groups"
                textSize = 13f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, 0, 0, 18)
            })

            val heroBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val btnKeep = TextView(this).apply {
                text = "▶  Keep watching"
                textSize = 15f
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#22D3EE"))
                    cornerRadius = 20f
                }
                setPadding(28, 16, 28, 16)
                setOnClickListener {
                    if (last != null) playInline(last)
                    else openBrowser(ContentType.LIVE, guideMode = false)
                }
            }
            val btnList = TextView(this).apply {
                text = "☰  Channel list"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1E293B"))
                    setStroke(1, Color.parseColor("#475569"))
                    cornerRadius = 20f
                }
                setPadding(28, 16, 28, 16)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = 14 }
                setOnClickListener { openBrowser(ContentType.LIVE, guideMode = false) }
            }
            makeTvFocusable(btnKeep)
            makeTvFocusable(btnList)
            if (firstFocusView == null) firstFocusView = btnKeep

            heroBtnRow.addView(btnKeep)
            heroBtnRow.addView(btnList)
            hero.addView(heroBtnRow)
        }
        root.addView(hero)

        // 2x3 Grid Tiles
        root.addView(tileRow(
            TileData("📺", "Live TV", "${IptvRepository.liveItems.size} channels", "#1D4ED8", "#3B82F6") {
                openBrowser(ContentType.LIVE, guideMode = false)
            },
            TileData("🎬", "Movies", "Discover", "#DC2626", "#F97316") {
                openBrowser(ContentType.VOD, guideMode = false)
            }
        ))
        root.addView(tileRow(
            TileData("📼", "Series", "Discover", "#7C3AED", "#A855F7") {
                openBrowser(ContentType.SERIES, guideMode = false)
            },
            TileData("📅", "TV Guide", "What's on now", "#059669", "#10B981") {
                openTvGuide()
            }
        ))
        root.addView(tileRow(
            TileData("🔍", "Search", "Find anything", "#D97706", "#F59E0B") {
                openBrowser(ContentType.LIVE, guideMode = false)
            },
            TileData("⏺", "Recordings", "Scheduled & saved", "#BE185D", "#EC4899") {
                startActivity(Intent(this, RecordingsActivity::class.java))
            }
        ))

        // Favourites Section
        val favUrls = prefs.getFavourites()
        val favItems = IptvRepository.liveItems.filter { favUrls.contains(it.streamUrl) }.take(6)
        root.addView(sectionTitle("★ Favourites"))
        root.addView(horizontalCards(favItems, "Tap a channel and favourite to see it here"))

        // Recently Watched Section
        val recent = prefs.getRecentItems().take(6)
        root.addView(sectionTitle("🕒 Recently watched"))
        root.addView(horizontalCards(recent, "Channels you open will appear here"))

        // Bottom nav bar
        root.addView(bottomNav())
        firstFocusView?.requestFocus()
    }

    private fun playInline(item: MediaItemModel) {
        if (player == null) {
            player = ExoPlayer.Builder(this).build()
        }
        player?.let { exo ->
            exo.setMediaItem(MediaItem.fromUri(item.streamUrl))
            exo.prepare()
            exo.playWhenReady = true
        }
        currentPlayingTitle = item.name
        prefs.addRecentItem(item)
        buildDashboard()
    }

    private fun stopInlinePlayer() {
        player?.stop()
        player?.release()
        player = null
        playerView = null
        currentPlayingTitle = ""
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        stopInlinePlayer()
        super.onDestroy()
    }

    private fun openTvGuide() {
        openBrowser(ContentType.LIVE, guideMode = true)
    }

    private fun makeTvFocusable(view: View) {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.setOnFocusChangeListener { v, hasFocus ->
            v.animate()
                .scaleX(if (hasFocus) 1.06f else 1f)
                .scaleY(if (hasFocus) 1.06f else 1f)
                .setDuration(120)
                .start()
            v.alpha = if (hasFocus) 1f else 0.88f
        }
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 20f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, 26, 0, 12)
    }

    private fun horizontalCards(items: List<MediaItemModel>, emptyHint: String): HorizontalScrollView {
        val hScroll = HorizontalScrollView(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 8)
        }
        if (items.isEmpty()) {
            row.addView(TextView(this).apply {
                text = emptyHint
                textSize = 13f
                setTextColor(Color.parseColor("#64748B"))
                setPadding(8, 8, 8, 8)
            })
        } else {
            items.forEach { item ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#111827"))
                        setStroke(1, Color.parseColor("#334155"))
                        cornerRadius = 20f
                    }
                    setPadding(20, 18, 20, 18)
                    layoutParams = LinearLayout.LayoutParams(260, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = 16
                    }
                    setOnClickListener { playInline(item) }
                }
                makeTvFocusable(card)
                card.addView(TextView(this).apply {
                    text = item.name
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    maxLines = 1
                })
                card.addView(TextView(this).apply {
                    text = item.category
                    textSize = 12f
                    setTextColor(Color.parseColor("#22D3EE"))
                    setPadding(0, 6, 0, 10)
                })
                card.addView(TextView(this).apply {
                    text = "▶ Watch"
                    textSize = 13f
                    setTextColor(Color.parseColor("#94A3B8"))
                })
                row.addView(card)
            }
        }
        hScroll.addView(row)
        return hScroll
    }

    private fun tileRow(left: TileData, right: TileData): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 0)
        }
        row.addView(buildTile(left, true))
        row.addView(buildTile(right, false))
        return row
    }

    private fun buildTile(tile: TileData, isLeft: Boolean): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                Color.parseColor(tile.colorStart), Color.parseColor(tile.colorEnd)
            )).apply { cornerRadius = 24f }
            setPadding(24, 22, 24, 22)
            layoutParams = LinearLayout.LayoutParams(0, 220).apply {
                weight = 1f
                if (isLeft) rightMargin = 14 else leftMargin = 14
            }
            setOnClickListener { tile.onClick() }
        }
        makeTvFocusable(card)
        card.addView(TextView(this).apply {
            text = tile.icon
            textSize = 26f
            setTextColor(Color.WHITE)
        })
        card.addView(TextView(this).apply {
            text = tile.title
            textSize = 20f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 10, 0, 4)
        })
        card.addView(TextView(this).apply {
            text = tile.subtitle
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
        })
        return card
    }

    private fun bottomNav(): LinearLayout {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F172A"))
                cornerRadius = 26f
            }
            setPadding(18, 12, 18, 12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 28 }
        }
        listOf("🏠 Home", "📺 Live", "🎬 Movies", "📅 Guide", "⚙ Portal").forEachIndexed { idx, label ->
            val navItem = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(if (idx == 0) Color.parseColor("#22D3EE") else Color.parseColor("#94A3B8"))
                setPadding(22, 10, 22, 10)
                setOnClickListener {
                    when (idx) {
                        1 -> openBrowser(ContentType.LIVE, guideMode = false)
                        2 -> openBrowser(ContentType.VOD, guideMode = false)
                        3 -> openTvGuide()
                        4 -> startActivity(Intent(this@HomeActivity, LoginActivity::class.java).putExtra("EDIT_PORTAL", true))
                    }
                }
            }
            makeTvFocusable(navItem)
            nav.addView(navItem)
        }
        return nav
    }

    private fun openBrowser(type: ContentType, guideMode: Boolean) {
        startActivity(Intent(this, BrowserActivity::class.java).apply {
            putExtra("CONTENT_TYPE", type.name)
            putExtra("GUIDE_MODE", guideMode)
        })
    }

    data class TileData(
        val icon: String,
        val title: String,
        val subtitle: String,
        val colorStart: String,
        val colorEnd: String,
        val onClick: () -> Unit
    )
}
