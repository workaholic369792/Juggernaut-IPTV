package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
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

class TvGuideActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private var portals: List<PrefsManager.SavedPortal> = emptyList()
    private var activePortalId: String? = null
    private var allChannels: List<MediaItemModel> = emptyList()
    private var filteredChannels: List<MediaItemModel> = emptyList()
    private var selectedGroup = "__ALL__"
    private var query = ""
    private var pageLimit = 120

    private lateinit var llSidebar: LinearLayout
    private lateinit var llGroups: LinearLayout
    private lateinit var etSearch: EditText
    private lateinit var tvGroupHeader: TextView
    private lateinit var tvGroupCount: TextView
    private lateinit var rvChannels: RecyclerView
    private lateinit var adapter: LiveTvAdapter
    private lateinit var previewBox: LinearLayout
    private lateinit var previewView: PlayerView
    private lateinit var previewTitle: TextView

    private var player: ExoPlayer? = null
    private var inlineItem: MediaItemModel? = null
    private var launchedFullPlayer = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        portals = prefs.getSavedPortals()
        activePortalId = prefs.getActivePortalId() ?: portals.firstOrNull()?.id
        allChannels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#070B10")) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val sidebarScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(dp(240), ViewGroup.LayoutParams.MATCH_PARENT)
            background = GradientDrawable().apply { setColor(Color.parseColor("#0B1017")) }
        }
        llSidebar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(10), dp(12)) }
        sidebarScroll.addView(llSidebar)
        content.addView(sidebarScroll)

        val rightPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setPadding(dp(10), dp(8), dp(10), dp(4))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(8))
        }
        tvGroupHeader = TextView(this).apply {
            textSize = 20f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvGroupCount = TextView(this).apply { textSize = 14f; setTextColor(Color.parseColor("#8B98A9")) }
        header.addView(tvGroupHeader); header.addView(tvGroupCount); rightPane.addView(header)

        previewBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(Color.BLACK); setStroke(dp(2), Color.parseColor("#22D3EE")); cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(280), dp(170)).apply { bottomMargin = dp(6) }
            setOnClickListener { inlineItem?.let { openFull(it) } }
        }
        previewView = PlayerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            useController = false
            setOnClickListener { inlineItem?.let { openFull(it) } }
        }
        previewTitle = TextView(this).apply {
            textSize = 11f; setTextColor(Color.parseColor("#22D3EE")); setPadding(dp(8), dp(3), dp(8), dp(4))
        }
        previewBox.addView(previewView); previewBox.addView(previewTitle); rightPane.addView(previewBox)

        rvChannels = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@TvGuideActivity)
            setHasFixedSize(true)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        adapter = LiveTvAdapter(onClick = { onChannelTap(it) }, onLongClick = { showDetails(it) })
        rvChannels.adapter = adapter
        rvChannels.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0) {
                    val lm = rvChannels.layoutManager as LinearLayoutManager
                    if (lm.findLastVisibleItemPosition() >= adapter.itemCount - 12 && pageLimit < filteredChannels.size) {
                        pageLimit += 120
                        bindRows(false)
                    }
                }
            }
        })
        rightPane.addView(rvChannels)
        rightPane.addView(TextView(this).apply {
            text = "OK: play (again: full screen) · Long-press: details · Left: groups"
            textSize = 11f; setTextColor(Color.parseColor("#6B7A8F")); setPadding(dp(4), dp(4), dp(4), dp(2))
        })
        content.addView(rightPane)
        root.addView(content)
        root.addView(buildBottomNav())
        setContentView(root)

        buildSidebar()
        if (allChannels.isEmpty() && portals.isNotEmpty()) {
            loadPortal(portals.firstOrNull { it.id == activePortalId } ?: portals[0], false)
        } else {
            refreshChannels()
        }
    }

    private fun buildBottomNav() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        setBackgroundColor(Color.parseColor("#0B1017")); setPadding(dp(8), dp(6), dp(8), dp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54))
        val items = listOf("🏠 Home", "📺 Live TV", "🎬 Movies", "📼 Series", "🔍 Search", "⚙ Portal")
        items.forEachIndexed { idx, label ->
            val active = idx == 1
            val bg = GradientDrawable().apply {
                setColor(if (active) Color.parseColor("#12303E") else Color.TRANSPARENT)
                cornerRadius = dp(16).toFloat()
                if (active) setStroke(dp(1), Color.parseColor("#22D3EE"))
            }
            addView(TextView(this@TvGuideActivity).apply {
                text = label; textSize = 12f
                setTextColor(if (active) Color.parseColor("#22D3EE") else Color.parseColor("#8B98A9"))
                gravity = Gravity.CENTER; background = bg
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), 0, dp(2), 0) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    bg.setStroke(dp(if (f) 2 else if (active) 1 else 0), if (f) Color.WHITE else Color.parseColor("#22D3EE"))
                    v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(80).start()
                }
                setOnClickListener {
                    when (idx) {
                        0 -> finish()
                        2 -> startActivity(Intent(this@TvGuideActivity, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.VOD.name))
                        3 -> startActivity(Intent(this@TvGuideActivity, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.SERIES.name))
                        4 -> etSearch.requestFocus()
                        5 -> startActivity(Intent(this@TvGuideActivity, PortalManagerActivity::class.java))
                    }
                }
            })
        }
    }

    private fun buildSidebar() {
        llSidebar.removeAllViews()
        llSidebar.addView(TextView(this).apply {
            text = "Live TV"; textSize = 24f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        })
        val searchBg = GradientDrawable().apply {
            setColor(Color.parseColor("#131B25")); setStroke(dp(1), Color.parseColor("#263142")); cornerRadius = dp(10).toFloat()
        }
        etSearch = EditText(this).apply {
            hint = "Search channel"; setHintTextColor(Color.parseColor("#6B7A8F")); setTextColor(Color.WHITE); textSize = 13f
            background = searchBg; setPadding(dp(12), dp(10), dp(12), dp(10)); isSingleLine = true; setText(query)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) }
            isFocusable = true; isFocusableInTouchMode = true
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString()?.trim().orEmpty(); pageLimit = 120; refreshChannels() }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
            setOnFocusChangeListener { _, f -> searchBg.setStroke(dp(if (f) 2 else 1), if (f) Color.parseColor("#22D3EE") else Color.parseColor("#263142")) }
        }
        llSidebar.addView(etSearch)

        if (portals.isEmpty()) {
            llSidebar.addView(TextView(this).apply { text = "No playlists saved"; textSize = 12f; setTextColor(Color.parseColor("#8B98A9")); setPadding(0, dp(4), 0, dp(8)) })
        }
        portals.forEach { p ->
            val isActive = p.id == activePortalId
            val rowBg = GradientDrawable().apply {
                setColor(if (isActive) Color.parseColor("#111B26") else Color.parseColor("#0E141C"))
                setStroke(dp(1), Color.parseColor(if (isActive) "#22D3EE" else "#263142"))
                cornerRadius = dp(10).toFloat()
            }
            llSidebar.addView(TextView(this).apply {
                text = p.name + (if (isActive) "  ⌄" else "  ›"); textSize = 14f; setTextColor(Color.WHITE)
                setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
                background = rowBg; setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { _, f ->
                    rowBg.setStroke(dp(if (f) 2 else 1), if (f) Color.WHITE else Color.parseColor(if (isActive) "#22D3EE" else "#263142"))
                }
                setOnClickListener { if (!isActive) loadPortal(p, true) }
            })
        }

        llGroups = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        llSidebar.addView(llGroups)
        buildGroups()
    }

    private fun buildGroups() {
        llGroups.removeAllViews()
        val base = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        val favCount = prefs.getFavourites().size
        val recentCount = prefs.getRecentItems().size
        val groupList = mutableListOf<Triple<String, String, Int>>()
        groupList.add(Triple("__ALL__", "All channels", base.size))
        groupList.add(Triple("__FAV__", "Favourites", favCount))
        groupList.add(Triple("__RECENT__", "Recently watched", recentCount))
        base.groupBy { it.category.ifBlank { "General" } }.toList().sortedBy { it.first }
            .forEach { (cat, list) -> groupList.add(Triple(cat, cat, list.size)) }

        groupList.forEach { (key, label, count) ->
            val active = key == selectedGroup
            val bg = GradientDrawable().apply {
                setColor(if (active) Color.parseColor("#113245") else Color.TRANSPARENT)
                setStroke(dp(if (active) 1 else 0), if (active) Color.parseColor("#22D3EE") else Color.TRANSPARENT)
                cornerRadius = dp(10).toFloat()
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = bg; setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(3) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    bg.setStroke(dp(if (f) 2 else if (active) 1 else 0), if (f) Color.WHITE else Color.parseColor("#22D3EE"))
                    v.animate().scaleX(if (f) 1.02f else 1f).scaleY(if (f) 1.02f else 1f).setDuration(80).start()
                }
                setOnClickListener {
                    selectedGroup = key; pageLimit = 120; buildGroups(); refreshChannels()
                }
            }
            val icon = when {
                key == "__ALL__" -> "📺"
                key == "__FAV__" -> "⭐"
                key == "__RECENT__" -> "🕒"
                label.contains("SPORT", true) -> "⚽"
                label.contains("NEWS", true) -> "📰"
                label.contains("MOV", true) || label.contains("CINEMA", true) -> "🎬"
                label.contains("KID", true) -> "🧸"
                else -> "📁"
            }
            row.addView(TextView(this).apply {
                text = icon; textSize = 14f; setTextColor(Color.parseColor("#CBD5E1"))
                layoutParams = LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(TextView(this).apply {
                text = label; textSize = 13f; setTextColor(if (active) Color.WHITE else Color.parseColor("#B0BEC5"))
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply { text = count.toString(); textSize = 11f; setTextColor(Color.parseColor("#7E8DA0")) })
            llGroups.addView(row)
        }
    }

    private fun refreshChannels() {
        allChannels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        val favs = prefs.getFavourites()
        val base = when (selectedGroup) {
            "__ALL__" -> allChannels
            "__FAV__" -> allChannels.filter { favs.contains(it.streamUrl) }
            "__RECENT__" -> prefs.getRecentItems().filter { it.type == ContentType.LIVE }
            else -> allChannels.filter { it.category.ifBlank { "General" } == selectedGroup }
        }
        filteredChannels = if (query.isBlank()) base else base.filter { it.name.lowercase().contains(query.lowercase()) }
        val headerName = when (selectedGroup) {
            "__ALL__" -> "All channels"
            "__FAV__" -> "Favourites"
            "__RECENT__" -> "Recently watched"
            else -> selectedGroup
        }
        tvGroupHeader.text = headerName
        tvGroupCount.text = filteredChannels.size.toString()
        bindRows(true)
    }

    private fun bindRows(reset: Boolean) {
        val start = if (reset) 0 else adapter.itemCount
        val end = minOf(pageLimit, filteredChannels.size)
        if (start >= end) return
        val now = System.currentTimeMillis()
        val (dStart, dEnd) = IptvRepository.getDayBounds(0)
        val rows = mutableListOf<ChannelRowItem>()
        for (idx in start until end) {
            val item = filteredChannels[idx]
            val (nowTitle, nextTitle) = IptvRepository.getNowAndNext(item.epgChannelId, item.category, item.name)
            var pct = 35
            val progs = IptvRepository.getProgramsForChannel(item, dStart, dEnd)
            val cur = progs.firstOrNull { now in it.startMs..it.endMs }
            if (cur != null && cur.endMs > cur.startMs) {
                pct = (((now - cur.startMs).toDouble() / (cur.endMs - cur.startMs).toDouble()) * 100.0).toInt().coerceIn(0, 100)
            }
            val badge = when {
                item.name.contains("4K", true) || item.name.contains("UHD", true) -> "UHD"
                item.name.contains("FHD", true) -> "FHD"
                item.name.contains("HD", true) -> "HD"
                else -> "LIVE"
            }
            val num = item.id.ifBlank { (idx + 1).toString() }
            rows.add(ChannelRowItem(item, num, nowTitle, nextTitle, pct, badge))
        }
        if (reset) adapter.setItems(rows) else adapter.addItems(rows)
        adapter.setPlaying(inlineItem?.streamUrl)
    }

    private fun loadPortal(portal: PrefsManager.SavedPortal, rebuildSidebar: Boolean) {
        activePortalId = portal.id
        prefs.setActivePortalId(portal.id)
        prefs.savePortal(portal.toConfig())
        llSidebar.alpha = 0.5f
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                IptvRepository.clearAll()
                IptvRepository.loadAllContent(portal.toConfig())
            }
            llSidebar.alpha = 1f
            if (res.isSuccess) {
                allChannels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
                selectedGroup = "__ALL__"; pageLimit = 120
                if (rebuildSidebar) buildSidebar() else buildGroups()
                refreshChannels()
            } else {
                Toast.makeText(this@TvGuideActivity, "Failed: ${res.exceptionOrNull()?.message ?: "error"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun onChannelTap(item: MediaItemModel) {
        if (inlineItem?.streamUrl == item.streamUrl && player != null) openFull(item) else playInline(item)
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        val exo = player ?: ExoPlayer.Builder(this).build().also { player = it }
        previewView.player = exo
        exo.setMediaItem(MediaItem.fromUri(item.streamUrl))
        exo.prepare(); exo.playWhenReady = true
        inlineItem = item
        previewTitle.text = "▶ ${item.name}  (tap for full screen)"
        previewBox.visibility = View.VISIBLE
        adapter.setPlaying(item.streamUrl)
    }

        private fun openFull(item: MediaItemModel) {
        launchedFullPlayer = true
        player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", item.streamUrl)
            putExtra("TITLE", item.name)
            putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls))
        })
    }

    private fun showDetails(item: MediaItemModel) {
        val (dStart, dEnd) = IptvRepository.getDayBounds(0)
        val now = System.currentTimeMillis()
        val progs = IptvRepository.getProgramsForChannel(item, dStart, dEnd)
            .filter { it.endMs > now }
            .take(12)
        val fmt = SimpleDateFormat("h:mm a", Locale.US)
        val sb = StringBuilder()
        if (progs.isEmpty()) {
            sb.append("No guide data available.")
        } else {
            for (p in progs) {
                sb.append(fmt.format(Date(p.startMs)))
                    .append(" - ")
                    .append(fmt.format(Date(p.endMs)))
                    .append("  ")
                    .append(p.title)
                    .append("\n")
            }
        }
        AlertDialog.Builder(this)
            .setTitle(item.name + "  [" + item.category + "]")
            .setMessage(sb.toString().trim())
            .setPositiveButton("Play Full Screen") { _, _ -> openFull(item) }
            .setNeutralButton("Preview") { _, _ -> playInline(item) }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (launchedFullPlayer) {
            launchedFullPlayer = false
            player?.pause()
            inlineItem = null
            previewBox.visibility = View.GONE
            adapter.setPlaying(null)
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()
}
