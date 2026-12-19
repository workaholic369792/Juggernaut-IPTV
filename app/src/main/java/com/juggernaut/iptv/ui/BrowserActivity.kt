package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import com.juggernaut.iptv.recording.RecordingManager
import com.juggernaut.iptv.recording.ScheduledRecording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BrowserActivity : AppCompatActivity() {
    private lateinit var prefs: PrefsManager
    private lateinit var contentType: ContentType
    private lateinit var mediaAdapter: MediaAdapter
    private lateinit var rvItems: RecyclerView
    private lateinit var tvHeader: TextView
    private var rawList: List<MediaItemModel> = emptyList()
    private var activeCategories: List<String> = emptyList()
    private var selectedCategory = "ALL"
    private var filteredList: List<MediaItemModel> = emptyList()
    private var loadedCount = 0
    private var filterJob: Job? = null
    private var guideMode = false
    private var player: ExoPlayer? = null
    private var playerContainer: LinearLayout? = null
    private var playerView: PlayerView? = null
    private var currentInline: MediaItemModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        contentType = ContentType.valueOf(intent.getStringExtra("CONTENT_TYPE") ?: ContentType.LIVE.name)
        guideMode = intent.getBooleanExtra("GUIDE_MODE", false)
        rawList = when (contentType) {
            ContentType.LIVE -> IptvRepository.liveItems
            ContentType.VOD -> IptvRepository.vodItems
            ContentType.SERIES -> IptvRepository.seriesItems
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }

        playerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = LinearLayout.GONE
            background = GradientDrawable().apply { setColor(Color.BLACK); setStroke(dp(2), Color.parseColor("#22D3EE")); cornerRadius = dp(12).toFloat() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(180)).apply { bottomMargin = dp(8) }
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        }
        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        }
        frame.addView(playerView)
        frame.addView(TextView(this).apply {
            text = "⛶ Tap again for Full Screen"; textSize = 11f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(Color.parseColor("#AA000000")); cornerRadius = dp(8).toFloat() }
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = FrameLayout.LayoutParams(-2, -2).apply { gravity = Gravity.BOTTOM or Gravity.END; setMargins(dp(6), dp(6), dp(6), dp(6)) }
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        })
        playerContainer?.addView(frame); root.addView(playerContainer)

        val topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tvHeader = TextView(this).apply {
            text = if (guideMode) "TV GUIDE" else contentType.name
            textSize = 20f; setTextColor(Color.parseColor("#22D3EE"))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val catBg = GradientDrawable().apply { setColor(Color.parseColor("#4C1D95")); setStroke(dp(2), Color.parseColor("#A855F7")); cornerRadius = dp(16).toFloat() }
        val btnCats = TextView(this).apply {
            text = "☰ Categories"; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = catBg; setPadding(dp(16), dp(8), dp(16), dp(8))
            isFocusable = true; isFocusableInTouchMode = false
            setOnFocusChangeListener { v, f ->
                catBg.setStroke(dp(if (f) 6 else 2), if (f) Color.WHITE else Color.parseColor("#A855F7"))
                v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(100).start()
            }
            setOnClickListener { showCategoriesModal() }
        }
        topBar.addView(tvHeader); topBar.addView(btnCats); root.addView(topBar)

        rvItems = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@BrowserActivity)
            setHasFixedSize(true)
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) }
        }
        mediaAdapter = MediaAdapter(mutableListOf(), guideMode, onClick = { handleItemClick(it) }, onRecord = { showRecordDialog(it) })
        rvItems.adapter = mediaAdapter
        root.addView(rvItems)
        setContentView(root)

        lifecycleScope.launch {
            activeCategories = withContext(Dispatchers.Default) {
                rawList.map { it.category.ifBlank { "General" } }.distinct().sorted()
            }
            refresh()
        }
    }

    private fun handleItemClick(item: MediaItemModel) {
        if (currentInline?.streamUrl == item.streamUrl && player != null) openFullScreen(item) else playInline(item)
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        if (player == null) player = ExoPlayer.Builder(this).build()
        playerView?.player = player
        player?.apply { setMediaItem(MediaItem.fromUri(item.streamUrl)); prepare(); playWhenReady = true }
        currentInline = item
        playerContainer?.visibility = LinearLayout.VISIBLE
        mediaAdapter.setPlayingUrl(item.streamUrl)
    }

    private fun openFullScreen(item: MediaItemModel) {
        player?.pause()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", item.streamUrl); putExtra("TITLE", item.name)
            putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls))
        })
    }

    override fun onResume() {
        super.onResume()
        if (currentInline != null) {
            player?.pause(); currentInline = null
            playerContainer?.visibility = LinearLayout.GONE
            mediaAdapter.setPlayingUrl(null)
        }
    }

    private fun showRecordDialog(item: MediaItemModel) {
        val now = System.currentTimeMillis(); val hourMs = 3600_000L
        val (nowShow, _) = IptvRepository.getNowAndNext(item.epgChannelId, item.category, item.name)
        AlertDialog.Builder(this).setTitle("Record ${item.name}")
            .setItems(arrayOf("Record Now: $nowShow")) { _, _ ->
                RecordingManager.scheduleRecording(this, ScheduledRecording("rec_$now", "${item.name} - $nowShow", item.streamUrl, now, now + hourMs, "RECORDING"))
                Toast.makeText(this, "Recording started", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showCategoriesModal() {
        val options = (listOf("ALL") + activeCategories).toTypedArray()
        AlertDialog.Builder(this).setTitle("Categories")
            .setItems(options) { _, which -> selectedCategory = options[which]; refresh() }
            .setNeutralButton("Groups") { _, _ -> startActivity(Intent(this, GroupPickerActivity::class.java)); finish() }
            .setNegativeButton("Close", null).show()
    }

    private fun refresh() {
        filterJob?.cancel()
        val cat = selectedCategory
        filterJob = lifecycleScope.launch {
            filteredList = withContext(Dispatchers.Default) {
                rawList.filter { cat == "ALL" || it.category.ifBlank { "General" } == cat }
            }
            loadedCount = 0; mediaAdapter.clear(); loadNextPage()
        }
    }

    private fun loadNextPage() {
        if (loadedCount >= filteredList.size) return
        val end = minOf(loadedCount + 150, filteredList.size)
        mediaAdapter.append(filteredList.subList(loadedCount, end)); loadedCount = end
    }

    override fun onStop() { super.onStop(); player?.pause() }
    override fun onDestroy() { player?.release(); player = null; super.onDestroy() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    class MediaAdapter(
        private val items: MutableList<MediaItemModel>, private val guideMode: Boolean,
        private val onClick: (MediaItemModel) -> Unit, private val onRecord: (MediaItemModel) -> Unit
    ) : RecyclerView.Adapter<MediaAdapter.VH>() {
        private var playingUrl: String? = null
        fun setPlayingUrl(url: String?) { playingUrl = url; notifyDataSetChanged() }
        class VH(val box: LinearLayout, val title: TextView, val sub: TextView, val btnRecord: TextView) : RecyclerView.ViewHolder(box)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context; val d = ctx.resources.displayMetrics.density
            val boxBg = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke((2*d).toInt(), Color.parseColor("#334155")); cornerRadius = 16f*d }
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = boxBg
                setPadding((14*d).toInt(), (10*d).toInt(), (14*d).toInt(), (10*d).toInt())
                layoutParams = ViewGroup.MarginLayoutParams(-1, -2).apply { bottomMargin = (8*d).toInt() }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    boxBg.setStroke(if (f) (6*d).toInt() else (2*d).toInt(), if (f) Color.WHITE else Color.parseColor("#334155"))
                    v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(80).start()
                }
            }
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
            val t = TextView(ctx).apply { setTextColor(Color.WHITE); textSize = 15f }
            val s = TextView(ctx).apply { setTextColor(Color.parseColor("#22D3EE")); textSize = 12f }
            col.addView(t); col.addView(s)
            val recBg = GradientDrawable().apply { setColor(Color.parseColor("#7F1D1D")); setStroke((2*d).toInt(), Color.parseColor("#EF4444")); cornerRadius = 12f*d }
            val rec = TextView(ctx).apply {
                text = "⏺ Record"; textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = recBg; setPadding((12*d).toInt(), (6*d).toInt(), (12*d).toInt(), (6*d).toInt())
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    recBg.setStroke(if (f) (5*d).toInt() else (2*d).toInt(), if (f) Color.WHITE else Color.parseColor("#EF4444"))
                    v.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(80).start()
                }
            }
            box.addView(col); box.addView(rec)
            return VH(box, t, s, rec)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val playing = item.streamUrl == playingUrl
            holder.title.text = if (playing) "▶ ${item.name} (tap for Full Screen)" else item.name
            if (item.type == ContentType.LIVE) {
                val (nowShow, nextShow) = IptvRepository.getNowAndNext(item.epgChannelId, item.category, item.name)
                val cleanNext = if (nextShow.startsWith("Next:", true)) nextShow else "Next: $nextShow"
                holder.sub.text = if (guideMode) "🟢 $nowShow • $cleanNext" else "▶ $nowShow • $cleanNext"
                holder.btnRecord.visibility = TextView.VISIBLE
            } else {
                holder.sub.text = item.category; holder.btnRecord.visibility = TextView.GONE
            }
            holder.box.setOnClickListener { onClick(item) }
            holder.btnRecord.setOnClickListener { onRecord(item) }
            if (position == 0) holder.box.post { if (!holder.box.hasFocus()) holder.box.requestFocus() }
        }

        override fun getItemCount() = items.size
        fun clear() { items.clear(); notifyDataSetChanged() }
        fun append(more: List<MediaItemModel>) { val s = items.size; items.addAll(more); notifyItemRangeInserted(s, more.size) }
    }
}
