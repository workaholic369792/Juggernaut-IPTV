package com.juggernaut.iptv.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.recyclerview.widget.RecyclerView
import com.juggernaut.iptv.model.MediaItemModel

data class ChannelRowItem(
    val model: MediaItemModel,
    val number: String,
    val nowTitle: String,
    val nextTitle: String,
    val progress: Int,
    val badge: String
)

class LiveTvAdapter(
    private val onClick: (MediaItemModel) -> Unit,
    private val onLongClick: (MediaItemModel) -> Unit
) : RecyclerView.Adapter<LiveTvAdapter.VH>() {

    private val items = mutableListOf<ChannelRowItem>()
    private var playingUrl: String? = null
    private var selectedUrl: String? = null

    class VH(
        val root: LinearLayout,
        val number: TextView,
        val logoImg: ImageView,
        val logoText: TextView,
        val title: TextView,
        val badge: TextView,
        val now: TextView,
        val progress: ProgressBar
    ) : RecyclerView.ViewHolder(root)

    fun setItems(list: List<ChannelRowItem>) {
        items.clear(); items.addAll(list); notifyDataSetChanged()
    }

    fun addItems(more: List<ChannelRowItem>) {
        val s = items.size; items.addAll(more); notifyItemRangeInserted(s, more.size)
    }

    fun setPlaying(url: String?) {
        playingUrl = url; selectedUrl = url; notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val d = ctx.resources.displayMetrics.density
        val rootBg = GradientDrawable().apply {
            setColor(Color.parseColor("#111720"))
            setStroke((1 * d).toInt(), Color.parseColor("#263142"))
            cornerRadius = 10f * d
        }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rootBg
            setPadding((8 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (6 * d).toInt() }
            isFocusable = true; isFocusableInTouchMode = false
            setOnFocusChangeListener { v, hasFocus ->
                rootBg.setStroke(
                    (if (hasFocus) 3 * d else 1 * d).toInt(),
                    Color.parseColor(if (hasFocus) "#FFFFFF" else "#263142")
                )
                v.animate().scaleX(if (hasFocus) 1.015f else 1f).scaleY(if (hasFocus) 1.015f else 1f).setDuration(80).start()
            }
        }

        val number = TextView(ctx).apply {
            textSize = 11f; setTextColor(Color.parseColor("#8B98A9"))
            gravity = Gravity.CENTER; maxLines = 2
            layoutParams = LinearLayout.LayoutParams((38 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (8 * d).toInt()
            }
        }

        val logoBox = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt()).apply {
                rightMargin = (10 * d).toInt()
            }
            background = GradientDrawable().apply { setColor(Color.parseColor("#1B2430")); cornerRadius = 10f * d }
        }
        val logoImg = ImageView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        val logoText = TextView(ctx).apply {
            textSize = 12f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        logoBox.addView(logoImg); logoBox.addView(logoText)

        val right = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val topRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(ctx).apply {
            textSize = 15f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badge = TextView(ctx).apply {
            textSize = 9f; setTextColor(Color.parseColor("#CBD5E1"))
            setPadding((5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B")); setStroke((1 * d).toInt(), Color.parseColor("#475569")); cornerRadius = 4f * d
            }
        }
        topRow.addView(title); topRow.addView(badge)

        val now = TextView(ctx).apply {
            textSize = 12f; setTextColor(Color.parseColor("#9FB3C8"))
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, (2 * d).toInt(), 0, (3 * d).toInt())
        }
        val progress = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (3 * d).toInt())
        }
        right.addView(topRow); right.addView(now); right.addView(progress)
        root.addView(number); root.addView(logoBox); root.addView(right)
        return VH(root, number, logoImg, logoText, title, badge, now, progress)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = items[position]
        val m = row.model
        val ctx = holder.root.context
        val d = ctx.resources.displayMetrics.density

        holder.number.text = row.number
        holder.title.text = m.name
        holder.badge.text = row.badge
        holder.badge.visibility = if (row.badge.isBlank()) View.GONE else View.VISIBLE

        val sub = buildString {
            append(row.nowTitle.ifBlank { "No program info" })
            if (row.nextTitle.isNotBlank()) append("  •  ").append(row.nextTitle.removePrefix("Next:").trim())
        }
        holder.now.text = sub
        holder.progress.progress = row.progress.coerceIn(0, 100)

        val accent = Color.parseColor("#22D3EE")
        val isPlaying = m.streamUrl == playingUrl
        val isSelected = m.streamUrl == selectedUrl
        val bg = holder.root.background as GradientDrawable
        bg.setColor(Color.parseColor(if (isSelected) "#0E2A38" else "#111720"))
        bg.setStroke(
            (if (isSelected || isPlaying) 2 * d else 1 * d).toInt(),
            if (isSelected || isPlaying) accent else Color.parseColor("#263142")
        )

        val initials = m.name.substringAfter(":").trim().ifBlank { m.name }.take(3).uppercase()
        holder.logoText.text = initials
        holder.logoImg.setImageDrawable(null)
        if (m.logoUrl.isNotBlank()) {
            holder.logoImg.visibility = View.VISIBLE
            LogoLoader.load(m.logoUrl, holder.logoImg) { ok ->
                holder.logoText.visibility = if (ok) View.GONE else View.VISIBLE
            }
        } else {
            holder.logoImg.visibility = View.GONE
            holder.logoText.visibility = View.VISIBLE
        }

        holder.root.setOnClickListener { onClick(m) }
        holder.root.setOnLongClickListener { onLongClick(m); true }
    }
}
