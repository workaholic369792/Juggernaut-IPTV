package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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
    private lateinit var tvEpgStatus: TextView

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

    private val PAGE_SIZE = 150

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
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(22), dp(16), dp(22), dp(12))
        }

        // Small inline preview pane
        playerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = LinearLayout.GONE
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                setStroke(dp(2), Color.parseColor("#22D3EE"))
                cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(210)
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        }
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        }
        frame.addView(playerView)
        val fullBtn = TextView(this).apply {
            text = "⛶ Tap again for Full Screen"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#AA000000"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.BOTTOM or Gravity.END; margin = dp(8) }
            setOnClickListener { currentInline?.let { openFullScreen(it) } }
        }
        frame.addView(fullBtn)
        playerContainer?.addView(frame)
        root.addView(playerContainer)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvHeader = TextView(this).apply {
            text = if (guideMode) "TV GUIDE" else contentType.name
            textSize = 22f
            setTextColor(Color.parseColor("#22D3EE"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCats = TextView(this).apply {
            text = "☰ Categories"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4C1D95"))
                setStroke(dp(2), Color.parseColor("#A855F7"))
                cornerRadius = dp(18).toFloat()
            }
            setPadding(dp(20), dp(10), dp(20), dp(10))
            isFocusable = true
            isFocusableInTouchMode = false
            setOnClickListener { showCategoriesModal() }
        }
        topBar.addView(tvHeader)
        topBar.addView(btnCats)
        root.addView(topBar)

        val epgBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        tvEpgStatus = TextView(this).apply {
            text = IptvRepository.epgStatusText
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnRefreshEpg = TextView(this).apply {
            text = "🔄 Refresh EPG"
            textSize = 12f
            setTextColor(Color.parseColor("#22D3EE"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                setStroke(dp(1), Color.parseColor("#22D3EE"))
                cornerRadius = dp(12).toFloat()
            }
            isFocusable = true
            isFocusableInTouchMode = false
            setOnClickListener {
                val portal = prefs.getPortal() ?: return@setOnClickListener
                tvEpgStatus.text = "Refreshing EPG..."
                lifecycleScope.launch {
                    val (ok, msg) = withContext(Dispatchers.IO) { IptvRepository.reloadEpgOnly(portal) }
                    tvEpgStatus.text = msg
                    if (ok) mediaAdapter.notifyDataSetChanged()
                }
            }
        }
        epgBar.addView(tvEpgStatus)
        epgBar.addView(btnRefreshEpg)
        root.addView(epgBar)

        rvItems = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@BrowserActivity)
            setHasFixedSize(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { topMargin = dp(6) }
        }
        mediaAdapter = MediaAdapter(
            mutableListOf(),
            guideMode,
            onClick = { item -> handleItemClick(item) },
            onRecord = { item -> showRecordDialog(item) }
        )
        rvItems.adapter = mediaAdapter
        root.addView(rvItems)
        setContentView(root)

        rvItems.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && loadedCount < filteredList.size) {
                    val lm = rvItems.layoutManager as LinearLayoutManager
                    if (lm.findLastVisibleItemPosition() >= loadedCount - 15) loadNextPage()
                }
            }
        })

        lifecycleScope.launch {
            activeCategories = withContext(Dispatchers.Default) {
                rawList.map { it.category.ifBlank { "General" } }.distinct().sorted()
            }
            refresh()
        }
    }

    // First tap = small inline pane. Second tap on same channel = full screen.
    private fun handleItemClick(item: MediaItemModel) {
        if (currentInline?.streamUrl == item.streamUrl && player != null) {
            openFullScreen(item)
        } else {
            playInline(item)
        }
    }

    private fun playInline(item: MediaItemModel) {
        prefs.addRecentItem(item)
        if (player == null) {
            player = ExoPlayer.Builder(this).build()
        }
        playerView?.player = player
        player?.let { exo ->
            exo.setMediaItem(MediaItem.fromUri(item.streamUrl))
            exo.prepare()
            exo.playWhenReady = true
        }
        currentInline = item
        tvHeader.text = "▶ Preview: ${item.name}"
        playerContainer?.visibility = LinearLayout.VISIBLE
        mediaAdapter.setPlayingUrl(item.streamUrl)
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
        // Guide stays visible when returning; keep inline paused until tapped again
        if (currentInline != null && player != null) {
            player?.pause()
            mediaAdapter.setPlayingUrl(null)
            currentInline = null
            playerContainer?.visibility = LinearLayout.GONE
        }
    }

    private fun showRecordDialog(item: MediaItemModel) {
        val now = System.currentTimeMillis()
        val hourMs = 3600_000L
        val nextStart = ((now / hourMs) + 1) * hourMs
        val nextEnd = nextStart + hourMs
        val (nowShow, nextShowRaw) = IptvRepository.getNowAndNext(item.epgChannelId, item.category, item.name)
        val nextShow = nextShowRaw.removePrefix("Next:").trim().ifBlank { "Upcoming Show" }

        AlertDialog.Builder(this)
            .setTitle("Record • ${item.name}")
            .setItems(arrayOf("⏺ Record Now (1 hour): $nowShow", "📅 Schedule Upcoming (1 hour): $nextShow")) { _, which ->
                val id = "rec_${System.currentTimeMillis()}"
                if (which == 0) {
                    RecordingManager.scheduleRecording(
                        this,
                        ScheduledRecording(id, "${item.name} - $nowShow", item.streamUrl, now, now + hourMs, "RECORDING")
                    )
                    Toast.makeText(this, "Recording started: $nowShow", Toast.LENGTH_SHORT).show()
                } else {
                    RecordingManager.scheduleRecording(
                        this,
                        ScheduledRecording(id, "${item.name} - $nextShow", item.streamUrl, nextStart, nextEnd, "SCHEDULED")
                    )
                    Toast.makeText(this, "Scheduled: $nextShow", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCategoriesModal() {
        val options = (listOf("ALL") + activeCategories).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Categories")
            .setItems(options) { _, which ->
                selectedCategory = options[which]
                refresh()
            }
            .setNeutralButton("Reset Groups") { _, _ ->
                startActivity(Intent(this, GroupPickerActivity::class.java))
                finish()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun refresh() {
        filterJob?.cancel()
        val cat = selectedCategory
        filterJob = lifecycleScope.launch {
            val list = withContext(Dispatchers.Default) {
                rawList.filter { item ->
                    val itemCat = item.category.ifBlank { "General" }
                    cat == "ALL" || itemCat == cat
                }
            }
            filteredList = list
            loadedCount = 0
            mediaAdapter.clear()
            loadNextPage()
        }
    }

    private fun loadNextPage() {
        if (loadedCount >= filteredList.size) return
        val end = minOf(loadedCount + PAGE_SIZE, filteredList.size)
        mediaAdapter.append(filteredList.subList(loadedCount, end))
        loadedCount = end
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    class MediaAdapter(
        private val items: MutableList<MediaItemModel>,
        private val guideMode: Boolean,
        private val onClick: (MediaItemModel) -> Unit,
        private val onRecord: (MediaItemModel) -> Unit
    ) : RecyclerView.Adapter<MediaAdapter.VH>() {

        private var playingUrl: String? = null

        fun setPlayingUrl(url: String?) {
            playingUrl = url
            notifyDataSetChanged()
        }

        class VH(val box: LinearLayout, val title: TextView, val sub: TextView, val btnRecord: TextView) : RecyclerView.ViewHolder(box)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#111827"))
                    setStroke(dp(ctx, 1), Color.parseColor("#334155"))
                    cornerRadius = dp(ctx, 18).toFloat()
                }
                setPadding(dp(ctx, 18), dp(ctx, 14), dp(ctx, 18), dp(ctx, 14))
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(ctx, 10) }
                isFocusable = true
                isFocusableInTouchMode = false
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val t = TextView(ctx).apply { setTextColor(Color.WHITE); textSize = 16f }
            val s = TextView(ctx).apply { setTextColor(Color.parseColor("#22D3EE")); textSize = 12f; setPadding(0, dp(ctx, 4), 0, 0) }
            textCol.addView(t); textCol.addView(s)

            val recBtn = TextView(ctx).apply {
                text = "⏺ Record"
                textSize = 12f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#7F1D1D"))
                    setStroke(dp(ctx, 2), Color.parseColor("#EF4444"))
                    cornerRadius = dp(ctx, 14).toFloat()
                }
                setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
                isFocusable = true
                isFocusableInTouchMode = false
            }
            box.addView(textCol)
            box.addView(recBtn)
            return VH(box, t, s, recBtn)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val isPlaying = item.streamUrl == playingUrl
            holder.title.text = if (isPlaying) "▶ ${item.name} (tap for Full Screen)" else item.name

            if (item.type == ContentType.LIVE) {
                val (nowShow, nextShow) = IptvRepository.getNowAndNext(item.epgChannelId, item.category, item.name)
                val cleanNext = if (nextShow.startsWith("Next:", true)) nextShow else "Next: $nextShow"
                holder.sub.text = if (guideMode) "🟢 NOW: $nowShow • $cleanNext" else "▶ $nowShow • $cleanNext"
                holder.btnRecord.visibility = TextView.VISIBLE
            } else {
                holder.sub.text = item.category
                holder.btnRecord.visibility = TextView.GONE
            }
            holder.box.setOnClickListener { onClick(item) }
            holder.btnRecord.setOnClickListener { onRecord(item) }
        }

        override fun getItemCount() = items.size
        fun clear() { items.clear(); notifyDataSetChanged() }
        fun append(more: List<MediaItemModel>) {
            val start = items.size
            items.addAll(more)
            notifyItemRangeInserted(start, more.size)
        }
        private fun dp(ctx: android.content.Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    }
}
