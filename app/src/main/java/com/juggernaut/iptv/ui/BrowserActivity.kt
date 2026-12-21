package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import kotlinx.coroutines.Dispatchers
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

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        contentType = ContentType.valueOf(intent.getStringExtra("CONTENT_TYPE") ?: ContentType.VOD.name)
        rawList = when (contentType) {
            ContentType.LIVE -> IptvRepository.liveItems
            ContentType.VOD -> IptvRepository.vodItems
            ContentType.SERIES -> IptvRepository.seriesItems
        }
        if (contentType == ContentType.VOD && rawList.isEmpty()) rawList = IptvRepository.rawVod

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tvHeader = TextView(this).apply {
            text = when (contentType) { ContentType.VOD -> "Movies / VOD"; ContentType.SERIES -> "Series"; else -> "Live TV" }
            textSize = 20f; setTextColor(Color.parseColor("#22D3EE")); layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val catBg = GradientDrawable().apply { setColor(Color.parseColor("#4C1D95")); setStroke(dp(2), Color.parseColor("#A855F7")); cornerRadius = dp(14).toFloat() }
        top.addView(tvHeader)
        top.addView(TextView(this).apply {
            text = "☰ Categories"; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = catBg; setPadding(dp(14), dp(8), dp(14), dp(8))
            tvFocus(this, catBg); setOnClickListener { showCategories() }
        })
        root.addView(top)

        rvItems = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@BrowserActivity)
            setHasFixedSize(true); isFocusable = false
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) }
        }
        mediaAdapter = MediaAdapter(mutableListOf()) { item ->
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", item.streamUrl); putExtra("TITLE", item.name)
            })
        }
        rvItems.adapter = mediaAdapter; root.addView(rvItems); setContentView(root)

        lifecycleScope.launch {
            activeCategories = withContext(Dispatchers.Default) {
                rawList.map { it.category.ifBlank { "General" } }.distinct().sorted()
            }
            refresh()
        }
    }

    private fun showCategories() {
        if (activeCategories.isEmpty()) {
            Toast.makeText(this, "No categories loaded", Toast.LENGTH_SHORT).show(); return
        }
        val opts = (listOf("ALL") + activeCategories).toTypedArray()
        AlertDialog.Builder(this).setTitle("Categories").setItems(opts) { _, which -> selectedCategory = opts[which]; refresh() }
            .setNegativeButton("Close", null).show()
    }

    private fun refresh() {
        filteredList = if (selectedCategory == "ALL") rawList else rawList.filter { it.category.ifBlank { "General" } == selectedCategory }
        mediaAdapter.setItems(filteredList)
        if (filteredList.isEmpty()) Toast.makeText(this, "No ${contentType.name} items loaded for this playlist", Toast.LENGTH_SHORT).show()
    }

    private fun tvFocus(v: android.view.View, bg: GradientDrawable) {
        v.isFocusable = true; v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, f ->
            bg.setStroke(dp(if (f) 4 else 2), if (f) Color.WHITE else Color.parseColor("#A855F7"))
            view.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(80).start()
        }
    }

    class MediaAdapter(private val items: MutableList<MediaItemModel>, private val onClick: (MediaItemModel) -> Unit) : RecyclerView.Adapter<MediaAdapter.VH>() {
        class VH(val box: LinearLayout, val title: TextView, val sub: TextView) : RecyclerView.ViewHolder(box)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val bg = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke(dp(ctx, 2), Color.parseColor("#334155")); cornerRadius = dp(ctx, 14).toFloat() }
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; background = bg
                setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
                layoutParams = ViewGroup.MarginLayoutParams(-1, -2).apply { bottomMargin = dp(ctx, 8) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    bg.setStroke(dp(ctx, if (f) 5 else 2), if (f) Color.WHITE else Color.parseColor("#334155"))
                    v.animate().scaleX(if (f) 1.03f else 1f).scaleY(if (f) 1.03f else 1f).setDuration(80).start()
                }
            }
            val t = TextView(ctx).apply { setTextColor(Color.WHITE); textSize = 15f }
            val s = TextView(ctx).apply { setTextColor(Color.parseColor("#22D3EE")); textSize = 12f }
            box.addView(t); box.addView(s)
            return VH(box, t, s)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.name; holder.sub.text = item.category
            holder.box.setOnClickListener { onClick(item) }
            if (position == 0) holder.box.post { if (!holder.box.hasFocus()) holder.box.requestFocus() }
        }

        override fun getItemCount() = items.size
        fun setItems(list: List<MediaItemModel>) { items.clear(); items.addAll(list); notifyDataSetChanged() }
        private fun dp(ctx: android.content.Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
