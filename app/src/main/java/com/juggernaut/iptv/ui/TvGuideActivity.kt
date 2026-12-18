package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.recording.RecordingManager
import com.juggernaut.iptv.recording.ScheduledRecording
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class TvGuideActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager

    private val dpPerMinute = 2.2f
    private val leftColWidthDp = 160
    private val rowHeightDp = 64
    private val rulerHeightDp = 36

    private var allChannels: List<MediaItemModel> = emptyList()
    private var filteredChannels: List<MediaItemModel> = emptyList()
    private var selectedGroup: String = "ALL"
    private var selectedDayOffset: Int = 0
    private var searchQuery: String = ""

    private lateinit var llGroupPills: LinearLayout
    private lateinit var llDatePills: LinearLayout
    private lateinit var hScroll: HorizontalScrollView
    private lateinit var svLeft: ScrollView
    private lateinit var svRight: ScrollView
    private lateinit var llLeftRows: LinearLayout
    private lateinit var llRightRows: LinearLayout
    private lateinit var nowLineView: View
    private lateinit var timelineContainer: FrameLayout

    private var syncingScroll = false
    private var loadedChannelLimit = 100

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)

        allChannels = if (IptvRepository.liveItems.isNotEmpty()) IptvRepository.liveItems else IptvRepository.rawLive
        filteredChannels = allChannels

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070B12"))
            setPadding(22, 16, 22, 10)
        }

        // 1. Top bar: Title + Search, Prev, Now, Next
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(TextView(this).apply {
            text = "TV Guide"
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(iconBtn("🔍") { showSearchDialog() })
        topBar.addView(iconBtn("<") {
            selectedDayOffset--
            rebuildAll()
        })
        topBar.addView(iconBtn("◎") {
            selectedDayOffset = 0
            rebuildAll()
            scrollToNow()
        })
        topBar.addView(iconBtn(">") {
            selectedDayOffset++
            rebuildAll()
        })
        root.addView(topBar)

        // 2. Source / Group pills
        val groupScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
        }
        llGroupPills = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        groupScroll.addView(llGroupPills)
        root.addView(groupScroll)

        // 3. Date pills
        val dateScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8 }
        }
        llDatePills = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        dateScroll.addView(llDatePills)
        root.addView(dateScroll)

        // 4. Info banner
        root.addView(TextView(this).apply {
            text = "Select a program — OK plays live. Long-press to record for 1 hour."
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0D1522"))
                setStroke(1, Color.parseColor("#1E293B"))
                cornerRadius = 14f
            }
            setPadding(18, 14, 18, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
        })

        // 5. Guide grid area
        val gridArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { topMargin = 10 }
        }

        // Left fixed channel column
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(leftColWidthDp), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        leftCol.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(leftColWidthDp), dp(rulerHeightDp))
        })
        svLeft = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(dp(leftColWidthDp), 0, 1f)
        }
        llLeftRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        svLeft.addView(llLeftRows)
        leftCol.addView(svLeft)
        gridArea.addView(leftCol)

        // Right scrollable timeline
        val rightCol = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        hScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val totalWidthPx = dp(24 * 60 * dpPerMinute)
        timelineContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(totalWidthPx, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val timelineVertical = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(totalWidthPx, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val ruler = TimeRulerView(this, dpPerMinute)
        timelineVertical.addView(ruler, LinearLayout.LayoutParams(totalWidthPx, dp(rulerHeightDp)))

        svRight = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(totalWidthPx, 0, 1f)
        }
        llRightRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        svRight.addView(llRightRows)
        timelineVertical.addView(svRight)

        timelineContainer.addView(timelineVertical)

        // Cyan "Now" vertical line
        nowLineView = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22D3EE"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(2.5f), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        }
        timelineContainer.addView(nowLineView)

        hScroll.addView(timelineContainer)
        rightCol.addView(hScroll)
        gridArea.addView(rightCol)
        root.addView(gridArea)

        setContentView(root)

        // Sync vertical scrolling between left channel column and right programs
        svLeft.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (!syncingScroll) {
                syncingScroll = true
                svRight.scrollTo(svRight.scrollX, scrollY)
                syncingScroll = false
            }
        }
        svRight.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (!syncingScroll) {
                syncingScroll = true
                svLeft.scrollTo(svLeft.scrollX, scrollY)
                syncingScroll = false
            }
        }

        rebuildAll()
        scrollToNow()
    }

    private fun rebuildAll() {
        buildGroupPills()
        buildDatePills()
        applyFilterAndBuildRows()
        updateNowLine()
    }

    private fun buildGroupPills() {
        llGroupPills.removeAllViews()
        val groups = listOf("ALL") + allChannels.map { it.category.ifBlank { "General" } }.distinct().sorted()
        groups.forEach { group ->
            val active = group == selectedGroup
            val label = if (group == "ALL") "All Groups" else group
            val pill = TextView(this).apply {
                text = "▤  $label"
                textSize = 13f
                setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
                background = GradientDrawable().apply {
                    setColor(if (active) Color.parseColor("#0E3A4A") else Color.parseColor("#111827"))
                    setStroke(if (active) 2 else 1, if (active) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                    cornerRadius = 20f
                }
                setPadding(18, 10, 18, 10)
                isFocusable = true
                isFocusableInTouchMode = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = 10 }
                setOnClickListener {
                    selectedGroup = group
                    loadedChannelLimit = 100
                    buildGroupPills()
                    applyFilterAndBuildRows()
                }
            }
            llGroupPills.addView(pill)
        }
    }

    private fun buildDatePills() {
        llDatePills.removeAllViews()
        val offsets = listOf(-2, -1, 0, 1, 2)
        val fmtDate = SimpleDateFormat("EEE d.", Locale.US)
        offsets.forEach { offset ->
            val active = offset == selectedDayOffset
            val label = when (offset) {
                -1 -> "Yesterday"
                0 -> "Today"
                1 -> "Tomorrow"
                else -> {
                    val (dayStart, _) = IptvRepository.getDayBounds(offset)
                    fmtDate.format(Date(dayStart))
                }
            }
            val pill = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
                background = GradientDrawable().apply {
                    setColor(if (active) Color.parseColor("#0E3A4A") else Color.parseColor("#111827"))
                    setStroke(if (active) 2 else 1, if (active) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                    cornerRadius = 14f
                }
                setPadding(22, 12, 22, 12)
                isFocusable = true
                isFocusableInTouchMode = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = 10 }
                setOnClickListener {
                    selectedDayOffset = offset
                    loadedChannelLimit = 100
                    buildDatePills()
                    applyFilterAndBuildRows()
                    updateNowLine()
                    scrollToNow()
                }
            }
            llDatePills.addView(pill)
        }
    }

    private fun applyFilterAndBuildRows() {
        val q = searchQuery.trim().lowercase()
        filteredChannels = allChannels.filter { item ->
            val grp = item.category.ifBlank { "General" }
            val matchGroup = selectedGroup == "ALL" || grp == selectedGroup
            val matchSearch = q.isEmpty() || item.name.lowercase().contains(q) || grp.lowercase().contains(q)
            matchGroup && matchSearch
        }

        llLeftRows.removeAllViews()
        llRightRows.removeAllViews()

        if (filteredChannels.isEmpty()) {
            llLeftRows.addView(TextView(this).apply {
                text = "No channels"
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(12, 20, 12, 20)
            })
            return
        }

        val (dayStartMs, dayEndMs) = IptvRepository.getDayBounds(selectedDayOffset)
        val now = System.currentTimeMillis()
        val totalWidthPx = dp(24 * 60 * dpPerMinute)
        val shown = filteredChannels.take(loadedChannelLimit)

        shown.forEach { item ->
            // Left channel cell
            val leftCell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 6, 8, 6)
                layoutParams = LinearLayout.LayoutParams(dp(leftColWidthDp), dp(rowHeightDp))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0A101A"))
                    setStroke(1, Color.parseColor("#162033"))
                }
            }
            val badge = TextView(this).apply {
                text = initialsFor(item.name)
                textSize = 12f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(colorForChannel(item.name))
                    cornerRadius = 10f
                }
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                    rightMargin = 10
                }
            }
            leftCell.addView(badge)
            leftCell.addView(TextView(this).apply {
                text = item.name
                textSize = 13f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            llLeftRows.addView(leftCell)

            // Right program timeline row
            val rowFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalWidthPx, dp(rowHeightDp))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#070B12"))
                    setStroke(1, Color.parseColor("#101827"))
                }
            }

            val programs = IptvRepository.getProgramsForChannel(item, dayStartMs, dayEndMs)
            programs.forEach { prog ->
                val startMin = ((prog.startMs - dayStartMs) / 60_000.0).coerceIn(0.0, 1440.0)
                val endMin = ((prog.endMs - dayStartMs) / 60_000.0).coerceIn(startMin, 1440.0)
                val durMin = (endMin - startMin).coerceAtLeast(15.0)

                val isCurrent = selectedDayOffset == 0 && now in prog.startMs..prog.endMs
                val isPast = selectedDayOffset < 0 || (selectedDayOffset == 0 && prog.endMs < now)

                val block = TextView(this).apply {
                    val sFmt = SimpleDateFormat("HH:mm", Locale.US).format(Date(prog.startMs))
                    val eFmt = SimpleDateFormat("HH:mm", Locale.US).format(Date(prog.endMs))
                    text = "${prog.title}\n$sFmt – $eFmt"
                    textSize = 12f
                    setTextColor(
                        when {
                            isCurrent -> Color.WHITE
                            isPast -> Color.parseColor("#64748B")
                            else -> Color.parseColor("#E2E8F0")
                        }
                    )
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(8), dp(6), dp(6), dp(4))
                    background = GradientDrawable().apply {
                        setColor(
                            when {
                                isCurrent -> Color.parseColor("#122D42")
                                isPast -> Color.parseColor("#0B111B")
                                else -> Color.parseColor("#121B29")
                            }
                        )
                        setStroke(
                            if (isCurrent) dp(2) else 1,
                            if (isCurrent) Color.parseColor("#22D3EE") else Color.parseColor("#263449")
                        )
                        cornerRadius = dp(10).toFloat()
                    }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    setOnFocusChangeListener { v, hasFocus ->
                        v.animate().scaleX(if (hasFocus) 1.03f else 1f).scaleY(if (hasFocus) 1.03f else 1f).setDuration(100).start()
                        (v.background as? GradientDrawable)?.setStroke(
                            if (hasFocus) dp(3) else (if (isCurrent) dp(2) else 1),
                            if (hasFocus) Color.WHITE else (if (isCurrent) Color.parseColor("#22D3EE") else Color.parseColor("#263449"))
                        )
                    }
                    setOnClickListener {
                        playChannel(item)
                    }
                    setOnLongClickListener {
                        scheduleRecording(item, prog)
                        true
                    }
                }

                val lp = FrameLayout.LayoutParams(
                    dp((durMin * dpPerMinute).toFloat()).coerceAtLeast(dp(28)),
                    dp(rowHeightDp - 8)
                ).apply {
                    leftMargin = dp((startMin * dpPerMinute).toFloat())
                    topMargin = dp(4)
                }
                rowFrame.addView(block, lp)
            }
            llRightRows.addView(rowFrame)
        }

        if (filteredChannels.size > loadedChannelLimit) {
            val remaining = filteredChannels.size - loadedChannelLimit
            val loadMore = TextView(this).apply {
                text = "▼ Load $remaining more channels"
                textSize = 13f
                setTextColor(Color.parseColor("#22D3EE"))
                gravity = Gravity.CENTER
                setPadding(16, 16, 16, 16)
                isFocusable = true
                isFocusableInTouchMode = false
                setOnClickListener {
                    loadedChannelLimit += 100
                    applyFilterAndBuildRows()
                }
            }
            llLeftRows.addView(loadMore)
            llRightRows.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalWidthPx, dp(52))
            })
    
