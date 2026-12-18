package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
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
    private var selectedCategory: String = "ALL"
    private var filteredList: List<MediaItemModel> = emptyList()
    private var loadedCount = 0
    private var filterJob: Job? = null

    private val PAGE_SIZE = 150

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)

        val typeName = intent.getStringExtra("CONTENT_TYPE") ?: ContentType.LIVE.name
        contentType = ContentType.valueOf(typeName)
        rawList = when (contentType) {
            ContentType.LIVE -> IptvRepository.liveItems
            ContentType.VOD -> IptvRepository.vodItems
            ContentType.SERIES -> IptvRepository.seriesItems
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(28, 24, 28, 16)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvHeader = TextView(this).apply {
            text = contentType.name
            textSize = 24f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCats = TextView(this).apply {
            text = "☰ Categories"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4C1D95"))
                setStroke(2, Color.parseColor("#A855F7"))
                cornerRadius = 20f
            }
            setPadding(26, 14, 26, 14)
            isFocusable = true
            isFocusableInTouchMode = false
            setOnFocusChangeListener { v, hasFocus ->
                v.animate().scaleX(if (hasFocus) 1.08f else 1f).scaleY(if (hasFocus) 1.08f else 1f).setDuration(120).start()
                v.alpha = if (hasFocus) 1f else 0.88f
            }
            setOnClickListener { showCategoriesModal() }
        }
        topBar.addView(tvHeader)
        topBar.addView(btnCats)
        root.addView(topBar)

        rvItems = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@BrowserActivity)
            setHasFixedSize(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { topMargin = 18 }
        }
        mediaAdapter = MediaAdapter(mutableListOf()) { item ->
            prefs.addRecentItem(item)
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", item.streamUrl)
                putExtra("TITLE", item.name)
            })
        }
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

    private fun showCategoriesModal() {
        val visibleCats = activeCategories
        val options = (listOf("ALL") + visibleCats).toTypedArray()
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
                    (cat == "ALL" || itemCat == cat)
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

    class MediaAdapter(
        private val items: MutableList<MediaItemModel>,
        private val onClick: (MediaItemModel) -> Unit
    ) : RecyclerView.Adapter<MediaAdapter.VH>() {

        class VH(val box: LinearLayout, val title: TextView, val sub: TextView) : RecyclerView.ViewHolder(box)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#111827"))
                    setStroke(1, Color.parseColor("#334155"))
                    cornerRadius = 20f
                }
                setPadding(24, 20, 24, 20)
                isFocusable = true
                isFocusableInTouchMode = false
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
                setOnFocusChangeListener { v, hasFocus ->
                    v.animate()
                        .scaleX(if (hasFocus) 1.04f else 1f)
                        .scaleY(if (hasFocus) 1.04f else 1f)
                        .setDuration(120)
                        .start()
                    (v.background as? GradientDrawable)?.apply {
                        setStroke(if (hasFocus) 4 else 1, if (hasFocus) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                    }
                    v.alpha = if (hasFocus) 1f else 0.9f
                }
            }
            val t = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                textSize = 16f
            }
            val s = TextView(ctx).apply {
                setTextColor(Color.parseColor("#22D3EE"))
                textSize = 12f
            }
            box.addView(t)
            box.addView(s)
            return VH(box, t, s)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.name
            holder.sub.text = item.category
            holder.box.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size

        fun clear() {
            items.clear()
            notifyDataSetChanged()
        }

        fun append(more: List<MediaItemModel>) {
            val start = items.size
            items.addAll(more)
            notifyItemRangeInserted(start, more.size)
        }
    }
}
