package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
    private val dpMin = 2.2f; private val leftW = 140; private val rowH = 60; private val rulerH = 34
    private var channels: List<MediaItemModel> = emptyList()
    private var group = "ALL"; private var dayOff = 0; private var query = ""
    private var limit = 60; private var filteredCount = 0
    private var syncing = false; private var loadingMore = false

    private lateinit var llGroups: LinearLayout; private lateinit var llDates: LinearLayout
    private lateinit var llLeft: LinearLayout; private lateinit var llRight: LinearLayout
    private lateinit var svLeft: ScrollView; private lateinit var svRight: ScrollView
    private lateinit var hScroll: HorizontalScrollView; private lateinit var nowLine: View
    private var player: ExoPlayer? = null; private var previewBox: LinearLayout? = null
    private var previewView: PlayerView? = null; private var inlineItem: MediaItemModel? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); prefs = PrefsManager(this)
        channels = if (IptvRepository.liveItems.isNotEmpty()) IptvRepository.liveItems else IptvRepository.rawLive
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#070B12"))
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }

        previewBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = GradientDrawable().apply { setColor(Color.BLACK); setStroke(dp(2), Color.parseColor("#22D3EE")); cornerRadius = dp(12).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(150)).apply { bottomMargin = dp(6) }
            setOnClickListener { inlineItem?.let { openFull(it) } }
        }
        val pFrame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        previewView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            setOnClickListener { inlineItem?.let { openFull(it) } }
        }
        pFrame.addView(previewView)
        pFrame.addView(TextView(this).apply {
            text = "⛶ Tap again for Full Screen"; textSize = 11f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#AA000000")); cornerRadius = dp(8).toFloat() }
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = FrameLayout.LayoutParams(-2, -2).apply { gravity = Gravity.BOTTOM or Gravity.END; setMargins(dp(6), dp(6), dp(6), dp(6)) }
        })
        previewBox?.addView(pFrame); root.addView(previewBox)

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "TV Guide"; textSize = 22f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        top.addView(btn("🔍") { search() }); top.addView(btn("<") { dayOff--; rebuild(true) })
        top.addView(btn("◎") { dayOff = 0; rebuild(true); scrollNow() }); top.addView(btn(">") { dayOff++; rebuild(true) })
        root.addView(top)

        llGroups = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(hWrap(llGroups))
        llDates = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(hWrap(llDates))

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(4) }
        }
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(leftW), -1)
        }
        leftCol.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rulerH)) })
        llLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        svLeft = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; isFocusable = false; isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(dp(leftW), 0, 1f); addView(llLeft)
        }
        leftCol.addView(svLeft); grid.addView(leftCol)

        val rightCol = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(0, -1, 1f) }
        hScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFocusable = false }
        val totalW = dp((24 * 60 * dpMin).toInt())
        val timeline = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = FrameLayout.LayoutParams(totalW, -1) }
        timeline.addView(TimeRulerView(this, dpMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))
        llRight = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(totalW, -2) }
        svRight = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; isFocusable = false; isFocusableInTouchMode = false
            layoutParams = LinearLayout.LayoutParams(totalW, 0, 1f); addView(llRight)
        }
        timeline.addView(svRight)
        val holder = FrameLayout(this).apply { layoutParams = FrameLayout.LayoutParams(totalW, -1) }
        holder.addView(timeline)
        nowLine = View(this).apply {
            background = GradientDrawable().apply { setColor(Color.parseColor("#22D3EE")) }
            layoutParams = FrameLayout.LayoutParams(dp(2), -1).apply { gravity = Gravity.TOP or Gravity.START }
        }
        holder.addView(nowLine); hScroll.addView(holder); rightCol.addView(hScroll); grid.addView(rightCol); root.addView(grid)
        setContentView(root)

        svLeft.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svRight.scrollTo(svRight.scrollX, y); syncing = false }
            maybeLoadMore(y, svLeft)
        }
        svRight.setOnScrollChangeListener { _, _, y, _, _ ->
            if (!syncing) { syncing = true; svLeft.scrollTo(svLeft.scrollX, y); syncing = false }
            maybeLoadMore(y, svRight)
        }
        rebuild(true); scrollNow()
    }

    private fun tvFocus(v: View, bg: GradientDrawable, baseColor: Int = Color.parseColor("#334155")) {
        v.isFocusable = true; v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, f ->
            bg.setStroke(dp(if (f) 6 else 2), if (f) Color.WHITE else baseColor)
            view.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(90).start()
        }
    }

    private fun maybeLoadMore(y: Int, sv: ScrollView) {
        val child = sv.getChildAt(0) ?: return
        if (!loadingMore && limit < filteredCount && y >= child.height - sv.height - dp(160)) {
            loadingMore = true; limit += 60; buildRows(false)
            sv.post { sv.scrollTo(sv.scrollX, y); syncing = true; if (sv === svLeft) svRight.scrollTo(svRight.scrollX, y) else svLeft.scrollTo(svLeft.scrollX, y); syncing = false; loadingMore = false }
        }
    }

    private fun rebuild(focusFirst: Boolean) { buildGroups(); buildDates(); buildRows(focusFirst); updateNow() }

    private fun buildGroups() {
        llGroups.removeAllViews()
        (listOf("ALL") + channels.map { it.category.ifBlank { "General" } }.distinct().sorted()).forEach { g ->
            llGroups.addView(pill(if (g == "ALL") "All Groups" else g, g == group) { group = g; limit = 60; buildGroups(); buildRows(true) })
        }
    }

    private fun buildDates() {
        llDates.removeAllViews()
        listOf(-1 to "Yesterday", 0 to "Today", 1 to "Tomorrow").forEach { (off, label) ->
            llDates.addView(pill(label, off == dayOff) { dayOff = off; limit = 60; buildDates(); buildRows(true); updateNow(); scrollNow() })
        }
    }

    private fun buildRows(focusFirst: Boolean) {
        val q = query.trim().lowercase()
        val list = channels.filter { (group == "ALL" || it.category.ifBlank { "General" } == group) && (q.isEmpty() || it.name.lowercase().contains(q)) }
        filteredCount = list.size
        llLeft.removeAllViews(); llRight.removeAllViews()
        val (dStart, dEnd) = IptvRepository.getDayBounds(dayOff)
        val now = System.currentTimeMillis(); val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null

        list.take(limit).forEach { item ->
            llLeft.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(3), dp(4), dp(3))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH))
                background = GradientDrawable().apply { setColor(Color.parseColor("#0A101A")); setStroke(dp(1), Color.parseColor("#162033")) }
                addView(TextView(this@TvGuideActivity).apply {
                    text = badgeText(item.name); textSize = 10f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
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
