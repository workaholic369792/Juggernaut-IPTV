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
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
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
    private val rulerH = 36

    private var stage = 0
    private var selectedMenu = "TV"
    private var selectedGroup = "All channels"
    private var channels: List<MediaItemModel> = emptyList()
    private var limit = 60
    private var filteredCount = 0
    private var syncing = false
    private var loadingMore = false
    private var launchedFullPlayer = false
    private val expandedPortalIds = mutableSetOf<String>()

    private var timelineStartMs: Long = 0L
    private val timelineHours = 24

    private lateinit var rootRow: LinearLayout
    private lateinit var menuContainer: FrameLayout
    private lateinit var groupsContainer: FrameLayout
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
    private lateinit var pbProgress: ProgressBar
    private lateinit var tvRemaining: TextView
    private lateinit var tvSourceGroup: TextView

    private var player: ExoPlayer? = null
    private var inlineItem: MediaItemModel? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val timeFmt by lazy { SimpleDateFormat("h:mm a", Locale.US) }
    private val rulerFmt by lazy { SimpleDateFormat("EEE, MMM d, h:mm a", Locale.US) }

    private val timeTicker = object : Runnable {
        override fun run() {
            updateNow()
            scrollNow()
            hScroll.postDelayed(this, 60_000)
        }
    }

    private var lastEpgVersion = -1

    private val epgWaitTicker = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (IptvRepository.epgVersion != lastEpgVersion) {
                lastEpgVersion = IptvRepository.epgVersion
                rebuild(false)
                scrollNow()
            }
            hScroll.postDelayed(this, 1500)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        IptvRepository.init(applicationContext)
        prefs = PrefsManager(this)
        expandedPortalIds.clear()
        prefs.getActivePortalId()?.let { expandedPortalIds.add(it) }
        channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        timelineStartMs = System.currentTimeMillis() - 4 * 3600_000L

        rootRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#0B0F14"))
        }
        menuContainer = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-2, -1) }
        groupsContainer = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-2, -1) }
        rootRow.addView(menuContainer)
        rootRow.addView(groupsContainer)

        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }
        main.addView(buildInspector())
        main.addView(buildGrid())
        rootRow.addView(main)
        setContentView(rootRow)

        setStage(0, false)
        rebuild(false)
        scrollNow()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    stage == 2 -> setStage(1, true)
                    stage == 1 -> setStage(0, true)
                    else -> finish()
                }
            }
        })
    }

    private fun setStage(newStage: Int, requestFocus: Boolean) {
        stage = newStage.coerceIn(0, 2)
        val collapsed = stage > 0
        val showPanels = stage < 2

        menuContainer.visibility = if (showPanels) View.VISIBLE else View.GONE
        groupsContainer.visibility = if (showPanels) View.VISIBLE else View.GONE

        menuContainer.removeAllViews()
        if (showPanels) {
            menuContainer.addView(TvGuidePanels.buildMenuRail(
                this, collapsed, selectedMenu,
                onSelect = { key ->
                    selectedMenu = key
                    when (key) {
                        "TV" -> { setStage(1, true); rebuild(true) }
                        "SPORTS" -> startActivity(Intent(this, SportsActivity::class.java))
                        "MOVIES" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.VOD.name))
                        "SHOWS" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.SERIES.name))
                        "RECORDINGS" -> startActivity(Intent(this, RecordingsActivity::class.java))
                        "MY_LIST" -> setStage(1, true)
                        "SEARCH" -> setStage(1, true)
                        "SETTINGS" -> startActivity(Intent(this, PortalManagerActivity::class.java))
                        else -> setStage(1, true)
                    }
                },
                onFocusIn = { if (stage == 2) setStage(1, false) }
            ))
        }

        if (showPanels) {
            rebuildGroupsPanel()
        } else {
            groupsContainer.removeAllViews()
        }

        if (requestFocus) {
            if (stage == 1) groupsContainer.post { groupsContainer.getChildAt(0)?.requestFocus() }
            else if (stage == 2) llRight.post { llRight.getChildAt(0)?.requestFocus() }
        }
    }

    private fun buildGroupsForPortal(portal: PrefsManager.SavedPortal): List<String> {
        val isActive = portal.id == prefs.getActivePortalId()
        val selected = prefs.getSelectedGroups(ContentType.LIVE.name)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val loaded = if (isActive) {
            channels.map { it.category.ifBlank { "General" }.trim() }.distinct()
        } else {
            emptyList()
        }

        val merged = if (selected.isNotEmpty()) selected else loaded.sorted()
        return buildList {
            add("Favorites")
            add("All channels")
            addAll(merged.filterNot {
                it.equals("Favorites", ignoreCase = true) || it.equals("All channels", ignoreCase = true)
            })
        }
    }

    private fun rebuildGroupsPanel() {
        val portals = prefs.getSavedPortals()
        val activeId = prefs.getActivePortalId()
        val groupsMap = portals.associate { it.id to buildGroupsForPortal(it) }

        val newPanel = TvGuidePanels.buildGroupsPanel(
            act = this,
            portals = portals,
            expandedPortalIds = expandedPortalIds,
            activePortalId = activeId,
            groupsByPortalId = groupsMap,
            selectedGroup = selectedGroup,
            onPortalClick = { portal ->
                if (expandedPortalIds.contains(portal.id)) {
                    expandedPortalIds.remove(portal.id)
                } else {
                    expandedPortalIds.add(portal.id)
                }
                rebuildGroupsPanel()
            },
            onGroupClick = { portal, group ->
                selectedGroup = group
                limit = 60
                clearPreview()
                if (portal.id != activeId) {
                    loadPortal(portal) {
                        refreshChannels()
                        setStage(2, true)
                        rebuildGroupsPanel()
                    }
                } else {
                    refreshChannels()
                    setStage(2, true)
                    rebuildGroupsPanel()
                }
            },
            onFocusIn = { if (stage == 0 && selectedMenu == "TV") setStage(1, false) },
            onEditGroups = { portal ->
                prefs.setActivePortalId(portal.id)
                prefs.savePortal(portal.toConfig())
                startActivity(Intent(this, GroupPickerActivity::class.java)
                    .putExtra("RETURN_TO_CALLER", true))
            }
        )

        groupsContainer.removeAllViews()
        groupsContainer.addView(newPanel)
        if (stage == 1) newPanel.post { newPanel.requestFocus() }
    }

    private fun refreshChannels() {
        IptvRepository.ensureBackupEpgForGroup(selectedGroup)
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

    private fun loadPortal(p: PrefsManager.SavedPortal, onDone: (() -> Unit)? = null) {
        prefs.setActivePortalId(p.id)
        prefs.savePortal(p.toConfig())
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                IptvRepository.clearAll()
                IptvRepository.loadAllContent(p.toConfig())
            }
            if (res.isSuccess) {
                val saved = prefs.getSelectedGroups(ContentType.LIVE.name)
                if (saved.isNotEmpty()) IptvRepository.applyGroupFilter(saved)
                channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
                selectedGroup = "All channels"
                limit = 60
                setStage(1, false)
                refreshChannels()
                lastEpgVersion = -1
                hScroll.removeCallbacks(epgWaitTicker)
                hScroll.post(epgWaitTicker)
                onDone?.invoke()
            } else {
                Toast.makeText(this@TvGuideActivity, "Failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun buildInspector() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(150)).apply { bottomMargin = dp(6) }

        previewBox = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(270), -1).apply { rightMargin = dp(14) }
            background = GradientDrawable().apply {
                setColor(Color.BLACK); setStroke(dp(1), Color.parseColor("#2A3340")); cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { openFull(inlineItem) }
        }
        previewView = PlayerView(this@TvGuideActivity).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -1); useController = false
        }
        previewBox.addView(previewView)
        addView(previewBox)

        val col = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }
        tvInfoTitle = TextView(this@TvGuideActivity).apply {
            text = "No information"; textSize = 20f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(tvInfoTitle)

        val metaRow = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        tvInfoMeta = TextView(this@TvGuideActivity).apply { textSize = 13f; setTextColor(Color.parseColor("#CBD5E1")) }
        pbProgress = ProgressBar(this@TvGuideActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(Color.parseColor("#60A5FA"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#253244"))
            layoutParams = LinearLayout.LayoutParams(dp(80), dp(6)).apply { leftMargin = dp(10); rightMargin = dp(10) }
        }
        tvRemaining = TextView(this@TvGuideActivity).apply {
            textSize = 13f; setTextColor(Color.parseColor("#94A3B8")); layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        tvSourceGroup = TextView(this@TvGuideActivity).apply {
            textSize = 13f; setTextColor(Color.parseColor("#E2E8F0"))
        }
        metaRow.addView(tvInfoMeta); metaRow.addView(pbProgress); metaRow.addView(tvRemaining); metaRow.addView(tvSourceGroup)
        col.addView(metaRow)
        addView(col)
    }

    private fun buildGrid() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)

        val lc = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(dp(leftW), -1)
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
        hScroll = HorizontalScrollView(this@TvGuideActivity).apply {
            isHorizontalScrollBarEnabled = false; isFocusable = false
        }
        val totalW = dp((timelineHours * 60 * dpMin).toInt())
        val tl = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(totalW, -1)
        }
        tl.addView(TimeRulerView(this@TvGuideActivity, dpMin, timelineStartMs), LinearLayout.LayoutParams(totalW, dp(rulerH)))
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

        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svRight.scrollTo(svRight.scrollX, y); syncing = false }
            maybeMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svLeft.scrollTo(svLeft.scrollX, y); syncing = false }
            maybeMore(y, svRight)
        }
    }
        private fun fillGuideGaps(
        channelId: String,
        progs: List<IptvRepository.GuideProgram>,
        dStart: Long,
        dEnd: Long,
        pastCutoff: Long,
        futureCutoff: Long
    ): List<IptvRepository.GuideProgram> {
        val out = mutableListOf<IptvRepository.GuideProgram>()
        val windowStart = maxOf(dStart, pastCutoff)
        val windowEnd = minOf(dEnd, futureCutoff)
        if (windowEnd <= windowStart) return progs

        var cursor = windowStart
        progs.sortedBy { it.startMs }.forEach { p ->
            val s = p.startMs.coerceIn(windowStart, windowEnd)
            val e = p.endMs.coerceIn(windowStart, windowEnd)
            if (e <= s) return@forEach

            if (s > cursor) {
                out.add(IptvRepository.GuideProgram(
                    channelId = channelId,
                    title = "No information",
                    startMs = cursor,
                    endMs = s
                ))
            }
            out.add(p.copy(
                startMs = maxOf(p.startMs, cursor),
                endMs = p.endMs
            ))
            cursor = maxOf(cursor, e)
        }

        if (cursor < windowEnd) {
            out.add(IptvRepository.GuideProgram(
                channelId = channelId,
                title = "No information",
                startMs = cursor,
                endMs = windowEnd
            ))
        }
        return out
    }

    private fun rebuild(focusFirst: Boolean) {
        llLeft.removeAllViews(); llRight.removeAllViews()
        filteredCount = channels.size
        val dStart = timelineStartMs
        val dEnd = dStart + timelineHours * 3600_000L
        val now = System.currentTimeMillis()
        val pastCutoff = now - 4 * 3600_000L
        val futureCutoff = now + (timelineHours - 4) * 3600_000L
        val totalW = dp((timelineHours * 60 * dpMin).toInt())
        var firstBlock: View? = null

        channels.take(limit).forEachIndexed { idx, item ->
            val leftRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#11161D")); setStroke(dp(1), Color.parseColor("#1F2733"))
                }
            }
            leftRow.addView(TextView(this).apply {
                text = (idx + 1).toString(); textSize = 12f; setTextColor(Color.parseColor("#60A5FA"))
                gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(dp(22), -2)
            })
            val logoFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(32)).apply { rightMargin = dp(8) }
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
            logoFrame.addView(iv); logoFrame.addView(fb); leftRow.addView(logoFrame)
            loadLogo(item.logoUrl, iv, fb)
            leftRow.addView(TextView(this).apply {
                text = item.name; textSize = 13f; setTextColor(Color.parseColor("#F1F5F9"))
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            llLeft.addView(leftRow)

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }
            val rawProgs = IptvRepository.getProgramsForChannel(item, dStart, dEnd)
                .sortedBy { it.startMs }
            val displayProgs = fillGuideGaps(item.id, rawProgs, dStart, dEnd, pastCutoff, futureCutoff)

            displayProgs.forEach { p ->
                val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, (timelineHours * 60).toDouble())
                val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, (timelineHours * 60).toDouble())
                val isNow = now in p.startMs..p.endMs
                val isPast = p.endMs <= now
                val durMins = eMin - sMin
                val blockW = dp(((durMins.coerceAtLeast(15.0)) * dpMin).toInt()).coerceAtLeast(dp(30))

                val baseBg = Color.parseColor(when {
                    isPast -> "#14181F"
                    isNow -> "#2B3038"
                    else -> "#1C2127"
                })
                val baseTextColor = Color.parseColor(if (isPast) "#5B6573" else "#E5E7EB")

                val block = FrameLayout(this).apply {
                    layoutParams = FrameLayout.LayoutParams(blockW, dp(rowH - 2)).apply {
                        leftMargin = dp((sMin * dpMin).toInt()); topMargin = dp(1)
                    }
                    setBackgroundColor(baseBg)
                    isFocusable = !isPast
                    isFocusableInTouchMode = false
                }

                val titleText = p.title.ifBlank { "No information" }
                val childTexts = mutableListOf<TextView>()

                fun addChunk(startOffsetMin: Double, chunkMins: Double) {
                    val chunkW = dp(((chunkMins.coerceAtLeast(15.0)) * dpMin).toInt()).coerceAtLeast(dp(30))
                    val tv = TextView(this).apply {
                        text = titleText
                        textSize = 14f
                        setTextColor(baseTextColor)
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(12), 0, dp(12), 0)
                        isFocusable = false
                        isClickable = false
                        layoutParams = FrameLayout.LayoutParams(chunkW, -1).apply {
                            leftMargin = dp((startOffsetMin * dpMin).toInt())
                        }
                    }
                    childTexts.add(tv)
                    block.addView(tv)
                }

                // Short programs: normal single title.
                // Long programs (> 75 min): repeat the title every 60 min so scrolling to "now" never shows a blank block.
                if (durMins <= 75.0) {
                    addChunk(0.0, durMins)
                } else {
                    var off = 0.0
                    while (off < durMins) {
                        val chunk = minOf(60.0, durMins - off)
                        addChunk(off, chunk)
                        off += 60.0
                    }
                }

                if (!isPast) {
                    block.setOnFocusChangeListener { _, f ->
                        if (f) {
                            setStage(2, false)
                            block.setBackgroundColor(Color.parseColor("#D1D5DB"))
                            childTexts.forEach { it.setTextColor(Color.BLACK) }
                        } else {
                            block.setBackgroundColor(baseBg)
                            childTexts.forEach { it.setTextColor(baseTextColor) }
                        }
                    }
                    block.setOnClickListener {
                        setStage(2, false)
                        onProgramTap(item, p)
                    }
                    if (firstBlock == null) firstBlock = block
                }

                row.addView(block)
            }
            llRight.addView(row)
        }
        if (focusFirst && firstBlock != null && stage == 2) llRight.post { firstBlock?.requestFocus() }
        updateNow()
        updateDefaultInspector()
    }

    private fun updateDefaultInspector() {
        if (inlineItem != null) return
        val item = channels.firstOrNull() ?: return
        val now = System.currentTimeMillis()
        val current = IptvRepository.getProgramsForChannel(item, now - 4 * 3600_000L, now + 8 * 3600_000L)
            .firstOrNull { now in it.startMs..it.endMs }
        tvInfoTitle.text = current?.title?.ifBlank { item.name } ?: item.name
        tvSourceGroup.text = selectedGroup
        if (current != null) {
            tvInfoMeta.text = "${timeFmt.format(Date(current.startMs))} – ${timeFmt.format(Date(current.endMs))}"
            val total = (current.endMs - current.startMs).coerceAtLeast(1L)
            val remain = (current.endMs - now).coerceAtLeast(0L)
            val pct = ((now - current.startMs) * 100 / total).toInt().coerceIn(0, 100)
            pbProgress.progress = pct
            tvRemaining.text = "${remain / 60_000} min"
        } else {
            tvInfoMeta.text = ""
            pbProgress.progress = 0
            tvRemaining.text = ""
        }
    }

    private fun loadLogo(url: String, iv: ImageView, fb: TextView) {
        if (url.isBlank()) { iv.visibility = View.GONE; fb.visibility = View.VISIBLE; return }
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
                    iv.setImageBitmap(bmp); iv.visibility = View.VISIBLE; fb.visibility = View.GONE
                } else { iv.visibility = View.GONE; fb.visibility = View.VISIBLE }
            }
        }.start()
    }

    private fun clearPreview() {
        player?.pause(); inlineItem = null; previewView.player = null
    }

    private fun onProgramTap(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis()
        if (p.startMs > now) {
            AlertDialog.Builder(this).setTitle("Record this show?")
                .setMessage("${p.title}\n${item.name}\n${timeFmt.format(Date(p.startMs))} – ${timeFmt.format(Date(p.endMs))}")
                .setPositiveButton("Record") { _, _ -> Toast.makeText(this, "Recording scheduled: ${p.title}", Toast.LENGTH_SHORT).show() }
                .setNeutralButton("Play Channel") { _, _ -> playInline(item) }
                .setNegativeButton("Cancel", null).show()
        } else if (now in p.startMs..p.endMs) {
            playInline(item)
        }
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        val exo = player ?: buildExo().also { player = it }
        previewView.player = exo
        exo.setMediaItem(MediaItem.fromUri(item.streamUrl))
        exo.prepare(); exo.playWhenReady = true
        inlineItem = item
        tvInfoTitle.text = item.name
        tvSourceGroup.text = selectedGroup

        val now = System.currentTimeMillis()
        val current = IptvRepository.getProgramsForChannel(item, now - 4 * 3600_000L, now + 8 * 3600_000L)
            .firstOrNull { now in it.startMs..it.endMs }
        if (current != null) {
            tvInfoMeta.text = "${timeFmt.format(Date(current.startMs))} – ${timeFmt.format(Date(current.endMs))}"
            val total = (current.endMs - current.startMs).coerceAtLeast(1L)
            val remain = (current.endMs - now).coerceAtLeast(0L)
            val pct = ((now - current.startMs) * 100 / total).toInt().coerceIn(0, 100)
            pbProgress.progress = pct
            tvRemaining.text = "${remain / 60_000} min"
        } else {
            tvInfoMeta.text = ""
            pbProgress.progress = 0
            tvRemaining.text = ""
        }
    }

    private fun buildExo(): ExoPlayer {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("IPTVSmarters/1.0")
            .setConnectTimeoutMs(15000).setReadTimeoutMs(15000)
            .setAllowCrossProtocolRedirects(true)
        return ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory)).build()
    }

    private fun openFull(item: MediaItemModel?) {
        if (item == null) return
        launchedFullPlayer = true
        player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", item.streamUrl); putExtra("TITLE", item.name)
        })
    }

    private fun updateNow() {
        rulerClock.text = rulerFmt.format(Calendar.getInstance().time)
        val now = System.currentTimeMillis()
        val minsFromStart = ((now - timelineStartMs) / 60_000.0).coerceIn(0.0, (timelineHours * 60).toDouble())
        val x = dp((minsFromStart * dpMin).toInt()).toFloat()
        nowLine.translationX = x
        nowDot.translationX = x - dp(4)
    }

    private fun scrollNow(attempt: Int = 0) {
        if (hScroll.width <= 0) {
            if (attempt < 20) hScroll.postDelayed({ scrollNow(attempt + 1) }, 100)
            return
        }
        val now = System.currentTimeMillis()
        val minsFromStart = ((now - timelineStartMs) / 60_000.0).coerceIn(0.0, (timelineHours * 60).toDouble())
        val nowX = dp((minsFromStart * dpMin).toInt()).toFloat()
        val anchorFraction = 0.38f
        val target = (nowX - hScroll.width * anchorFraction).toInt().coerceAtLeast(0)
        hScroll.scrollTo(target, 0)
    }

    private fun maybeMore(y: Int, sv: ScrollView) {
        val child = sv.getChildAt(0) ?: return
        if (!loadingMore && limit < filteredCount && y >= child.height - sv.height - dp(140)) {
            loadingMore = true; limit += 60; rebuild(false)
            sv.post { sv.scrollTo(sv.scrollX, y); loadingMore = false }
        }
    }

    override fun onResume() {
        super.onResume()
        val now = System.currentTimeMillis()
        if (now - timelineStartMs > 8 * 3600_000L) {
            timelineStartMs = now - 4 * 3600_000L
        }
        val saved = prefs.getSelectedGroups(ContentType.LIVE.name)
        if (saved.isNotEmpty()) IptvRepository.applyGroupFilter(saved)
        val updated = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        if (updated.size != channels.size || updated.map { it.streamUrl } != channels.map { it.streamUrl }) {
            channels = updated; limit = 60
            if (stage < 2) setStage(stage, false)
            rebuild(false)
            scrollNow()
        } else if (stage < 2) {
            rebuildGroupsPanel()
            if (llLeft.childCount == 0) rebuild(false)
        }
        if (launchedFullPlayer) {
            launchedFullPlayer = false
            player?.pause(); inlineItem = null; previewView.player = null
            setStage(1, false)
            rebuild(false)
            scrollNow()
        }
        hScroll.removeCallbacks(timeTicker)
        hScroll.post(timeTicker)
        lastEpgVersion = -1
        hScroll.removeCallbacks(epgWaitTicker)
        hScroll.post(epgWaitTicker)
    }

    override fun onPause() {
        super.onPause()
        hScroll.removeCallbacks(timeTicker)
        hScroll.removeCallbacks(epgWaitTicker)
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
