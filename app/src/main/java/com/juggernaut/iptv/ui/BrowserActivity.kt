package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.juggernaut.iptv.R
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.databinding.ActivityBrowserBinding
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BrowserActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBrowserBinding
    private lateinit var prefs: PrefsManager
    private lateinit var contentType: ContentType

    private var rawList: List<MediaItemModel> = emptyList()
    private var allCategories: List<String> = emptyList()
    private var selectedCategory: String = "ALL"

    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var mediaAdapter: MediaAdapter
    private var filterJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBrowserBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        val typeName = intent.getStringExtra("CONTENT_TYPE") ?: ContentType.LIVE.name
        contentType = ContentType.valueOf(typeName)

        binding.tvSectionTitle.text = "JUGGERNAUT • ${contentType.name}"
        rawList = when (contentType) {
            ContentType.LIVE -> IptvRepository.liveItems
            ContentType.VOD -> IptvRepository.vodItems
            ContentType.SERIES -> IptvRepository.seriesItems
        }

        // Important: fixed size prevents RecyclerView measurement crashes on huge lists
        binding.rvCategories.setHasFixedSize(true)
        binding.rvItems.setHasFixedSize(true)

        binding.rvCategories.layoutManager = LinearLayoutManager(this)
        categoryAdapter = CategoryAdapter(emptyList(), selectedCategory) { chosen ->
            selectedCategory = chosen
            refreshFilteredContent()
        }
        binding.rvCategories.adapter = categoryAdapter

        binding.rvItems.layoutManager = LinearLayoutManager(this)
        mediaAdapter = MediaAdapter(
            emptyList(),
            onClick = { item ->
                val i = Intent(this, PlayerActivity::class.java).apply {
                    putExtra("STREAM_URL", item.streamUrl)
                    putExtra("TITLE", item.name)
                    putStringArrayListExtra("FALLBACKS", ArrayList(item.fallbackUrls))
                }
                startActivity(i)
            },
            onLongClick = { item ->
                showHideChannelDialog(item)
            }
        )
        binding.rvItems.adapter = mediaAdapter

        binding.btnManageGroups.setOnClickListener { showManageGroupsDialog() }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { refreshFilteredContent() }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        // Build categories off main thread, then select first visible category (not ALL)
        lifecycleScope.launch {
            allCategories = withContext(Dispatchers.Default) {
                rawList.map { it.category.ifBlank { "General" } }.distinct().sorted()
            }

            val hiddenCats = prefs.getHiddenCategories(contentType.name)
            val firstVisible = allCategories.firstOrNull { !hiddenCats.contains(it) } ?: "ALL"
            selectedCategory = firstVisible

            refreshFilteredContent()
        }
    }

    private fun refreshFilteredContent() {
        filterJob?.cancel()

        val hiddenCats = prefs.getHiddenCategories(contentType.name)
        val hiddenChannels = prefs.getHiddenChannels(contentType.name)
        val visibleCats = listOf("ALL") + allCategories.filterNot { hiddenCats.contains(it) }

        if (!visibleCats.contains(selectedCategory)) {
            selectedCategory = if (visibleCats.size > 1) visibleCats[1] else "ALL"
        }
        categoryAdapter.update(visibleCats, selectedCategory)

        val query = binding.etSearch.text?.toString()?.trim()?.lowercase().orEmpty()
        val catToFilter = selectedCategory

        filterJob = lifecycleScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                val base = if (catToFilter == "ALL") {
                    rawList
                } else {
                    rawList.filter { it.category.ifBlank { "General" } == catToFilter }
                }

                base.filter { item ->
                    val cat = item.category.ifBlank { "General" }
                    val notHiddenCat = !hiddenCats.contains(cat)
                    val notHiddenChannel = !hiddenChannels.contains(item.streamUrl)
                    val matchesQuery = query.isEmpty() || item.name.lowercase().contains(query)
                    notHiddenCat && notHiddenChannel && matchesQuery
                }
            }
            mediaAdapter.updateList(filtered)
        }
    }

    private fun showHideChannelDialog(item: MediaItemModel) {
        val hidden = prefs.getHiddenChannels(contentType.name).toMutableSet()
        val isHidden = hidden.contains(item.streamUrl)
        val actionLabel = if (isHidden) "SHOW CHANNEL" else "HIDE CHANNEL"

        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setMessage("Category: ${item.category}")
            .setPositiveButton(actionLabel) { _, _ ->
                if (isHidden) {
                    hidden.remove(item.streamUrl)
                    Toast.makeText(this, "Channel restored", Toast.LENGTH_SHORT).show()
                } else {
                    hidden.add(item.streamUrl)
                    Toast.makeText(this, "Channel hidden", Toast.LENGTH_SHORT).show()
                }
                prefs.setHiddenChannels(contentType.name, hidden)
                refreshFilteredContent()
            }
            .setNeutralButton("SHOW ALL HIDDEN") { _, _ ->
                prefs.setHiddenChannels(contentType.name, emptySet())
                Toast.makeText(this, "All hidden channels restored", Toast.LENGTH_SHORT).show()
                refreshFilteredContent()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun showManageGroupsDialog() {
        if (allCategories.isEmpty()) return
        val hidden = prefs.getHiddenCategories(contentType.name).toMutableSet()
        val labels = allCategories.toTypedArray()
        val checkedStates = BooleanArray(labels.size) { idx -> !hidden.contains(labels[idx]) }

        AlertDialog.Builder(this)
            .setTitle("Visible Countries & Groups (Uncheck to Hide)")
            .setMultiChoiceItems(labels, checkedStates) { _, which, isChecked ->
                val catName = labels[which]
                if (isChecked) hidden.remove(catName) else hidden.add(catName)
            }
            .setPositiveButton("SAVE") { _, _ ->
                prefs.setHiddenCategories(contentType.name, hidden)
                refreshFilteredContent()
            }
            .setNeutralButton("SHOW ALL") { _, _ ->
                prefs.setHiddenCategories(contentType.name, emptySet())
                refreshFilteredContent()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    class CategoryAdapter(
        private var categories: List<String>,
        private var active: String,
        private val onSelect: (String) -> Unit
    ) : RecyclerView.Adapter<CategoryAdapter.CatVH>() {

        class CatVH(val tv: TextView) : RecyclerView.ViewHolder(tv)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CatVH {
            val ctx = parent.context
            val tv = TextView(ctx).apply {
                background = ContextCompat.getDrawable(ctx, R.drawable.bg_glass_card)
                setPadding(22, 18, 22, 18)
                textSize = 14f
                isFocusable = true
                isClickable = true
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 8 }
            }
            return CatVH(tv)
        }

        override fun onBindViewHolder(holder: CatVH, position: Int) {
            val cat = categories[position]
            val isSelected = cat == active
            holder.tv.text = cat
            holder.tv.setTextColor(
                ContextCompat.getColor(
                    holder.tv.context,
                    if (isSelected) R.color.neon_cyan else R.color.text_primary
                )
            )
            holder.tv.setOnClickListener { onSelect(cat) }
        }

        override fun getItemCount(): Int = categories.size

        fun update(newCats: List<String>, newActive: String) {
            categories = newCats
            active = newActive
            notifyDataSetChanged()
        }
    }

    class MediaAdapter(
        private var items: List<MediaItemModel>,
        private val onClick: (MediaItemModel) -> Unit,
        private val onLongClick: (MediaItemModel) -> Unit
    ) : RecyclerView.Adapter<MediaAdapter.VH>() {

        class VH(val container: LinearLayout, val title: TextView, val sub: TextView) : RecyclerView.ViewHolder(container)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(ctx, R.drawable.bg_glass_card)
                setPadding(24, 18, 24, 18)
                isFocusable = true
                isClickable = true
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 10 }
            }
            val t = TextView(ctx).apply {
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                textSize = 16f
            }
            val s = TextView(ctx).apply {
                setTextColor(ContextCompat.getColor(ctx, R.color.neon_cyan))
                textSize = 12f
            }
            box.addView(t)
            box.addView(s)
            return VH(box, t, s)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.name
            val backupTag = if (item.type == ContentType.LIVE && item.fallbackUrls.isNotEmpty()) {
                " • ${item.fallbackUrls.size + 1} Feeds"
            } else ""
            holder.sub.text = "[${item.category}]$backupTag"

            holder.container.setOnClickListener { onClick(item) }
            holder.container.setOnLongClickListener {
                onLongClick(item)
                true
            }
        }

        override fun getItemCount(): Int = items.size

        fun updateList(newList: List<MediaItemModel>) {
            items = newList
            notifyDataSetChanged()
        }
    }
}
