package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.recording.RecordingManager
import com.juggernaut.iptv.recording.ScheduledRecording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

class TvGuideActivity : AppCompatActivity() {
    private lateinit var prefs: PrefsManager
    private val dpMin = 3.2f
    private val leftW = 210
    private val rowH = 54
    private val rulerH = 38
    private var channels: List<MediaItemModel> = emptyList()
    private var selectedGroup = "All channels"
    private var limit = 60
    private var filteredCount = 0
    private var syncing = false
    private var loadingMore = false
    private var launchedFullPlayer = false

    private lateinit var llSidebar: LinearLayout
    private lateinit var llLeft: LinearLayout
    private lateinit var llRight: LinearLayout
    private lateinit var svLeft: ScrollView
    private lateinit var svRight: ScrollView
    private lateinit var hScroll: HorizontalScrollView
    private lateinit var nowLine: View
    private lateinit var nowDot: View
    private lateinit var rulerClock: TextView
    private lateinit var previewBox: LinearLayout
    private lateinit var previewView: PlayerView
    private lateinit var tvInfoTitle: TextView
    private lateinit var tvInfoMeta: TextView
    private lateinit var pbInfoProgress: ProgressBar
    private lateinit var tvInfoRemaining: TextView
    private lateinit var tvInfoChannel: TextView
    private lateinit var tvInfoDesc: TextView

    private var player: ExoPlayer? = null
    private var inlineItem: MediaItemModel? = null
    private var focusedItem: MediaItemModel? = null
    private var activeChannelBg: GradientDrawable? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val timeFormat by lazy { SimpleDateFormat("h:mm a", Locale.US) }
    private val rulerFormat by lazy { SimpleDateFormat("EEE, MMM d, h:mm a", Locale.US) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#0B0F14"))
        }

        // ---- LEFT SIDEBAR (playlists + groups) ----
        val sidebarScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(dp(270), ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.parseColor("#0A1016"))
        }
        llSidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(18), dp(12), dp(14))
        }
        sidebarScroll.addView(llSidebar)
        root.addView(sidebarScroll)

        // ---- RIGHT MAIN (preview inspector + guide grid) ----
        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }
        main.addView(buildTopInspector())
        main.addView(buildGuideGrid())
        root.addView(main)
        setContentView(root)

        buildSidebar()
        wireScrollSync()
        rebuild(true)
        scrollNow()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (previewBox.visibility == View.VISIBLE || inlineItem != null) {
                    clearPreview()
                    rebuild(false)
                } else finish()
            }
        })
    }

    private fun buildSidebar() {
        llSidebar.removeAllViews()
        llSidebar.addView(TextView(this).apply {
            text = "All playlists"; textSize = 20f; setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD); setPadding(0, 0, 0, dp(12))
        })

        val portals = prefs.getSavedPortals()
        val activeId = prefs.getActivePortalId()
        if (portals.isEmpty()) {
            llSidebar.addView(TextView(this).apply {
                text = "No saved playlists"; textSize = 13f; setTextColor(Color.parseColor("#7E8DA0"))
                setPadding(0, 0, 0, dp(8))
            })
        }
        portals.forEach { p ->
            val isActive = p.id == activeId
            val rowBg = GradientDrawable().apply {
                setColor(if (isActive) Color.parseColor("#E5E7EB") else Color.parseColor("#101821"))
                cornerRadius = dp(10).toFloat()
                if (!isActive) setStroke(dp(1), Color.parseColor("#1F2A36"))
            }
            llSidebar.addView(TextView(this).apply {
                text = p.name + (if (isActive) "  ⌃" else "  ⌄")
                textSize = 15f
                setTextColor(if (isActive) Color.BLACK else Color.WHITE)
                setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
                background = rowBg; setPadding(dp(14), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    v.animate().scaleX(if (f) 1.02f else 1f).scaleY(if (f) 1.02f else 1f).setDuration(80).start()
                }
                setOnClickListener {
                    if (!isActive) loadPortal(p)
                }
            })
        }

        // Groups list (indented under active playlist)
        val all = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        val groups = mutableListOf("Favorites", "All channels")
        all.map { it.category.ifBlank { "General" } }.distinct().sorted().forEach { groups.add(it) }

        groups.forEach { g ->
            val active = g == selectedGroup
            val bg = GradientDrawable().apply {
                setColor(if (active) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
                cornerRadius = dp(10).toFloat()
            }
            llSidebar.addView(TextView(this).apply {
                text = g
                textSize = 15f
                setTextColor(if (active) Color.BLACK else Color.parseColor("#CBD5E1"))
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                background = bg
                setPadding(dp(28), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    bg.setColor(Color.parseColor(if (f) "#D1D5DB" else if (active) "#E5E7EB" else "#00000000"))
                    v.setTextColor(Color.parseColor(if (f || active) "#0B0F14" else "#CBD5E1"))
                }
                setOnClickListener {
                    if (selectedGroup != g) {
                        clearPreview()
                        selectedGroup = g
                        limit = 60
                        buildSidebar()
                        refreshChannels()
                    }
                }
            })
        }
    }

    private fun refreshChannels() {
        val all = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        channels = when (selectedGroup) {
            "All channels" -> all
            "Favorites" -> {
                val favs = prefs.getFavourites()
                all.filter { favs.contains(it.streamUrl) }
            }
            else -> all.filter { it.category.ifBlank { "General" } == selectedGroup }
        }
        rebuild(true)
        scrollNow()
    }

    private fun loadPortal(p: PrefsManager.SavedPortal) {
        prefs.setActivePortalId(p.id)
        prefs.savePortal(p.toConfig())
        llSidebar.alpha = 0.5f
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                IptvRepository.clearAll()
                IptvRepository.loadAllContent(p.toConfig())
            }
            llSidebar.alpha = 1f
            if (res.isSuccess) {
                selectedGroup = "All channels"
                limit = 60
                channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
                buildSidebar()
                refreshChannels()
            } else {
                Toast.makeText(this@TvGuideActivity, "Failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun buildTopInspector() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(176)).apply { bottomMargin = dp(8) }

        previewBox = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(300), -1).apply { rightMargin = dp(16) }
            background = GradientDrawable().apply {
                setColor(Color.BLACK); setStroke(dp(1), Color.parseColor("#2A3340")); cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { (focusedItem ?: inlineItem)?.let { openFull(it) } }
        }
        previewView = PlayerView(this@TvGuideActivity).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -1)
            useController = false
        }
        previewBox.addView(previewView)
        addView(previewBox)

        val mc = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }
        val hr = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tvInfoTitle = TextView(this@TvGuideActivity).apply {
            text = "No information"; textSize = 22f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        hr.addView(tvInfoTitle)
        hr.addView(TextView(this@TvGuideActivity).apply {
            text = "☆"; textSize = 20f; setTextColor(Color.parseColor("#CBD5E1")); setPadding(dp(8), 0, dp(2), 0)
        })
        mc.addView(hr)

        val tr = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
        }
        tvInfoMeta = TextView(this@TvGuideActivity).apply { textSize = 13f; setTextColor(Color.parseColor("#CBD5E1")) }
        pbInfoProgress = ProgressBar(this@TvGuideActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(Color.parseColor("#60A5FA"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#253244"))
            layoutParams = LinearLayout.LayoutParams(dp(90), dp(6)).apply { leftMargin = dp(10); rightMargin = dp(10) }
        }
        tvInfoRemaining = TextView(this@TvGuideActivity).apply {
            textSize = 13f; setTextColor(Color.parseColor("#94A3B8")); layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        tvInfoChannel = TextView(this@TvGuideActivity).apply { textSize = 13f; setTextColor(Color.parseColor("#E2E8F0")) }
        tr.addView(tvInfoMeta); tr.addView(pbInfoProgress); tr.addView(tvInfoRemaining); tr.addView(tvInfoChannel)
        mc.addView(tr)

        tvInfoDesc = TextView(this@TvGuideActivity).apply {
            text = "Use D-pad to browse channels and press OK to preview or open fullscreen."
            textSize = 14f; setTextColor(Color.parseColor("#B8C2CC")); maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        }
        mc.addView(tvInfoDesc)
        addView(mc)
    }

    private fun buildGuideGrid() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)

        val lc = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(leftW), -1)
        }
        rulerClock = TextView(this@TvGuideActivity).apply {
            textSize = 13f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#60A5FA"))
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0)
            setBackgroundColor(Color.parseColor("#11161D"))
            layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rulerH))
        }
        lc.addView(rulerClock)
        llLeft = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.VERTICAL }
        svLeft = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false; isFocusable = false; isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(dp(leftW), 0, 1f); addView(llLeft)
        }
        lc.addView(svLeft)
        addView(lc)

        val rc = FrameLayout(this@TvGuideActivity).apply { layoutParams = LinearLayout.LayoutParams(0, -1, 1f) }
        hScroll = HorizontalScrollView(this@TvGuideActivity).apply { isHorizontalScrollBarEnabled = false; isFocusable = false }
        val totalW = dp((24 * 60 * dpMin).toInt())
        val tl = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(totalW, -1)
        }
        tl.addView(TimeRulerView(this@TvGuideActivity, dpMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))
        llRight = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(totalW, -2)
        }
        svRight = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false; isFocusable = false; isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(totalW, 0, 1f); addView(llRight)
        }
        tl.addView(svRight)
        val holder = FrameLayout(this@TvGuideActivity).apply { layoutParams = FrameLayout.LayoutParams(totalW, -1) }
        holder.addView(tl)
        nowLine = View(this@TvGuideActivity).apply {
            isClickable = false; isFocusable = false; setBackgroundColor(Color.parseColor("#93C5FD"))
            layoutParams = FrameLayout.LayoutParams(dp(2), -1).apply { gravity = Gravity.TOP or Gravity.START }
        }
        nowDot = View(this@TvGuideActivity).apply {
            isClickable = false; isFocusable = false
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#BFDBFE")) }
            layoutParams = FrameLayout.LayoutParams(dp(10), dp(10)).apply {
                gravity = Gravity.TOP or Gravity.START; topMargin = dp(rulerH - 5)
            }
        }
        holder.addView(nowLine); holder.addView(nowDot); hScroll.addView(holder); rc.addView(hScroll); addView(rc)
    }
        private fun wireScrollSync() {
        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svRight.scrollTo(svRight.scrollX, y); syncing = false }
            maybeLoadMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svLeft.scrollTo(svLeft.scrollX, y); syncing = false }
            maybeLoadMore(y, svRight)
        }
    }

    private fun sourceName(): String {
        val p = prefs.getPortal() ?: return "Live TV"
        val raw = p.serverUrl.ifBlank { p.m3uUrl }
        val host = raw.substringAfter("://").substringBefore("/").substringBefore("?")
        return host.ifBlank { if (p.mode == "XTREAM") "Xtream" else "M3U" }
    }

    private fun clearPreview() {
        player?.pause()
        inlineItem = null
        previewView.player = null
        previewBox.visibility = View.VISIBLE
    }

    private fun updateInspector(item: MediaItemModel?, p: IptvRepository.GuideProgram?) {
        focusedItem = item
        if (item == null) return
        tvInfoTitle.text = p?.title?.ifBlank { "No information" } ?: "No information"
        tvInfoChannel.text = "${sourceName()} • ${selectedGroup}"
        val now = System.currentTimeMillis()
        if (p != null) {
            val total = (p.endMs - p.startMs).coerceAtLeast(1L)
            tvInfoMeta.text = "${timeFormat.format(Date(p.startMs))} – ${timeFormat.format(Date(p.endMs))}"
            if (now in p.startMs..p.endMs) {
                pbInfoProgress.progress = (((now - p.startMs).coerceIn(0L, total) * 100) / total).toInt()
                tvInfoRemaining.text = "${((p.endMs - now).coerceAtLeast(0L) / 60_000L).coerceAtLeast(1L)} min"
            } else {
                pbInfoProgress.progress = 0
                tvInfoRemaining.text = if (p.startMs > now) "Upcoming" else "Ended"
            }
            tvInfoDesc.text = "Channel: ${item.name}\nOK: preview (again: fullscreen) • Tap upcoming to record"
        } else {
            tvInfoMeta.text = ""; pbInfoProgress.progress = 0; tvInfoRemaining.text = ""
            tvInfoDesc.text = "Channel: ${item.name}"
        }
    }

    private fun highlightChannelRow(bg: GradientDrawable) {
        if (activeChannelBg !== bg) {
            activeChannelBg?.setColor(Color.parseColor("#11161D"))
            activeChannelBg = bg
        }
        bg.setColor(Color.parseColor("#1D3557"))
    }

    private fun rebuild(focusFirst: Boolean) {
        buildRows(focusFirst)
        updateNow()
    }

    private fun buildRows(focusFirst: Boolean) {
        llLeft.removeAllViews(); llRight.removeAllViews()
        activeChannelBg = null
        filteredCount = channels.size
        val (dStart, dEnd) = IptvRepository.getDayBounds(0)
        val now = System.currentTimeMillis()
        val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null
        var firstItem: MediaItemModel? = null
        var firstProgram: IptvRepository.GuideProgram? = null

        channels.take(limit).forEachIndexed { idx, item ->
            val rowBg = GradientDrawable().apply {
                setColor(Color.parseColor("#11161D")); setStroke(dp(1), Color.parseColor("#1F2733"))
            }
            val playing = inlineItem?.streamUrl == item.streamUrl

            val leftRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = rowBg
            }
            leftRow.addView(TextView(this).apply {
                text = (idx + 1).toString(); textSize = 12f; setTextColor(Color.parseColor("#60A5FA"))
                gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(22), -2)
            })
            val logoFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)).apply { rightMargin = dp(8) }
                background = GradientDrawable().apply { setColor(Color.parseColor("#1B2430")); cornerRadius = dp(6).toFloat() }
            }
            val iv = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(-1, -1); scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            val fb = TextView(this).apply {
                text = item.name.substringAfter(":").trim().ifBlank { item.name }.take(3).uppercase()
                textSize = 10f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(-1, -1)
            }
            logoFrame.addView(iv); logoFrame.addView(fb)
            leftRow.addView(logoFrame)
            loadLogo(item.logoUrl, iv, fb)
            leftRow.addView(TextView(this).apply {
                text = item.name; textSize = 13f
                setTextColor(Color.parseColor(if (playing) "#60A5FA" else "#F1F5F9"))
                setTypeface(null, if (playing) Typeface.BOLD else Typeface.NORMAL)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            if (playing) leftRow.addView(TextView(this).apply {
                text = "▶"; textSize = 12f; setTextColor(Color.parseColor("#60A5FA")); setPadding(dp(4), 0, 0, 0)
            })
            llLeft.addView(leftRow)

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }
            val programs = IptvRepository.getProgramsForChannel(item, dStart, dEnd)
                .sortedBy { it.startMs }
                .filter { it.endMs > now && it.startMs < now + 8 * 3600_000L }

            if (programs.isEmpty()) {
                val bg = GradientDrawable().apply { setColor(Color.parseColor("#1C2127")); setStroke(dp(1), Color.parseColor("#0B0F14")) }
                val v = TextView(this).apply {
                    text = "No information"; textSize = 14f; setTextColor(Color.parseColor("#9CA3AF"))
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0)
                    background = bg; isFocusable = true; isFocusableInTouchMode = false
                    setOnFocusChangeListener { view, f ->
                        bg.setColor(Color.parseColor(if (f) "#D1D5DB" else "#1C2127"))
                        setTextColor(Color.parseColor(if (f) "#0B0F14" else "#9CA3AF"))
                        if (f) { highlightChannelRow(rowBg); updateInspector(item, null); view.bringToFront() }
                    }
                    setOnClickListener { onChannelTap(item) }
                }
                row.addView(v, FrameLayout.LayoutParams(totalW, dp(rowH - 2)).apply { topMargin = dp(1) })
                if (firstBlock == null) { firstBlock = v; firstItem = item; firstProgram = null }
            } else {
                programs.forEach { p ->
                    val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                    val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                    val isNow = now in p.startMs..p.endMs
                    val bg = GradientDrawable().apply {
                        setColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127"))
                        setStroke(dp(1), Color.parseColor("#0B0F14"))
                    }
                    val v = TextView(this).apply {
                        text = p.title.ifBlank { "No information" }
                        textSize = 14f; setTextColor(Color.parseColor("#E5E7EB"))
                        gravity = Gravity.CENTER_VERTICAL; maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(12), 0)
                        background = bg; isFocusable = true; isFocusableInTouchMode = false
                        setOnFocusChangeListener { view, f ->
                            bg.setColor(Color.parseColor(if (f) "#D1D5DB" else if (isNow) "#2B3038" else "#1C2127"))
                            setTextColor(Color.parseColor(if (f) "#0B0F14" else "#E5E7EB"))
                            if (f) { highlightChannelRow(rowBg); updateInspector(item, p); view.bringToFront() }
                        }
                        setOnClickListener { onProgramTap(item, p) }
                        setOnLongClickListener { record(item, p); true }
                    }
                    row.addView(v, FrameLayout.LayoutParams(
                        dp(((eMin - sMin).coerceAtLeast(15.0) * dpMin).toInt()).coerceAtLeast(dp(40)),
                        dp(rowH - 2)
                    ).apply { leftMargin = dp((sMin * dpMin).toInt()); topMargin = dp(1) })
                    if (firstBlock == null) { firstBlock = v; firstItem = item; firstProgram = p }
                }
            }
            llRight.addView(row)
        }
        if (firstItem != null) updateInspector(firstItem, firstProgram)
        if (focusFirst && firstBlock != null) llRight.post { firstBlock?.requestFocus() }
    }

    private fun loadLogo(url: String, iv: ImageView, fallback: TextView) {
        if (url.isBlank()) { iv.visibility = View.GONE; fallback.visibility = View.VISIBLE; return }
        iv.tag = url
        Thread {
            val bmp = try {
                val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
                http.newCall(req).execute().use { r ->
                    if (r.isSuccessful) BitmapFactory.decodeStream(r.body?.byteStream()) else null
                }
            } catch (_: Throwable) { null }
            runOnUiThread {
                if (iv.tag == url && bmp != null) {
                    iv.setImageBitmap(bmp); iv.visibility = View.VISIBLE; fallback.visibility = View.GONE
                } else { iv.visibility = View.GONE; fallback.visibility = View.VISIBLE }
            }
        }.start()
    }

    private fun onChannelTap(item: MediaItemModel) {
        if (inlineItem?.streamUrl == item.streamUrl && player != null) openFull(item) else playInline(item)
    }

    private fun onProgramTap(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis()
        if (p.startMs > now) showRecordPrompt(item, p)
        else if (now in p.startMs..p.endMs) onChannelTap(item)
        else Toast.makeText(this, "${p.title} has ended", Toast.LENGTH_SHORT).show()
    }

    private fun showRecordPrompt(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val s = timeFormat.format(Date(p.startMs)); val e = timeFormat.format(Date(p.endMs))
        AlertDialog.Builder(this).setTitle("Record this show?")
            .setMessage("${p.title}\n${item.name}\n$s – $e")
            .setPositiveButton("Record") { _, _ -> record(item, p) }
            .setNeutralButton("Play Channel") { _, _ -> onChannelTap(item) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun record(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis()
        val start = maxOf(now, p.startMs)
        val end = if (p.endMs > start) p.endMs else start + 3600_000L
        RecordingManager.scheduleRecording(this, ScheduledRecording(
            id = "rec_$now", title = "${item.name} - ${p.title}", streamUrl = item.streamUrl,
            startTimeMs = start, endTimeMs = end,
            status = if (start <= now + 2000) "RECORDING" else "SCHEDULED"
        ))
        Toast.makeText(this, "Scheduled: ${p.title}", Toast.LENGTH_SHORT).show()
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        val exo = player ?: buildExo().also { player = it }
        previewView.player = exo
        exo.setMediaItem(MediaItem.fromUri(item.streamUrl))
        exo.prepare(); exo.playWhenReady = true
        inlineItem = item
        rebuild(false)
    }

    private fun buildExo(): ExoPlayer {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("IPTVSmarters/1.0")
            .setConnectTimeoutMs(15000).setReadTimeoutMs(15000)
            .setAllowCrossProtocolRedirects(true)
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory)).build()
    }

    private fun openFull(item: MediaItemModel) {
        launchedFullPlayer = true
        player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", item.streamUrl); putExtra("TITLE", item.name)
            putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls))
        })
    }

    private fun updateNow() {
        rulerClock.text = rulerFormat.format(Calendar.getInstance().time)
        val nowCal = Calendar.getInstance()
        val x = dp(((nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)) * dpMin).toInt()).toFloat()
        nowLine.translationX = x; nowDot.translationX = x - dp(4)
    }

    private fun scrollNow() {
        hScroll.postDelayed({
            val c = Calendar.getInstance()
            val mins = c.get(Calendar.HOUR_OF_DAY) * 60f + c.get(Calendar.MINUTE)
            val nowX = dp((mins * dpMin).toInt())
            hScroll.scrollTo((nowX - hScroll.width / 2).coerceAtLeast(0), 0)
        }, 250)
    }

    private fun maybeLoadMore(y: Int, sv: ScrollView) {
        val child = sv.getChildAt(0) ?: return
        if (!loadingMore && limit < filteredCount && y >= child.height - sv.height - dp(160)) {
            loadingMore = true; limit += 60; buildRows(false)
            sv.post {
                sv.scrollTo(sv.scrollX, y); syncing = true
                if (sv === svLeft) svRight.scrollTo(svRight.scrollX, y) else svLeft.scrollTo(svLeft.scrollX, y)
                syncing = false; loadingMore = false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (launchedFullPlayer) {
            launchedFullPlayer = false
            player?.pause(); inlineItem = null
            previewView.player = null
            rebuild(false)
        }
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
