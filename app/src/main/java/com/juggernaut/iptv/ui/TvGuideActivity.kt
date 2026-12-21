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
import android.view.KeyEvent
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

    private var stage = 0 // 0 = Full menu, 1 = Slim rail + groups, 2 = Full guide
    private var selectedMenu = "TV"
    private var selectedGroup = "USA FULL HD"
    private var channels: List<MediaItemModel> = emptyList()
    private var limit = 60
    private var filteredCount = 0
    private var syncing = false
    private var loadingMore = false
    private var launchedFullPlayer = false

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
    private var activeChannelBg: GradientDrawable? = null
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    private val timeFmt by lazy { SimpleDateFormat("h:mm a", Locale.US) }
    private val rulerFmt by lazy { SimpleDateFormat("EEE, MMM d, h:mm a", Locale.US) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }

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

        // Listen for D-pad left/right/back to move stages
        rootRow.isFocusableInTouchMode = true
        setStage(0, false)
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
        val showRail = stage < 2
        val showGroups = stage < 2

        menuContainer.visibility = if (showRail) View.VISIBLE else View.GONE
        groupsContainer.visibility = if (showGroups) View.VISIBLE else View.GONE

        menuContainer.removeAllViews()
        if (showRail) {
            menuContainer.addView(TvGuidePanels.buildMenuRail(
                this, collapsed, selectedMenu,
                onSelect = { key ->
                    selectedMenu = key
                    when (key) {
                        "TV" -> { setStage(1, true); rebuild(true) }
                        "MOVIES" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.VOD.name))
                        "SHOWS" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.SERIES.name))
                        "RECORDINGS" -> startActivity(Intent(this, RecordingsActivity::class.java))
                        "SETTINGS" -> startActivity(Intent(this, PortalManagerActivity::class.java))
                        "SEARCH" -> { setStage(1, true) }
                        else -> setStage(1, true)
                    }
                },
                onFocusIn = { if (stage == 2) setStage(1, false) }
            ))
        }

        groupsContainer.removeAllViews()
        if (showGroups) {
            val portals = prefs.getSavedPortals()
            val activeId = prefs.getActivePortalId()
            groupsContainer.addView(TvGuidePanels.buildGroupsPanel(
                this, portals, activeId, groupNames(), selectedGroup,
                onPortalClick = { p -> loadPortal(p) },
                onGroupClick = { g ->
                    selectedGroup = g
                    limit = 60
                    clearPreview()
                    refreshChannels()
                    setStage(2, true)
                },
                onFocusIn = { if (stage == 0 && selectedMenu == "TV") setStage(1, false) }
            ))
        }

        if (requestFocus) {
            if (stage == 1) {
                groupsContainer.post { groupsContainer.getChildAt(0)?.requestFocus() }
            } else if (stage == 2) {
                llRight.post { llRight.getChildAt(0)?.requestFocus() }
            }
        }
    }

    private fun groupNames(): List<String> {
        val out = mutableListOf("Favorites", "All channels")
        channels.map { it.category.ifBlank { "General" } }.distinct().sorted().forEach { out.add(it) }
        return out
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
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                IptvRepository.clearAll()
                IptvRepository.loadAllContent(p.toConfig())
            }
            if (res.isSuccess) {
                channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
                selectedGroup = "All channels"
                limit = 60
                setStage(1, false)
                refreshChannels()
            } else {
                Toast.makeText(this@TvGuideActivity, "Failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun buildInspector() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(164)).apply { bottomMargin = dp(6) }

        previewBox = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(290), -1).apply { rightMargin = dp(14) }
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

        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svRight.scrollTo(svRight.scrollX, y); syncing = false }
            maybeMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svLeft.scrollTo(svLeft.scrollX, y); syncing = false }
            maybeMore(y, svRight)
        }
    }

    private fun rebuild(focusFirst: Boolean) {
        llLeft.removeAllViews(); llRight.removeAllViews()
        activeChannelBg = null
        filteredCount = channels.size
        val (dStart, dEnd) = IptvRepository.getDayBounds(0)
        val now = System.currentTimeMillis()
        val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null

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
                text = item.name; textSize = 13f
                setTextColor(Color.parseColor(if (playing) "#60A5FA" else "#F1F5F9"))
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            llLeft.addView(leftRow)

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }
            val progs = IptvRepository.getProgramsForChannel(item, dStart, dEnd)
                .sortedBy { it.startMs }
                .filter { it.endMs > now && it.startMs < now + 8 * 3600_000L }
            if (progs.isEmpty()) {
                val v = TextView(this).apply {
                    text = "No information"; textSize = 14f; setTextColor(Color.parseColor("#9CA3AF"))
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0)
                    setBackgroundColor(Color.parseColor("#1C2127"))
                    isFocusable = true; isFocusableInTouchMode = false
                    setOnFocusChangeListener { view, f ->
                        if (f) { setStage(2, false); view.setBackgroundColor(Color.parseColor("#D1D5DB")); setTextColor(Color.BLACK) }
                        else { view.setBackgroundColor(Color.parseColor("#1C2127")); setTextColor(Color.parseColor("#9CA3AF")) }
                    }
                    setOnClickListener { setStage(2, false); onChannelTap(item) }
                }
                row.addView(v, FrameLayout.LayoutParams(totalW, dp(rowH - 2)).apply { topMargin = dp(1) })
                if (firstBlock == null) firstBlock = v
            } else {
                progs.forEach { p ->
                    val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                    val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                    val isNow = now in p.startMs..p.endMs
                    val v = TextView(this).apply {
                        text = p.title.ifBlank { "No information" }
                        textSize = 14f; setTextColor(Color.parseColor("#E5E7EB"))
                        gravity = Gravity.CENTER_VERTICAL; maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(12), 0)
                        setBackgroundColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127"))
                        isFocusable = true; isFocusableInTouchMode = false
                        setOnFocusChangeListener { view, f ->
                            if (f) { setStage(2, false); view.setBackgroundColor(Color.parseColor("#D1D5DB")); setTextColor(Color.BLACK) }
                            else { view.setBackgroundColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127")); setTextColor(Color.parseColor("#E5E7EB")) }
                        }
                                                setOnClickListener { setStage(2, false); onProgramTap(item, p) }
                    }
                    row.addView(v, FrameLayout.LayoutParams(
                        dp(((eMin - sMin).coerceAtLeast(15.0) * dpMin).toInt()).coerceAtLeast(dp(40)),
                        dp(rowH - 2)
                    ).apply { leftMargin = dp((sMin * dpMin).toInt()); topMargin = dp(1) })
                    if (firstBlock == null) firstBlock = v
                }
            }
            llRight.addView(row)
        }
        if (focusFirst && firstBlock != null && stage == 2) llRight.post { firstBlock?.requestFocus() }
        updateNow()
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

    private fun onChannelTap(item: MediaItemModel) {
        if (inlineItem?.streamUrl == item.streamUrl && player != null) openFull(item) else playInline(item)
    }

    private fun onProgramTap(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis()
        if (p.startMs > now) {
            AlertDialog.Builder(this).setTitle("Record this show?")
                .setMessage("${p.title}\n${item.name}\n${timeFmt.format(Date(p.startMs))} – ${timeFmt.format(Date(p.endMs))}")
                .setPositiveButton("Record") { _, _ -> record(item, p) }
                .setNeutralButton("Play Channel") { _, _ -> onChannelTap(item) }
                .setNegativeButton("Cancel", null).show()
        } else if (now in p.startMs..p.endMs) onChannelTap(item)
    }

    private fun record(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        Toast.makeText(this, "Recording scheduled: ${p.title}", Toast.LENGTH_SHORT).show()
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
        val c = Calendar.getInstance()
        val x = dp(((c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) * dpMin).toInt()).toFloat()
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

    private fun maybeMore(y: Int, sv: ScrollView) {
        val child = sv.getChildAt(0) ?: return
        if (!loadingMore && limit < filteredCount && y >= child.height - sv.height - dp(140)) {
            loadingMore = true; limit += 60; rebuild(false)
            sv.post { sv.scrollTo(sv.scrollX, y); loadingMore = false }
        }
    }

    override fun onResume() {
        super.onResume()
        if (launchedFullPlayer) {
            launchedFullPlayer = false
            player?.pause(); inlineItem = null; previewView.player = null
            setStage(1, false)
            rebuild(false)
        }
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
