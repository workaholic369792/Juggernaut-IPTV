package com.juggernaut.iptv.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.juggernaut.iptv.R
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.databinding.ActivityBrowserBinding
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel

class BrowserActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBrowserBinding
    private var fullList: List<MediaItemModel> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBrowserBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val typeName = intent.getStringExtra("CONTENT_TYPE") ?: ContentType.LIVE.name
        val type = ContentType.valueOf(typeName)

        binding.tvSectionTitle.text = "JUGGERNAUT • ${type.name}"
        fullList = when (type) {
            ContentType.LIVE -> IptvRepository.liveItems
            ContentType.VOD -> IptvRepository.vodItems
            ContentType.SERIES -> IptvRepository.seriesItems
        }

        binding.rvItems.layoutManager = LinearLayoutManager(this)
        val adapter = MediaAdapter(fullList) { item ->
            val i = Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", item.streamUrl)
                putExtra("TITLE", item.name)
                putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls))
            }
            startActivity(i)
        }
        binding.rvItems.adapter = adapter

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                adapter.updateList(if (q.isEmpty()) fullList else fullList.filter { it.name.lowercase().contains(q) })
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    class MediaAdapter(
        private var items: List<MediaItemModel>,
        private val onClick: (MediaItemModel) -> Unit
    ) : RecyclerView.Adapter<MediaAdapter.VH>() {

        class VH(val container: LinearLayout, val title: TextView, val sub: TextView) : RecyclerView.ViewHolder(container)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(ctx, R.drawable.bg_glass_card)
                setPadding(28, 20, 28, 20)
                isFocusable = true
                isClickable = true
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
            }
            val t = TextView(ctx).apply {
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                textSize = 17f
            }
            val s = TextView(ctx).apply {
                setTextColor(ContextCompat.getColor(ctx, R.color.neon_cyan))
                textSize = 13f
            }
            box.addView(t)
            box.addView(s)
            return VH(box, t, s)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.name
            if (item.type == ContentType.LIVE) {
                val (now, next) = IptvRepository.getNowAndNext(item.epgChannelId)
                val backupTag = if (item.fallbackUrls.isNotEmpty()) " • ${item.fallbackUrls.size + 1} Auto-Failover Feeds" else ""
                holder.sub.text = "$now  $next$backupTag"
            } else {
                holder.sub.text = item.category
            }
            holder.container.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size

        fun updateList(newList: List<MediaItemModel>) {
            items = newList
            notifyDataSetChanged()
        }
    }
}
