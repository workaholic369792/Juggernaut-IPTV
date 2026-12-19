package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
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
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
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
    private val dpPerMin = 2.2f
    private val leftW = 150
    private val rowH = 64
    private val rulerH = 36

    private var allChannels: List<MediaItemModel> = emptyList()
    private var selectedGroup = "ALL"
    private var selectedDayOffset = 0
    private var searchQuery = ""
    private var limit = 100
    private var syncing = false

    private lateinit var llGroups: LinearLayout
    private lateinit var llDates: LinearLayout
    private lateinit var llLeft: LinearLayout
    private lateinit var llRight: LinearLayout
    private lateinit var hScroll: HorizontalScrollView
    private lateinit var svLeft: ScrollView
    private lateinit var svRight: ScrollView
    private lateinit var nowLine: View

    private var player: ExoPlayer? = null
    private var previewContainer: LinearLayout? = null
    private var previewView: PlayerView? = null
    private var currentInline: MediaItemModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        allChannels = if (IptvRepository.liveItems.isNotEmpty()) IptvRepository.liveItems else IptvRepository.rawLive

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070B12"))
            setPadding(dp(20), dp(12), dp(20), dp(10))
        }

        // Inline preview pane
        previewContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = LinearLayout.GONE
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                setStroke(dp(2), Color.parseColor("#22D3EE"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(180)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        }
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        previewView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        }
        frame.addView(previewView)
        val hint = TextView(this).apply {
    text = "⛶ Tap again for Full Screen"
    textSize = 11f
    setTextColor(Color.WHITE)
    background = GradientDrawable().apply {
        setColor(Color.parseColor("#AA000000"))
        cornerRadius = dp(8).toFloat()
    }
    setPadding(dp(8), dp(4), dp(8), dp(4))
    layoutParams = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.END
        setMargins(dp(6), dp(6), dp(6), dp(6))
    }
    setOnClickListener { currentInline?.let { openFullScreen(it) } }
}
frame.addView(hint)
previewContainer?.addView(frame)
root.addView(previewContainer)
        frame.addView(hint)
        previewContainer?.addView(frame)
        root.addView(previewContainer)

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "TV Guide"; textSize = 22f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(iconBtn("🔍") { showSearch() })
        top.addView(iconBtn("<") { selectedDayOffset--; rebuild() })
        top.addView(iconBtn("◎") { selectedDayOffset = 0; rebuild(); scrollToNow() })
        top.addView(iconBtn(">") { selectedDayOffset++; rebuild() })
        root.addView(top)

        llGroups = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(hScrollWrap(llGroups))
        llDates = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(hScrollWrap(llDates))

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(6) }
        }
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(leftW), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        leftCol.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rulerH)) })
        svLeft = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        llLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        svLeft.addView(llLeft)
        leftCol.addView(svLeft)
        grid.addView(leftCol)

        val rightCol = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        hScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val totalW = dp((24 * 60 * dpPerMin).toInt())
        val timeline = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(totalW, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        timeline.addView(TimeRulerView(this, dpPerMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))
        svRight = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        llRight = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(totalW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        svRight.addView(llRight)
        timeline.addView(svRight)

        val holder = FrameLayout(this).apply { layoutParams = FrameLayout.LayoutParams(totalW, ViewGroup.LayoutParams.MATCH_PARENT) }
        holder.addView(timeline)
        nowLine = View(this).apply {
            background = GradientDrawable().apply { setColor(Color.parseColor("#22D3EE")) }
            layoutParams = FrameLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT).apply { gravity = Gravity.TOP or Gravity.START }
        }
        holder.addView(nowLine)
        hScroll.addView(holder)
        rightCol.addView(hScroll)
        grid.addView(rightCol)
        root.addView(grid)
        setContentView(root)

        svLeft.setOnScrollChangeListener { _, _, y, _, _ -> if (!syncing) { syncing = true; svRight.scrollTo(svRight.scrollX, y); syncing = false } }
        svRight.setOnScrollChangeListener { _, _, y, _, _ -> if (!syncing) { syncing = true; svLeft.scrollTo(svLeft.scrollX, y); syncing = false } }

        rebuild()
        scrollToNow()
    }

    private fun rebuild() { buildGroups(); buildDates(); buildRows(); updateNow() }

    private fun buildGroups() {
        llGroups.removeAllViews()
        val groups = listOf("ALL") + allChannels.map { it.category.ifBlank { "General" } }.distinct().sorted()
        groups.forEach { g ->
            llGroups.addView(pill(if (g == "ALL") "All Groups" else g, g == selectedGroup) {
                selectedGroup = g; limit = 100; buildGroups(); buildRows()
            })
        }
    }

    private fun buildDates() {
        llDates.removeAllViews()
        listOf(-1, 0, 1).forEach { off ->
            val label = when (off) { -1 -> "Yesterday"; 0 -> "Today"; else -> "Tomorrow" }
            llDates.addView(pill(label, off == selectedDayOffset) {
                selectedDayOffset = off; limit = 100; buildDates(); buildRows(); updateNow(); scrollToNow()
            })
        }
    }

    private fun buildRows() {
        val q = searchQuery.trim().lowercase()
        val list = allChannels.filter { item ->
            val g = item.category.ifBlank { "General" }
            (selectedGroup == "ALL" || g == selectedGroup) && (q.isEmpty() || item.name.lowercase().contains(q))
        }
        llLeft.removeAllViews(); llRight.removeAllViews()
        val (dStart, dEnd) = IptvRepository.getDayBounds(selectedDayOffset)
        val now = System.currentTimeMillis()
        val totalW = dp((24 * 60 * dpPerMin).toInt())

        list.take(limit).forEach { item ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(4), dp(6), dp(4))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = GradientDrawable().apply { setColor(Color.parseColor("#0A101A")); setStroke(dp(1), Color.parseColor("#162033")) }
            }
            cell.addView(TextView(this).apply {
                text = initials(item.name); textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = GradientDrawable().apply { setColor(colorFor(item.name)); cornerRadius = dp(8).toFloat() }
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(8) }
            })
            cell.addView(TextView(this).apply {
                text = item.name; textSize = 12f; setTextColor(Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            llLeft.addView(cell)

            val row = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH))
                background = GradientDrawable().apply { setColor(Color.parseColor("#070B12")); setStroke(dp(1), Color.parseColor("#101827")) }
            }
            IptvRepository.getProgramsForChannel(item, dStart, dEnd).forEach { p ->
                val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                val dur = (eMin - sMin).coerceAtLeast(15.0)
                val isNow = selectedDayOffset == 0 && now in p.startMs..p.endMs
                val isPlaying = currentInline?.streamUrl == item.streamUrl
                val block = TextView(this).apply {
                    // 12-hour clock format
                    val sf = SimpleDateFormat("h:mm a", Locale.US)
                    text = "${p.title}\n${sf.format(Date(p.startMs))} – ${sf.format(Date(p.endMs))}"
                    textSize = 11f; setTextColor(if (isNow || isPlaying) Color.WHITE else Color.parseColor("#CBD5E1"))
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(6), dp(4), dp(4), dp(2))
                    background = GradientDrawable().apply {
                        setColor(
                            when {
                                isPlaying -> Color.parseColor("#164E63")
                                isNow -> Color.parseColor("#122D42")
                                else -> Color.parseColor("#121B29")
                            }
                        )
                        setStroke(
                            if (isPlaying || isNow) dp(2) else dp(1),
                            if (isPlaying) Color.WHITE else if (isNow) Color.parseColor("#22D3EE") else Color.parseColor("#263449")
                        )
                        cornerRadius = dp(8).toFloat()
                    }
                    isFocusable = true; isFocusableInTouchMode = false
                    setOnClickListener { handleProgramClick(item) }
                    setOnLongClickListener { record(item, p); true }
                }
                row.addView(block, FrameLayout.LayoutParams(dp((dur * dpPerMin).toInt()).coerceAtLeast(dp(28)), dp(rowH - 8)).apply {
                    leftMargin = dp((sMin * dpPerMin).toInt()); topMargin = dp(4)
                })
            }
            llRight.addView(row)
        }
    }

    private fun handleProgramClick(item: MediaItemModel) {
        if (currentInline?.streamUrl == item.streamUrl && player != null) {
            openFullScreen(item)
        } else {
            playInline(item)
        }
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        if (player == null) player = ExoPlayer.Builder(this).build()
        previewView?.player = player
        player?.let {
            it.setMediaItem(MediaItem.fromUri(item.streamUrl))
            it.prepare()
            it.playWhenReady = true
        }
        currentInline = item
        previewContainer?.visibility = LinearLayout.VISIBLE
        buildRows()
    }

    private fun openFullScreen(item: MediaItemModel) {
        player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", item.streamUrl)
            putExtra("TITLE", item.name)
            putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls))
        })
    }

    override fun onResume() {
        super.onResume()
        if (currentInline != null && player != null) {
            player?.pause()
            currentInline = null
            previewContainer?.visibility = LinearLayout.GONE
            buildRows()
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

    private fun updateNow() {
        if (selectedDayOffset != 0) { nowLine.visibility = View.GONE; return }
        nowLine.visibility = View.VISIBLE
        val c = Calendar.getInstance()
        nowLine.translationX = dp(((c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) * dpPerMin).toInt()).toFloat()
    }

    private fun scrollToNow() {
        hScroll.post {
            val c = Calendar.getInstance()
            val m = if (selectedDayOffset == 0) ((c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) - 60).coerceAtLeast(0) else 900
            hScroll.smoothScrollTo(dp((m * dpPerMin).toInt()), 0)
        }
    }

    private fun record(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis()
        val s = maxOf(now, p.startMs)
        val e = if (p.endMs > s) p.endMs else s + 3600_000L
        RecordingManager.scheduleRecording(
            this,
            ScheduledRecording("rec_${now}", "${item.name} - ${p.title}", item.streamUrl, s, e, if (s <= now + 2000) "RECORDING" else "SCHEDULED")
        )
        Toast.makeText(this, "Scheduled: ${p.title}", Toast.LENGTH_SHORT).show()
    }

    private fun showSearch() {
        val ed = EditText(this).apply { setText(searchQuery); inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this).setTitle("Search").setView(ed)
            .setPositiveButton("OK") { _, _ -> searchQuery = ed.text.toString().trim(); limit = 100; buildRows() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pill(label: String, active: Boolean, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8"))
        background = GradientDrawable().apply {
            setColor(if (active) Color.parseColor("#0E3A4A") else Color.parseColor("#111827"))
            setStroke(dp(if (active) 2 else 1), if (active) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
            cornerRadius = dp(16).toFloat()
        }
        setPadding(dp(14), dp(8), dp(14), dp(8)); isFocusable = true; isFocusableInTouchMode = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
        setOnClickListener { click() }
    }

    private fun iconBtn(t: String, click: () -> Unit) = TextView(this).apply {
        text = t; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke(dp(1), Color.parseColor("#334155")); cornerRadius = dp(12).toFloat() }
        setPadding(dp(14), dp(8), dp(14), dp(8)); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) }
        setOnClickListener { click() }
    }

    private fun hScrollWrap(child: View) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(child)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    private fun initials(n: String) = n.substringAfter(":").trim().split(" ", "-", "_").filter { it.isNotBlank() }.take(3).joinToString("") { it.take(1) }.uppercase().ifBlank { "TV" }
    private fun colorFor(n: String): Int {
        val c = intArrayOf(0xFF1D4ED8.toInt(), 0xFFB91C1C.toInt(), 0xFF7C3AED.toInt(), 0xFF047857.toInt(), 0xFFB45309.toInt())
        return c[kotlin.math.abs(n.hashCode()) % c.size]
    }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
