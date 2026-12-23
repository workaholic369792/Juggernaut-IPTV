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
    private var expandedPortalId: String? = null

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

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        expandedPortalId = prefs.getActivePortalId()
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
                        "MOVIES" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.VOD.name))
                        "SHOWS" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.SERIES.name))
                        "RECORDINGS" -> startActivity(Intent(this, RecordingsActivity::class.java))
                        "SETTINGS" -> startActivity(Intent(this, PortalManagerActivity::class.java))
                        "SEARCH" -> setStage(1, true)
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

    private fun groupNames(): List<String> {
        val out = mutableListOf("Favorites", "All channels")
        channels.map { it.category.ifBlank { "General" } }.distinct().sorted().forEach { out.add(it) }
        return out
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
        val currentExpanded = expandedPortalId ?: activeId
        expandedPortalId = currentExpanded
        val groupsMap = portals.associate { it.id to buildGroupsForPortal(it) }

        val newPanel = TvGuidePanels.buildGroupsPanel(
            act = this,
            portals = portals,
            expandedPortalId = currentExpanded,
            groupsByPortalId = groupsMap,
            selectedGroup = selectedGroup,
            onPortalClick = { portal ->
                if (expandedPortalId == portal.id) {
                    expandedPortalId = null
                    rebuildGroupsPanel()
                } else {
                    expandedPortalId = portal.id
                    if (portal.id != activeId) {
                        loadPortal(portal) { rebuildGroupsPanel() }
                    } else {
                        rebuildGroupsPanel()
                    }
                }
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
        if (stage == 1) {
            newPanel.post { newPanel.requestFocus() }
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

    private fun loadPortal(p: PrefsManager.SavedPortal, onDone: (() -> Unit)? = null) {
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
    private var expandedPortalId: String? = null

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

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        expandedPortalId = prefs.getActivePortalId()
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
                        "MOVIES" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.VOD.name))
                        "SHOWS" -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", ContentType.SERIES.name))
                        "RECORDINGS" -> startActivity(Intent(this, RecordingsActivity::class.java))
                        "SETTINGS" -> startActivity(Intent(this, PortalManagerActivity::class.java))
                        "SEARCH" -> setStage(1, true)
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

    private fun groupNames(): List<String> {
        val out = mutableListOf("Favorites", "All channels")
        channels.map { it.category.ifBlank { "General" } }.distinct().sorted().forEach { out.add(it) }
        return out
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
        val currentExpanded = expandedPortalId ?: activeId
        expandedPortalId = currentExpanded
        val groupsMap = portals.associate { it.id to buildGroupsForPortal(it) }

        val newPanel = TvGuidePanels.buildGroupsPanel(
            act = this,
            portals = portals,
            expandedPortalId = currentExpanded,
            groupsByPortalId = groupsMap,
            selectedGroup = selectedGroup,
            onPortalClick = { portal ->
                if (expandedPortalId == portal.id) {
                    expandedPortalId = null
                    rebuildGroupsPanel()
                } else {
                    expandedPortalId = portal.id
                    if (portal.id != activeId) {
                        loadPortal(portal) { rebuildGroupsPanel() }
                    } else {
                        rebuildGroupsPanel()
                    }
                }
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
        if (stage == 1) {
            newPanel.post { newPanel.requestFocus() }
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

    private fun loadPortal(p: PrefsManager.SavedPortal, onDone: (() -> Unit)? = null) {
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
