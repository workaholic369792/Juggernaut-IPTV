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
    private val dpMin = 3.2f; private val leftW = 210; private val rowH = 54; private val rulerH = 38
    private var channels: List<MediaItemModel> = emptyList()
    private var group = "ALL"; private var dayOff = 0; private var query = ""
    private var limit = 60; private var filteredCount = 0
    private var syncing = false; private var loadingMore = false; private var launchedFullPlayer = false

    private lateinit var llGroups: LinearLayout; private lateinit var llDates: LinearLayout
    private lateinit var llLeft: LinearLayout; private lateinit var llRight: LinearLayout
    private lateinit var svLeft: ScrollView; private lateinit var svRight: ScrollView
    private lateinit var hScroll: HorizontalScrollView; private lateinit var nowLine: View
    private lateinit var nowDot: View; private lateinit var rulerClock: TextView

    private lateinit var previewView: PlayerView
    private lateinit var tvInfoTitle: TextView; private lateinit var tvInfoMeta: TextView
    private lateinit var pbInfoProgress: ProgressBar; private lateinit var tvInfoRemaining: TextView
    private lateinit var tvInfoChannel: TextView; private lateinit var tvInfoEpisode: TextView; private lateinit var tvInfoDesc: TextView

    private var player: ExoPlayer? = null; private var inlineItem: MediaItemModel? = null
    private var focusedItem: MediaItemModel? = null; private var focusedProgram: IptvRepository.GuideProgram? = null
    private var activeChannelBg: GradientDrawable? = null

    private val timeFormat by lazy { SimpleDateFormat("h:mm a", Locale.US) }
    private val rulerFormat by lazy { SimpleDateFormat("EEE, MMM d, h:mm a", Locale.US) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); prefs = PrefsManager(this)
        channels = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0B0F14"))
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }
        root.addView(buildTopInspector()); root.addView(buildCompactToolbar()); root.addView(buildGuideGrid())
        setContentView(root); wireScrollSync(); rebuild(true); scrollNow()
    }

    private fun buildTopInspector() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, dp(176)).apply { bottomMargin = dp(8) }
        val pf = FrameLayout(this@TvGuideActivity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(300), -1).apply { rightMargin = dp(16) }
            background = GradientDrawable().apply { setColor(Color.BLACK); setStroke(dp(1), Color.parseColor("#2A3340")) }
        }
        previewView = PlayerView(this@TvGuideActivity).apply { layoutParams = FrameLayout.LayoutParams(-1, -1); useController = false }
        pf.addView(previewView)
        pf.addView(TextView(this@TvGuideActivity).apply {
            text = "OK: Fullscreen"; textSize = 10f; setTextColor(Color.WHITE); setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { setColor(Color.parseColor("#99000000")); cornerRadius = dp(4).toFloat() }
            layoutParams = FrameLayout.LayoutParams(-2, -2).apply { gravity = Gravity.BOTTOM or Gravity.END; setMargins(dp(6), dp(6), dp(6), dp(6)) }
        })
        pf.setOnClickListener { (focusedItem ?: inlineItem)?.let { openFull(it) } }; addView(pf)

        val mc = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -1, 1f) }
        val hr = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tvInfoTitle = TextView(this@TvGuideActivity).apply {
            text = "Select a program"; textSize = 22f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        hr.addView(tvInfoTitle)
        hr.addView(TextView(this@TvGuideActivity).apply { text = "☆"; textSize = 20f; setTextColor(Color.parseColor("#CBD5E1")); setPadding(dp(8), 0, dp(2), 0) })
        mc.addView(hr)

        val tr = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) } }
        tvInfoMeta = TextView(this@TvGuideActivity).apply { textSize = 13f; setTextColor(Color.parseColor("#CBD5E1")) }
        pbInfoProgress = ProgressBar(this@TvGuideActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(Color.parseColor("#60A5FA"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#253244"))
            layoutParams = LinearLayout.LayoutParams(dp(90), dp(6)).apply { leftMargin = dp(10); rightMargin = dp(10) }
        }
        tvInfoRemaining = TextView(this@TvGuideActivity).apply { textSize = 13f; setTextColor(Color.parseColor("#94A3B8")); layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        tvInfoChannel = TextView(this@TvGuideActivity).apply { textSize = 13f; setTextColor(Color.parseColor("#E2E8F0")) }
        tr.addView(tvInfoMeta); tr.addView(pbInfoProgress); tr.addView(tvInfoRemaining); tr.addView(tvInfoChannel); mc.addView(tr)

        tvInfoEpisode = TextView(this@TvGuideActivity).apply { textSize = 13f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#E2E8F0")); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) } }
        tvInfoDesc = TextView(this@TvGuideActivity).apply {
            text = "Use D-pad to browse channels and press OK to preview or open fullscreen. Long-press to record."
            textSize = 14f; setTextColor(Color.parseColor("#B8C2CC")); maxLines = 4; ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }
        }
        mc.addView(tvInfoEpisode); mc.addView(tvInfoDesc); addView(mc)
    }

    private fun buildCompactToolbar() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) }
        llGroups = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.HORIZONTAL }
        llDates = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.HORIZONTAL }
        addView(hWrap(llGroups).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        addView(hWrap(llDates).apply { layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) } })
        addView(btn("🔍") { search() }); addView(btn("Now") { dayOff = 0; rebuild(true); scrollNow() })
    }

    private fun buildGuideGrid() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        val lc = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(dp(leftW), -1) }
        rulerClock = TextView(this@TvGuideActivity).apply {
            textSize = 13f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE); gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0); setBackgroundColor(Color.parseColor("#11161D")); layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rulerH))
        }
        lc.addView(rulerClock)
        llLeft = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.VERTICAL }
        svLeft = ScrollView(this@TvGuideActivity).apply { isVerticalScrollBarEnabled = false; isFocusable = false; isFocusableInTouchMode = false; layoutParams = LinearLayout.LayoutParams(dp(leftW), 0, 1f); addView(llLeft) }
        lc.addView(svLeft); addView(lc)

        val rc = FrameLayout(this@TvGuideActivity).apply { layoutParams = LinearLayout.LayoutParams(0, -1, 1f) }
        hScroll = HorizontalScrollView(this@TvGuideActivity).apply { isHorizontalScrollBarEnabled = false; isFocusable = false }
        val totalW = dp((24 * 60 * dpMin).toInt())
        val tl = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(totalW, -1) }
        tl.addView(TimeRulerView(this@TvGuideActivity, dpMin), LinearLayout.LayoutParams(totalW, dp(rulerH)))
        llRight = LinearLayout(this@TvGuideActivity).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(totalW, -2) }
        svRight = ScrollView(this@TvGuideActivity).apply { isVerticalScrollBarEnabled = false; isFocusable = false; isFocusableInTouchMode = false; layoutParams = LinearLayout.LayoutParams(totalW, 0, 1f); addView(llRight) }
        tl.addView(svRight)
        val holder = FrameLayout(this@TvGuideActivity).apply { layoutParams = FrameLayout.LayoutParams(totalW, -1) }
        holder.addView(tl)
        nowLine = View(this@TvGuideActivity).apply { isClickable = false; isFocusable = false; setBackgroundColor(Color.parseColor("#93C5FD")); layoutParams = FrameLayout.LayoutParams(dp(2), -1).apply { gravity = Gravity.TOP or Gravity.START } }
        nowDot = View(this@TvGuideActivity).apply {
            isClickable = false; isFocusable = false
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#BFDBFE")) }
            layoutParams = FrameLayout.LayoutParams(dp(10), dp(10)).apply { gravity = Gravity.TOP or Gravity.START; topMargin = dp(rulerH - 5) }
        }
        holder.addView(nowLine); holder.addView(nowDot); hScroll.addView(holder); rc.addView(hScroll); addView(rc)
    }

    private fun wireScrollSync() {
        val sync = { src: ScrollView, dst: ScrollView, y: Int ->
            if (!syncing) { syncing = true; dst.scrollTo(dst.scrollX, y); syncing = false }
            maybeLoadMore(y, src)
        }
        svLeft.setOnScrollChangeListener { _, _, y, _, _ -> sync(svLeft, svRight, y) }
        svRight.setOnScrollChangeListener { _, _, y, _, _ -> sync(svRight, svLeft, y) }
    }

    private fun highlightChannelRow(bg: GradientDrawable) {
        if (activeChannelBg !== bg) { activeChannelBg?.setColor(Color.parseColor("#11161D")); activeChannelBg = bg }
        bg.setColor(Color.parseColor("#1D3557"))
    }

    private fun updateInspector(item: MediaItemModel, p: IptvRepository.GuideProgram?) {
        focusedItem = item; focusedProgram = p; val now = System.currentTimeMillis()
        tvInfoTitle.text = p?.title?.ifBlank { item.name } ?: item.name
        tvInfoChannel.text = "${item.category.ifBlank { "Live" }} • ${item.name}"; tvInfoEpisode.text = ""
        if (p != null) {
            val total = (p.endMs - p.startMs).coerceAtLeast(1L)
            tvInfoMeta.text = "${timeFormat.format(Date(p.startMs))} – ${timeFormat.format(Date(p.endMs))}"
            pbInfoProgress.progress = (((now - p.startMs).coerceIn(0L, total) * 100) / total).toInt()
            tvInfoRemaining.text = "${((p.endMs - now).coerceAtLeast(0L) / 60_000L).coerceAtLeast(1L)} min"
            tvInfoDesc.text = "Long-press OK to schedule a recording for ${p.title}."
        } else {
            tvInfoMeta.text = "No EPG data"; pbInfoProgress.progress = 0; tvInfoRemaining.text = ""
            tvInfoDesc.text = "Press OK to preview or open ${item.name}."
        }
    }

    private fun buildRows(focusFirst: Boolean) {
        val q = query.trim().lowercase()
        val list = channels.filter { (group == "ALL" || it.category.ifBlank { "General" } == group) && (q.isEmpty() || it.name.lowercase().contains(q)) }
        filteredCount = list.size; llLeft.removeAllViews(); llRight.removeAllViews(); activeChannelBg = null
        val (dStart, dEnd) = IptvRepository.getDayBounds(dayOff); val now = System.currentTimeMillis(); val totalW = dp((24 * 60 * dpMin).toInt())
        var firstBlock: View? = null; var firstItem: MediaItemModel? = null; var firstProgram: IptvRepository.GuideProgram? = null

        list.take(limit).forEach { item ->
            val rowBg = GradientDrawable().apply { setColor(Color.parseColor("#11161D")); setStroke(dp(1), Color.parseColor("#1F2733")) }
            llLeft.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(leftW), dp(rowH)); background = rowBg
                addView(TextView(this@TvGuideActivity).apply {
                    text = badgeText(item.name); textSize = 10f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE); gravity = Gravity.CENTER
                    background = GradientDrawable().apply { setColor(Color.parseColor("#1E3A8A")); cornerRadius = dp(6).toFloat() }
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(34)).apply { rightMargin = dp(8) }
                })
                addView(TextView(this@TvGuideActivity).apply { text = item.name; textSize = 13f; setTextColor(Color.parseColor("#F1F5F9")); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            })
            val row = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(totalW, dp(rowH)); setBackgroundColor(Color.parseColor("#0D1218")) }
            val programs = IptvRepository.getProgramsForChannel(item, dStart, dEnd).sortedBy { it.startMs }
            if (programs.isEmpty()) {
                val bg = GradientDrawable().apply { setColor(Color.parseColor("#171C22")); setStroke(dp(1), Color.parseColor("#0B0F14")) }
                val v = TextView(this).apply {
                    text = "No information"; textSize = 13f; setTextColor(Color.parseColor("#9CA3AF")); gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), 0, dp(12), 0); background = bg; isFocusable = true; isFocusableInTouchMode = false
                    setOnFocusChangeListener { view, f -> bg.setColor(Color.parseColor(if (f) "#D1D5DB" else "#171C22")); setTextColor(Color.parseColor(if (f) "#0B0F14" else "#9CA3AF")); if (f) { highlightChannelRow(rowBg); updateInspector(item, null); view.bringToFront() } }
                    setOnClickListener { onChannelTap(item) }
                }
                row.addView(v, FrameLayout.LayoutParams(totalW, dp(rowH - 2)).apply { topMargin = dp(1) })
                if (firstBlock == null) { firstBlock = v; firstItem = item; firstProgram = null }
            } else {
                programs.forEach { p ->
                    val sMin = ((p.startMs - dStart) / 60_000.0).coerceIn(0.0, 1440.0)
                    val eMin = ((p.endMs - dStart) / 60_000.0).coerceIn(sMin, 1440.0)
                    val isNow = dayOff == 0 && now in p.startMs..p.endMs
                    val bg = GradientDrawable().apply { setColor(Color.parseColor(if (isNow) "#2B3038" else "#1C2127")); setStroke(dp(1), Color.parseColor("#0B0F14")) }
                    val v = TextView(this).apply {
                        text = p.title; textSize = 14f; setTextColor(Color.parseColor("#E5E7EB")); gravity = Gravity.CENTER_VERTICAL
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, dp(12), 0); background = bg; isFocusable = true; isFocusableInTouchMode = false
                        setOnFocusChangeListener { view, f ->
                            bg.setColor(Color.parseColor(when { f -> "#D1D5DB"; isNow -> "#2B3038"; else -> "#1C2127" }))
                            setTextColor(Color.parseColor(if (f) "#0B0F14" else "#E5E7EB"))
                            if (f) { highlightChannelRow(rowBg); updateInspector(item, p); view.bringToFront() }
                        }
                        setOnClickListener { onChannelTap(item) }; setOnLongClickListener { record(item, p); true }
                    }
                    row.addView(v, FrameLayout.LayoutParams(dp(((eMin - sMin).coerceAtLeast(15.0) * dpMin).toInt()).coerceAtLeast(dp(40)), dp(rowH - 2)).apply { leftMargin = dp((sMin * dpMin).toInt()); topMargin = dp(1) })
                    if (firstBlock == null) { firstBlock = v; firstItem = item; firstProgram = p }
                }
            }
            llRight.addView(row)
        }
        if (firstItem != null) updateInspector(firstItem!!, firstProgram)
        if (focusFirst && firstBlock != null) llRight.post { firstBlock?.requestFocus() }
    }
    private fun updateNow() {
        val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, dayOff) }
        rulerClock.text = rulerFormat.format(c.time)
        if (dayOff != 0) { nowLine.visibility = View.GONE; nowDot.visibility = View.GONE; return }
        nowLine.visibility = View.VISIBLE; nowDot.visibility = View.VISIBLE
        val nowCal = Calendar.getInstance()
        val x = dp(((nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)) * dpMin).toInt()).toFloat()
        nowLine.translationX = x; nowDot.translationX = x - dp(4)
    }

    private fun rebuild(focusFirst: Boolean) { buildGroups(); buildDates(); buildRows(focusFirst); updateNow() }
    private fun buildGroups() { llGroups.removeAllViews(); (listOf("ALL") + channels.map { it.category.ifBlank { "General" } }.distinct().sorted()).forEach { g -> llGroups.addView(pill(if (g == "ALL") "All" else g, g == group) { group = g; limit = 60; buildGroups(); buildRows(true) }) } }
    private fun buildDates() { llDates.removeAllViews(); listOf(-1 to "Yesterday", 0 to "Today", 1 to "Tomorrow").forEach { (off, label) -> llDates.addView(pill(label, off == dayOff) { dayOff = off; limit = 60; buildDates(); buildRows(true); updateNow(); scrollNow() }) } }

    private fun maybeLoadMore(y: Int, sv: ScrollView) {
        val child = sv.getChildAt(0) ?: return
        if (!loadingMore && limit < filteredCount && y >= child.height - sv.height - dp(160)) {
            loadingMore = true; limit += 60; buildRows(false)
            sv.post { sv.scrollTo(sv.scrollX, y); syncing = true; if (sv === svLeft) svRight.scrollTo(svRight.scrollX, y) else svLeft.scrollTo(svLeft.scrollX, y); syncing = false; loadingMore = false }
        }
    }

    private fun onChannelTap(item: MediaItemModel) { if (inlineItem?.streamUrl == item.streamUrl && player != null) openFull(item) else playInline(item) }
    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        val exo = player ?: ExoPlayer.Builder(this).build().also { player = it }
        previewView.player = exo; exo.setMediaItem(MediaItem.fromUri(item.streamUrl)); exo.prepare(); exo.playWhenReady = true; inlineItem = item
    }
    private fun openFull(item: MediaItemModel) {
        launchedFullPlayer = true; player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply { putExtra("STREAM_URL", item.streamUrl); putExtra("TITLE", item.name); putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls)) })
    }

    override fun onResume() { super.onResume(); if (launchedFullPlayer) { launchedFullPlayer = false; player?.stop(); inlineItem = null } else if (inlineItem != null) { player?.playWhenReady = true } }
    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { previewView.player = null; player?.release(); player = null; super.onDestroy() }

    private fun scrollNow() { hScroll.post { val c = Calendar.getInstance(); val m = if (dayOff == 0) ((c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) - 60).coerceAtLeast(0) else 900; hScroll.smoothScrollTo(dp((m * dpMin).toInt()), 0) } }
    private fun record(item: MediaItemModel, p: IptvRepository.GuideProgram) {
        val now = System.currentTimeMillis(); val s = maxOf(now, p.startMs); val e = if (p.endMs > s) p.endMs else s + 3600_000L
        RecordingManager.scheduleRecording(this, ScheduledRecording("rec_$now", "${item.name} - ${p.title}", item.streamUrl, s, e, if (s <= now + 2000) "RECORDING" else "SCHEDULED"))
        Toast.makeText(this, "Scheduled: ${p.title}", Toast.LENGTH_SHORT).show()
    }
    private fun search() {
        val ed = EditText(this).apply { setText(query); hint = "Channel name" }
        AlertDialog.Builder(this).setTitle("Search").setView(ed).setPositiveButton("OK") { _, _ -> query = ed.text.toString().trim(); limit = 60; buildRows(true) }.setNegativeButton("Cancel", null).show()
    }
    private fun pill(label: String, active: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(if (active) Color.WHITE else Color.parseColor("#94A3B8")); gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(Color.parseColor(if (active) "#1E3A5F" else "#141A22")); setStroke(dp(1), Color.parseColor(if (active) "#93C5FD" else "#2A3340")); cornerRadius = dp(6).toFloat() }
        setPadding(dp(10), dp(6), dp(10), dp(6)); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) }; isFocusable = true; isFocusableInTouchMode = false; setOnClickListener { onClick() }
    }
    private fun btn(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(Color.parseColor("#141A22")); setStroke(dp(1), Color.parseColor("#2A3340")); cornerRadius = dp(6).toFloat() }
        setPadding(dp(10), dp(6), dp(10), dp(6)); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) }; isFocusable = true; isFocusableInTouchMode = false; setOnClickListener { onClick() }
    }
    private fun badgeText(name: String): String {
        val s = name.substringAfter(":").trim()
        val cleaned = s.replace(Regex("^(US|UK|CA|USA|PM)\\s*", RegexOption.IGNORE_CASE), "")
        return cleaned.take(3).uppercase().ifBlank { s.take(2).uppercase() }
    }
    private fun hWrap(v: View) = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFocusable = false; addView(v) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
