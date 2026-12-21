package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.recording.RecordingManager
import com.juggernaut.iptv.recording.ScheduledRecording
import java.text.SimpleDateFormat
import java.util.*

class TvGuideActivity : AppCompatActivity() {
    private lateinit var prefs: PrefsManager
    private val dpMin = 3.2f
    private val leftW = 210
    private val rowH = 54
    private val rulerH = 38

    private var channels: List<MediaItemModel> = emptyList()
    private var group = "ALL"
    private var dayOff = 0
    private var query = ""
    private var limit = 60
    private var filteredCount = 0
    private var syncing = false
    private var loadingMore = false
    private var launchedFullPlayer = false

    private lateinit var llGroups: LinearLayout
    private lateinit var llDates: LinearLayout
    private lateinit var llLeft: LinearLayout
    private lateinit var llRight: LinearLayout
    private lateinit var svLeft: ScrollView
    private lateinit var svRight: ScrollView
    private lateinit var hScroll: HorizontalScrollView
    private lateinit var nowLine: View
    private lateinit var nowDot: View
    private lateinit var rulerClock: TextView

    private lateinit var previewView: PlayerView
    private lateinit var tvInfoTitle: TextView
    private lateinit var tvInfoMeta: TextView
    private lateinit var pbInfoProgress: ProgressBar
    private lateinit var tvInfoRemaining: TextView
    private lateinit var tvInfoChannel: TextView
    private lateinit var tvInfoEpisode: TextView
    private lateinit var tvInfoDesc: TextView

    private var player: ExoPlayer? = null
    private var inlineItem: MediaItemModel? = null
    private var focusedItem: MediaItemModel? = null
    private var focusedProgram: IptvRepository.GuideProgram? = null
    private var activeChannelBg: GradientDrawable? = null

    private val timeFormat by lazy { SimpleDateFormat("h:mm a", Locale.US) }
    private val rulerFormat by lazy { SimpleDateFormat("EEE, MMM d, h:mm a", Locale.US) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F14"))
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }

        root.addView(buildTopInspector())
        root.addView(buildCompactToolbar())
        root.addView(buildGuideGrid())
        setContentView(root)

        wireScrollSync()
        rebuild(true)
        scrollNow()
    }

    private fun buildTopInspector(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(176)).apply { bottomMargin = dp(8) }

        val previewFrame = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(300), -1).apply { rightMargin = dp(16) }
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                setStroke(dp(1), Color.parseColor("#2A3340"))
            }
        }
        previewView = PlayerView(this@TvGuideActivity).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            useController = false
        }
        previewFrame.addView(previewView)
        previewFrame.addView(TextView(this@TvGuideActivity).apply {
            text = "OK: Fullscreen"
            textSize = 10f
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#99000000"))
                cornerRadius = dp(4).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(dp(6), dp(6), dp(6), dp(6))
            }
        })
        previewFrame.setOnClickListener { (focusedItem ?: inlineItem)?.let { openFull(it) } }
        addView(previewFrame)

        val metaCol = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }

        val headerRow = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvInfoTitle = TextView(this@TvGuideActivity).apply {
            text = "Select a program"
            textSize = 22f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        headerRow.addView(tvInfoTitle)
        headerRow.addView(TextView(this@TvGuideActivity).apply {
            text = "☆"
            textSize = 20f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(8), 0, dp(2), 0)
        })
        metaCol.addView(headerRow)

        val timingRow = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
        }
        tvInfoMeta = TextView(this@TvGuideActivity).apply {
            text = ""
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        pbInfoProgress = ProgressBar(this@TvGuideActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#60A5FA"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#253244"))
            layoutParams = LinearLayout.LayoutParams(dp(90), dp(6)).apply {
                leftMargin = dp(10)
                rightMargin = dp(10)
            }
        }
        tvInfoRemaining = TextView(this@TvGuideActivity).apply {
            text = ""
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        tvInfoChannel = TextView(this@TvGuideActivity).apply {
            text = ""
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        timingRow.addView(tvInfoMeta)
        timingRow.addView(pbInfoProgress)
        timingRow.addView(tvInfoRemaining)
        timingRow.addView(tvInfoChannel)
        metaCol.addView(timingRow)

        tvInfoEpisode = TextView(this@TvGuideActivity).apply {
            text = ""
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }
        metaCol.addView(tvInfoEpisode)

        tvInfoDesc = TextView(this@TvGuideActivity).apply {
            text = "Use D-pad to browse channels and press OK to preview or open fullscreen. Long-press to record."
            textSize = 14f
            setTextColor(Color.parseColor("#B8C2CC"))
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }
        }
        metaCol.addView(tvInfoDesc)

        addView(metaCol)
    }

    private fun buildCompactToolbar(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) }

        llGroups = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.HORIZONTAL }
        llDates = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.HORIZONTAL }

        addView(hWrap(llGroups).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        addView(hWrap(llDates).apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) } })
        addView(btn("🔍") { search() })
        addView(btn("Now") { dayOff = 0; rebuild(true); scrollNow() })
    }

    private fun buildGuideGrid(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)

        val leftCol = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(leftW), -1)
        }
        rulerClock = TextView(this@TvGuideActivity).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            setBackgroundColor(Color.parseColor("#11161D"))
            layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rulerH))
        }
        leftCol.addView(rulerClock)

        llLeft = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.VERTICAL }
        svLeft = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(dp(leftW), 0, 1f)
            addView(llLeft)
        }
        leftCol.addView(svLeft)
        addView(leftCol)

        val rightCol = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }
        hScroll = HorizontalScrollView(this@TvGuideActivity).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
        }
        val totalW = dp((24 * 60 * dpMin).toInt())
        val timeline = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -1)
        }
        timeline.addView(TimeRulerView(this@TvGuideActivity, dpMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))

        llRight = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -2)
        }
        svRight = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(totalW, 0, 1f)
            addView(llRight)
        }
        timeline.addView(svRight)

        val holder = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = FrameLayout.LayoutParams(totalW, -1)
        }
        holder.addView(timeline)

        nowLine = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            setBackgroundColor(Color.parseColor("#93C5FD"))
            layoutParams = FrameLayout.LayoutParams(dp(2), -1).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }
        nowDot = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#BFDBFE"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(10), dp(10)).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = dp(rulerH - 5)
            }
        }
        holder.addView(nowLine)
        holder.addView(nowDot)

        hScroll.addView(holder)
        rightCol.addView(hScroll)
        addView(rightCol)
    }

    private fun wireScrollSync() {
        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svRight.scrollTo(svRight.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svLeft.scrollTo(svLeft.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svRight)
        }
    }

    private fun highlightChannelRow(bg: GradientDrawable) {
        if (activeChannelBg !== bg) {
            activeChannelBg?.setColor(Color.parseColor("#11161D"))
            activeChannelBg = bg
        }
        bg.setColor(Color.parseColor("#1D3557"))
    }

    private fun updateInspector(item: MediaItemModel, program: IptvRepository.GuideProgram?) {
        focusedItem = item
        focusedProgram = program
        val now = System.currentTimeMillis()

        tvInfoTitle.text = program?.title?.ifBlank { item.name } ?: item.name
        tvInfoChannel.text = "${item.category.ifBlank { "Live" }} • ${item.name}"

        if (program != null) {
            val totalMs = (program.endMs - program.startMs).coerceAtLeast(1L)
            val elapsedMs = (now - program.startMs).coerceIn(0L, totalMs)
            val remMins = ((program.endMs - now).coerceAtLeast(0L) / 60_000L).coerceAtLeast(1L)
            tvInfoMeta.text = "${timeFormat.format(Date(program.startMs))} – ${timeFormat.format(Date(program.endMs))}"
            pbInfoProgress.progress = ((elapsedMs * 100) / totalMs).toInt()
            tvInfoRemaining.text = "$remMins min"
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Long-press OK to schedule a recording for ${program.title}."
        } else {
            tvInfoMeta.text = "No EPG data"
            pbInfoProgress.progress = 0
            tvInfoRemaining.text = ""
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Press OK to preview or open ${item.name}."
        }
    }

    private fun buildRows(focusFirst: Boolean) {
        val q = query.trim().lowercase()
        val list = channels.filter {
            (group == "ALL" || it.category.ifBlank { "General" } == group) &&
                (q.isEmpty() || it.name.lowercase().contains(q))
        }
        filteredCount = list.size

        llLeft.removeAllViews()
        llRight.removeAllViews()
        activeChannelBg = null

        val (dStart, dEnd) = IptvRepository.getDayBounds(dayOff)
        val now = System.currentTimeMillis()
        val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null
        var firstItem: MediaItemModel? = null
        var firstProgram: IptvRepository.GuideProgram? = null

        list.take(limit).forEach { item ->
            val channelRowBg = GradientDrawable().apply {
                setColor(Color.parseColor("#11161D"))
                setStroke(dp(1), Color.parseColor("#1F2733"))
            }
            llLeft.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(2), dp(8), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = channelRowBg
                addView(TextView(this@TvGuideActivity).apply {
                    text = badgeText(item.name)
                    textSize = 10f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E3A8A"))
                        cornerRadius = dp(6).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)).apply { rightMargin = dp(8) }
                })
                addView(TextView(this@TvGuideActivity).apply {
                    text = item.name
                    textSize = 13f
                    setTextColor(Color.parseColor("#F1F5F9"))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                })
            })

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }

            val programs = IptvRepository.getProgramsForChannel(item, dStart, dEnd).sortedBy { it.startMs }
            if (programs.isEmpty()) {
                val emptyBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#171C22"))
                    setStroke(dp(1), Color.parseColor("#0B0F14"))
                }
                val emptyView = TextView(this).apply {
                    text = "No information"
                    textSize = 13f
                    setTextColor(Color.parseColor("#9CA3AF"))
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), 0, dp(12), 0)
                    background = emptyBg
                    isFocusable = true
                    isFocusableInTouchMode = false
                    setOnFocusChangeListener { v, focused ->
                        emptyBg.setColor(Color.parseColor(if (focused) "#D1D5DB" else "#171C22"))
                        setTextColor(Color.parseColor(if (focused) "#0B0F14" else "#9CA3AF"))
                        if (focused) {
                            highlightChannelRow(channelRowBg)
                            updateInspector(item, null)
                            v.bringToFront()
                        }
                    }
                    setOnClickListener { onChannelTap(item) }
                }
                row.addView(emptyView, FrameLayout.LayoutParams(totalW, dp(rowH - 2)).apply { topMargin = dp(1) })
                if (firstBlock == null) {
                    firstBlock = emptyView
                    firstItem = item
                    firstProgram = null
                }
            } else {
                programs.forEach { p ->
                    val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                    val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                    val dur = (eMin - sMin).coerceAtLeast(15.0)
                    val isNow = dayOff == 0 && now in p.startMs..p.endMs

                    val bg = GradientDrawable().apply {
                        setColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127"))
                        setStroke(dp(1), Color.parseColor("#0B0F14"))
                    }
                    val block = TextView(this).apply {
                        text = p.title
                        textSize = 14f
                        setTextColor(Color.parseColor("#E5E7EB"))
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(12), 0, dp(12), 0)
                        background = uideActivity).apply { orientation = LinearLayout.VERTICAL }
        svLeft = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(dp(leftW), 0, 1f)
            addView(llLeft)
        }
        leftCol.addView(svLeft)
        addView(leftCol)

        val rightCol = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }
        hScroll = HorizontalScrollView(this@TvGuideActivity).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
        }
        val totalW = dp((24 * 60 * dpMin).toInt())
        val timeline = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -1)
        }
        timeline.addView(TimeRulerView(this@TvGuideActivity, dpMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))

        llRight = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -2)
        }
        svRight = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(totalW, 0, 1f)
            addView(llRight)
        }
        timeline.addView(svRight)

        val holder = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = FrameLayout.LayoutParams(totalW, -1)
        }
        holder.addView(timeline)

        nowLine = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            setBackgroundColor(Color.parseColor("#93C5FD"))
            layoutParams = FrameLayout.LayoutParams(dp(2), -1).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }
        nowDot = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#BFDBFE"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(10), dp(10)).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = dp(rulerH - 5)
            }
        }
        holder.addView(nowLine)
        holder.addView(nowDot)

        hScroll.addView(holder)
        rightCol.addView(hScroll)
        addView(rightCol)
    }

    private fun wireScrollSync() {
        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svRight.scrollTo(svRight.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svLeft.scrollTo(svLeft.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svRight)
        }
    }

    private fun highlightChannelRow(bg: GradientDrawable) {
        if (activeChannelBg !== bg) {
            activeChannelBg?.setColor(Color.parseColor("#11161D"))
            activeChannelBg = bg
        }
        bg.setColor(Color.parseColor("#1D3557"))
    }

    private fun updateInspector(item: MediaItemModel, program: IptvRepository.GuideProgram?) {
        focusedItem = item
        focusedProgram = program
        val now = System.currentTimeMillis()

        tvInfoTitle.text = program?.title?.ifBlank { item.name } ?: item.name
        tvInfoChannel.text = "${item.category.ifBlank { "Live" }} • ${item.name}"

        if (program != null) {
            val totalMs = (program.endMs - program.startMs).coerceAtLeast(1L)
            val elapsedMs = (now - program.startMs).coerceIn(0L, totalMs)
            val remMins = ((program.endMs - now).coerceAtLeast(0L) / 60_000L).coerceAtLeast(1L)
            tvInfoMeta.text = "${timeFormat.format(Date(program.startMs))} – ${timeFormat.format(Date(program.endMs))}"
            pbInfoProgress.progress = ((elapsedMs * 100) / totalMs).toInt()
            tvInfoRemaining.text = "$remMins min"
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Long-press OK to schedule a recording for ${program.title}."
        } else {
            tvInfoMeta.text = "No EPG data"
            pbInfoProgress.progress = 0
            tvInfoRemaining.text = ""
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Press OK to preview or open ${item.name}."
        }
    }

    private fun buildRows(focusFirst: Boolean) {
        val q = query.trim().lowercase()
        val list = channels.filter {
            (group == "ALL" || it.category.ifBlank { "General" } == group) &&
                (q.isEmpty() || it.name.lowercase().contains(q))
        }
        filteredCount = list.size

        llLeft.removeAllViews()
        llRight.removeAllViews()
        activeChannelBg = null

        val (dStart, dEnd) = IptvRepository.getDayBounds(dayOff)
        val now = System.currentTimeMillis()
        val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null
        var firstItem: MediaItemModel? = null
        var firstProgram: IptvRepository.GuideProgram? = null

        list.take(limit).forEach { item ->
            val channelRowBg = GradientDrawable().apply {
                setColor(Color.parseColor("#11161D"))
                setStroke(dp(1), Color.parseColor("#1F2733"))
            }
            llLeft.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(2), dp(8), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = channelRowBg
                addView(TextView(this@TvGuideActivity).apply {
                    text = badgeText(item.name)
                    textSize = 10f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E3A8A"))
                        cornerRadius = dp(6).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)).apply { rightMargin = dp(8) }
                })
                addView(TextView(this@TvGuideActivity).apply {
                    text = item.name
                    textSize = 13f
                    setTextColor(Color.parseColor("#F1F5F9"))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                })
            })

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }

            val programs = IptvRepository.getProgramsForChannel(item, dStart, dEnd).sortedBy { it.startMs }
            if (programs.isEmpty()) {
                val emptyBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#171C22"))
                    setStroke(dp(1), Color.parseColor("#0B0F14"))
                }
                val emptyView = TextView(this).apply {
                    text = "No information"
                    textSize = 13f
                    setTextColor(Color.parseColor("#9CA3AF"))
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), 0, dp(12), 0)
                    background = emptyBg
                    isFocusable = true
                    isFocusableInTouchMode = false
                    setOnFocusChangeListener { v, focused ->
                        emptyBg.setColor(Color.parseColor(if (focused) "#D1D5DB" else "#171C22"))
                        setTextColor(Color.parseColor(if (focused) "#0B0F14" else "#9CA3AF"))
                        if (focused) {
                            highlightChannelRow(channelRowBg)
                            updateInspector(item, null)
                            v.bringToFront()
                        }
                    }
                    setOnClickListener { onChannelTap(item) }
                }
                row.addView(emptyView, FrameLayout.LayoutParams(totalW, dp(rowH - 2)).apply { topMargin = dp(1) })
                if (firstBlock == null) {
                    firstBlock = emptyView
                    firstItem = item
                    firstProgram = null
                }
            } else {
                programs.forEach { p ->
                    val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                    val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                    val dur = (eMin - sMin).coerceAtLeast(15.0)
                    val isNow = dayOff == 0 && now in p.startMs..p.endMs

                    val bg = GradientDrawable().apply {
                        setColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127"))
                        setStroke(dp(1), Color.parseColor("#0B0F14"))
                    }
                    val block = TextView(this).apply {
                        text = p.title
                        textSize = 14f
                        setTextColor(Color.parseColor("#E5E7EB"))
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(12), 0, dp(12), 0)
 uideActivity).apply { orientation = LinearLayout.VERTICAL }
        svLeft = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(dp(leftW), 0, 1f)
            addView(llLeft)
        }
        leftCol.addView(svLeft)
        addView(leftCol)

        val rightCol = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        }
        hScroll = HorizontalScrollView(this@TvGuideActivity).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
        }
        val totalW = dp((24 * 60 * dpMin).toInt())
        val timeline = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -1)
        }
        timeline.addView(TimeRulerView(this@TvGuideActivity, dpMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))

        llRight = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -2)
        }
        svRight = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(totalW, 0, 1f)
            addView(llRight)
        }
        timeline.addView(svRight)

        val holder = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = FrameLayout.LayoutParams(totalW, -1)
        }
        holder.addView(timeline)

        nowLine = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            setBackgroundColor(Color.parseColor("#93C5FD"))
            layoutParams = FrameLayout.LayoutParams(dp(2), -1).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }
        nowDot = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#BFDBFE"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(10), dp(10)).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = dp(rulerH - 5)
            }
        }
        holder.addView(nowLine)
        holder.addView(nowDot)

        hScroll.addView(holder)
        rightCol.addView(hScroll)
        addView(rightCol)
    }

    private fun wireScrollSync() {
        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svRight.scrollTo(svRight.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svLeft.scrollTo(svLeft.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svRight)
        }
    }

    private fun highlightChannelRow(bg: GradientDrawable) {
        if (activeChannelBg !== bg) {
            activeChannelBg?.setColor(Color.parseColor("#11161D"))
            activeChannelBg = bg
        }
        bg.setColor(Color.parseColor("#1D3557"))
    }

    private fun updateInspector(item: MediaItemModel, program: IptvRepository.GuideProgram?) {
        focusedItem = item
        focusedProgram = program
        val now = System.currentTimeMillis()

        tvInfoTitle.text = program?.title?.ifBlank { item.name } ?: item.name
        tvInfoChannel.text = "${item.category.ifBlank { "Live" }} • ${item.name}"

        if (program != null) {
            val totalMs = (program.endMs - program.startMs).coerceAtLeast(1L)
            val elapsedMs = (now - program.startMs).coerceIn(0L, totalMs)
            val remMins = ((program.endMs - now).coerceAtLeast(0L) / 60_000L).coerceAtLeast(1L)
            tvInfoMeta.text = "${timeFormat.format(Date(program.startMs))} – ${timeFormat.format(Date(program.endMs))}"
            pbInfoProgress.progress = ((elapsedMs * 100) / totalMs).toInt()
            tvInfoRemaining.text = "$remMins min"
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Long-press OK to schedule a recording for ${program.title}."
        } else {
            tvInfoMeta.text = "No EPG data"
            pbInfoProgress.progress = 0
            tvInfoRemaining.text = ""
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Press OK to preview or open ${item.name}."
        }
    }

    private fun buildRows(focusFirst: Boolean) {
        val q = query.trim().lowercase()
        val list = channels.filter {
            (group == "ALL" || it.category.ifBlank { "General" } == group) &&
                (q.isEmpty() || it.name.lowercase().contains(q))
        }
        filteredCount = list.size

        llLeft.removeAllViews()
        llRight.removeAllViews()
        activeChannelBg = null

        val (dStart, dEnd) = IptvRepository.getDayBounds(dayOff)
        val now = System.currentTimeMillis()
        val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null
        var firstItem: MediaItemModel? = null
        var firstProgram: IptvRepository.GuideProgram? = null

        list.take(limit).forEach { item ->
            val channelRowBg = GradientDrawable().apply {
                setColor(Color.parseColor("#11161D"))
                setStroke(dp(1), Color.parseColor("#1F2733"))
            }
            llLeft.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(2), dp(8), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = channelRowBg
                addView(TextView(this@TvGuideActivity).apply {
                    text = badgeText(item.name)
                    textSize = 10f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E3A8A"))
                        cornerRadius = dp(6).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)).apply { rightMargin = dp(8) }
                })
                addView(TextView(this@TvGuideActivity).apply {
                    text = item.name
                    textSize = 13f
                    setTextColor(Color.parseColor("#F1F5F9"))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                })
            })

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }

            val programs = IptvRepository.getProgramsForChannel(item, dStart, dEnd).sortedBy { it.startMs }
            if (programs.isEmpty()) {
                val emptyBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#171C22"))
                    setStroke(dp(1), Color.parseColor("#0B0F14"))
                }
                val emptyView = TextView(this).apply {
                    text = "No information"
                    textSize = 13f
                    setTextColor(Color.parseColor("#9CA3AF"))
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), 0, dp(12), 0)
                    background = emptyBg
                    isFocusable = true
                    isFocusableInTouchMode = false
                    setOnFocusChangeListener { v, focused ->
                        emptyBg.setColor(Color.parseColor(if (focused) "#D1D5DB" else "#171C22"))
                        setTextColor(Color.parseColor(if (focused) "#0B0F14" else "#9CA3AF"))
                        if (focused) {
                            highlightChannelRow(channelRowBg)
                            updateInspector(item, null)
                            v.bringToFront()
                        }
                    }
                    setOnClickListener { onChannelTap(item) }
                }
                row.addView(emptyView, FrameLayout.LayoutParams(totalW, dp(rowH - 2)).apply { topMargin = dp(1) })
                if (firstBlock == null) {
                    firstBlock = emptyView
                    firstItem = item
                    firstProgram = null
                }
            } else {
                programs.forEach { p ->
    val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
    val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
    val dur = (eMin - sMin).coerceAtLeast(15.0)
    val isNow = dayOff == 0 && now in p.startMs..p.endMs

    val bg = GradientDrawable().apply {
        setColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127"))
        setStroke(dp(1), Color.parseColor("#0B0F14"))
    }
    val block = TextView(this).apply {
        text = p.title
        textSize = 14f
        setTextColor(Color.parseColor("#E5E7EB"))
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(12), 0, dp(12), 0)
        background = bg
        isFocusable = true
        isFocusableInTouchMode = false
        setOnFocusChangeListener { v, focused ->
            bg.setColor(
                Color.parseColor(
                    when {
                        focused -> "#D1D5DB"
                        isNow -> "#2B3038"
                        else -> "#1C2127"
                    }
                )
            )
            setTextColor(Color.parseColor(if (focused) "#0B0F14" else "#E5E7EB"))
            if (focused) {
                highlightChannelRow(channelRowBg)
                updateInspector(item, p)
                v.bringToFront()
            }
        }
        setOnClickListener { onChannelTap(item) }
        setOnLongClickListener { record(item, p); true }
    }
    row.addView(
        block,
        FrameLayout.LayoutParams(
            dp((dur * dpMin).toInt()).coerceAtLeast(dp(40)),
            dp(rowH - 2)
        ).apply {
            leftMargin = dp((sMin * dpMin).toInt())
            topMargin = dp(1)
        }
    )
    if (firstBlock == null) {
        firstBlock = block
        firstItem = item
        firstProgram = p
    }
}

            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -1)
        }
        timeline.addView(TimeRulerView(this@TvGuideActivity, dpMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))

        llRight = LinearLayout(this@TvGuideActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, -2)
        }
        svRight = ScrollView(this@TvGuideActivity).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(totalW, 0, 1f)
            addView(llRight)
        }
        timeline.addView(svRight)

        val holder = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = FrameLayout.LayoutParams(totalW, -1)
        }
        holder.addView(timeline)

        nowLine = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            setBackgroundColor(Color.parseColor("#93C5FD"))
            layoutParams = FrameLayout.LayoutParams(dp(2), -1).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }
        nowDot = View(this@TvGuideActivity).apply {
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#BFDBFE"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(10), dp(10)).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = dp(rulerH - 5)
            }
        }
        holder.addView(nowLine)
        holder.addView(nowDot)

        hScroll.addView(holder)
        rightCol.addView(hScroll)
        addView(rightCol)
    }

    private fun wireScrollSync() {
        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svRight.scrollTo(svRight.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) {
                syncing = true
                svLeft.scrollTo(svLeft.scrollX, y)
                syncing = false
            }
            maybeLoadMore(y, svRight)
        }
    }

    private fun updateInspector(item: MediaItemModel, program: IptvRepository.GuideProgram?) {
        focusedItem = item
        focusedProgram = program
        val now = System.currentTimeMillis()

        tvInfoTitle.text = program?.title?.ifBlank { item.name } ?: item.name
        tvInfoChannel.text = "${item.category.ifBlank { "Live" }} • ${item.name}"

        if (program != null) {
            val totalMs = (program.endMs - program.startMs).coerceAtLeast(1L)
            val elapsedMs = (now - program.startMs).coerceIn(0L, totalMs)
            val remMins = ((program.endMs - now).coerceAtLeast(0L) / 60_000L).coerceAtLeast(1L)
            tvInfoMeta.text = "${timeFormat.format(Date(program.startMs))} – ${timeFormat.format(Date(program.endMs))}"
            pbInfoProgress.progress = ((elapsedMs * 100) / totalMs).toInt()
            tvInfoRemaining.text = "$remMins min"
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Long-press OK to schedule a recording for ${program.title}."
        } else {
            tvInfoMeta.text = "No EPG data"
            pbInfoProgress.progress = 0
            tvInfoRemaining.text = ""
            tvInfoEpisode.text = ""
            tvInfoDesc.text = "Press OK to preview or open ${item.name}."
        }
    }

    private fun buildRows(focusFirst: Boolean) {
        val q = query.trim().lowercase()
        val list = channels.filter {
            (group == "ALL" || it.category.ifBlank { "General" } == group) &&
                (q.isEmpty() || it.name.lowercase().contains(q))
        }
        filteredCount = list.size

        llLeft.removeAllViews()
        llRight.removeAllViews()

        val (dStart, dEnd) = IptvRepository.getDayBounds(dayOff)
        val now = System.currentTimeMillis()
        val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null
        var firstItem: MediaItemModel? = null
        var firstProgram: IptvRepository.GuideProgram? = null

        list.take(limit).forEach { item ->
            val channelRowBg = GradientDrawable().apply {
                setColor(Color.parseColor("#11161D"))
                setStroke(dp(1), Color.parseColor("#1F2733"))
            }
            llLeft.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(2), dp(8), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = channelRowBg
                addView(TextView(this@TvGuideActivity).apply {
                    text = badgeText(item.name)
                    textSize = 10f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1E3A8A"))
                        cornerRadius = dp(6).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)).apply { rightMargin = dp(8) }
                })
                addView(TextView(this@TvGuideActivity).apply {
                    text = item.name
                    textSize = 13f
                    setTextColor(Color.parseColor("#F1F5F9"))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                })
            })

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                setBackgroundColor(Color.parseColor("#0D1218"))
            }

            val programs = IptvRepository.getProgramsForChannel(item, dStart, dEnd).sortedBy { it.startMs }
            if (programs.isEmpty()) {
                val emptyBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#171C22"))
                    setStroke(dp(1), Color.parseColor("#0B0F14"))
                }
                val emptyView = TextView(this).apply {
                    text = "No information"
                    textSize = 13f
                    setTextColor(Color.parseColor("#9CA3AF"))
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), 0, dp(12), 0)
                    background = emptyBg
                    isFocusable = true
                    isFocusableInTouchMode = false
                    setOnFocusChangeListener { v, focused ->
                        emptyBg.setColor(Color.parseColor(if (focused) "#D1D5DB" else "#171C22"))
                        setTextColor(Color.parseColor(if (focused) "#0B0F14" else "#9CA3AF"))
                        channelRowBg.setColor(Color.parseColor(if (focused) "#1D3557" else "#11161D"))
                        updateInspector(item, null)
                        if (focused) v.bringToFront()
                    }
                    setOnClickListener { onChannelTap(item) }
                }
                row.addView(emptyView, FrameLayout.LayoutParams(totalW, dp(rowH - 2)).apply { topMargin = dp(1) })
                if (firstBlock == null) {
                    firstBlock = emptyView
                    firstItem = item
                    firstProgram = null
                }
            } else {
                programs.forEach { p ->
                    val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                    val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                    val dur = (eMin - sMin).coerceAtLeast(15.0)
                    val isNow = dayOff == 0 && now in p.startMs..p.endMs

                    val bg = GradientDrawable().apply {
                        setColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127"))
                        setStroke(dp(1), Color.parseColor("#0B0F14"))
                    }
                    val block = TextView(this).apply {
                        text = p.title
                        textSize = 14f
                        setTextColor(Color.parseColor("#E5E7EB"))
                        gravity = Gravity.CENTER_VERTICAL
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(dp(12), 0, dp(12), 0)
                        background = bg
                        isFocusable = true
                        isFocusableInTouchMode = false
                        setOnFocusChangeListener { v, focused ->
                            bg.setColor(
                                Color.parseColor(
                                    when {
                                        focused -> "#D1Dity = Gravity.CENTER
                    background = GradientDrawable().apply { setColor(Color.parseColor("#1D4ED8")); cornerRadius = dp(6).toFloat() }
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(6) }
                })
                addView(TextView(this@TvGuideActivity).apply {
                    text = item.name; textSize = 11f; setTextColor(Color.WHITE); maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                })
            })

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                background = GradientDrawable().apply { setColor(Color.parseColor("#070B12")); setStroke(dp(1), Color.parseColor("#101827")) }
            }
            IptvRepository.getProgramsForChannel(item, dStart, dEnd).forEach { p ->
                val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                val dur = (eMin - sMin).coerceAtLeast(15.0)
                val isNow = dayOff == 0 && now in p.startMs..p.endMs
                val sf = SimpleDateFormat("h:mm a", Locale.US)
                val bg = GradientDrawable().apply {
                    setColor(if (isNow) Color.parseColor("#122D42") else Color.parseColor("#121B29"))
                    setStroke(dp(if (isNow) 2 else 1), if (isNow) Color.parseColor("#22D3EE") else Color.parseColor("#263449"))
                    cornerRadius = dp(6).toFloat()
                }
                val block = TextView(this).apply {
                    text = "${p.title}\n${sf.format(Date(p.startMs))} – ${sf.format(Date(p.endMs))}"
                    textSize = 10f; setTextColor(Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(4), dp(3), dp(3), dp(2)); background = bg
                    isFocusable = true; isFocusableInTouchMode = false
                    setOnFocusChangeListener { v, f ->
                        bg.setStroke(dp(if (f) 3 else if (isNow) 2 else 1), if (f) Color.WHITE else if (isNow) Color.parseColor("#22D3EE") else Color.parseColor("#263449"))
                        v.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(80).start()
                    }
                    setOnClickListener { onChannelTap(item) }
                    setOnLongClickListener { record(item, p); true }
                }
                row.addView(block, FrameLayout.LayoutParams(dp((dur * dpMin).toInt()).coerceAtLeast(dp(24)), dp(rowH - 6)).apply {
                    leftMargin = dp((sMin * dpMin).toInt()); topMargin = dp(3)
                })
                if (firstBlock == null) firstBlock = block
            }
            llRight.addView(row)
        }
        if (focusFirst && firstBlock != null) llRight.post { firstBlock?.requestFocus() }
    }

    private fun onChannelTap(item: MediaItemModel) {
        if (inlineItem?.streamUrl == item.streamUrl && player != null) openFull(item) else playInline(item)
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        if (player == null) player = ExoPlayer.Builder(this).build()
        previewView?.player = player
        player?.apply { setMediaItem(MediaItem.fromUri(item.streamUrl)); prepare(); playWhenReady = true }
        inlineItem = item; previewBox?.visibility = View.VISIBLE
    }

    private fun openFull(item: MediaItemModel) {
        player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", item.streamUrl); putExtra("TITLE", item.name)
            putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls))
        })
    }

    override fun onResume() { super.onResume(); if (inlineItem != null) { player?.pause(); inlineItem = null; previewBox?.visibility = View.GONE } }
    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }

    private fun updateNow() {
        if (dayOff != 0) { nowLine.visibility = View.GONE; return }
        nowLine.visibility = View.VISIBLE
        val c = Calendar.getInstance()
        nowLine.translationX = dp(((c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) * dpMin).toInt()).toFloat()
    }

    private fun scrollNow() {
        hScroll.post {
            val c = Calendar.getInstance()
            val m = if (dayOff == 0) ((c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) - 60).coerceAtLeast(0) else 900
            hScroll.smoothScrollTo(dp((m * dpMin).toInt()), 0)
        }
    }

    private fun record(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis(); val s = maxOf(now, p.startMs); val e = if (p.endMs > s) p.endMs else s + 3600_000L
        RecordingManager.scheduleRecording(this, ScheduledRecording("rec_$now", "${item.name} - ${p.title}", item.streamUrl, s, e, if (s <= now + 2000) "RECORDING" else "SCHEDULED"))
        Toast.makeText(this, "Scheduled: ${p.title}", Toast.LENGTH_SHORT).show()
    }

    private fun search() {
        val ed = EditText(this).apply { setText(query); setTextColor(Color.WHITE) }
        AlertDialog.Builder(this).setTitle("Search").setView(ed)
            .setPositiveButton("OK") { _, _ -> query = ed.text.toString().trim(); limit = 60; buildRows(true) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pill(l: String, a: Boolean, c: () -> Unit) = TextView(this).apply {
        text = l; textSize = 12f; setTextColor(if (a) Color.WHITE else Color.parseColor("#94A3B8")); gravity = Gravity.CENTER
        val bg = GradientDrawable().apply {
            setColor(if (a) Color.parseColor("#0E3A4A") else Color.parseColor("#111827"))
            setStroke(dp(if (a) 3 else 1), if (a) Color.parseColor("#22D3EE") else Color.parseColor("#334155")); cornerRadius = dp(14).toFloat()
        }
        background = bg; setPadding(dp(12), dp(8), dp(12), dp(8))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) }
        tvFocus(this, bg, if (a) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
        setOnClickListener { c() }
    }

    private fun btn(t: String, c: () -> Unit) = TextView(this).apply {
        text = t; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        val bg = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke(dp(1), Color.parseColor("#334155")); cornerRadius = dp(10).toFloat() }
        background = bg; setPadding(dp(10), dp(8), dp(10), dp(8))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) }
        tvFocus(this, bg)
        setOnClickListener { c() }
    }

    private fun badgeText(name: String): String {
        val s = name.substringAfter(":").trim()
        val cleaned = s.replace(Regex("^(US|UK|CA|USA|PM)\\s*", RegexOption.IGNORE_CASE), "")
        return cleaned.take(3).uppercase().ifBlank { s.take(2).uppercase() }
    }

    private fun hWrap(v: View) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFocusable = false; addView(v) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
