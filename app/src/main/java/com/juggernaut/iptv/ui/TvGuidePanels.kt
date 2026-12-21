package com.juggernaut.iptv.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.juggernaut.iptv.data.PrefsManager
import java.util.Locale

object TvGuidePanels {

    data class MenuItem(val icon: String, val label: String, val key: String)

    val menuItems = listOf(
        MenuItem("🔍", "Search", "SEARCH"),
        MenuItem("📺", "TV", "TV"),
        MenuItem("🎬", "Movies", "MOVIES"),
        MenuItem("📼", "Shows", "SHOWS"),
        MenuItem("⏺", "Recordings", "RECORDINGS"),
        MenuItem("⭐", "My list", "MYLIST"),
        MenuItem("⚙", "Settings", "SETTINGS")
    )

    private fun portalLabel(p: PrefsManager.SavedPortal): String {
        val cleaned = p.name.trim()
        if (cleaned.isNotEmpty() && !cleaned.endsWith("•")) return cleaned
        return when (p.mode.uppercase(Locale.US)) {
            "XTREAM" -> p.serverUrl.removePrefix("http://").removePrefix("https://").substringBefore("/").ifBlank { "Xtream" }
            else -> p.m3uUrl.removePrefix("http://").removePrefix("https://").substringBefore("/").ifBlank { "M3U Playlist" }
        }
    }

    fun buildMenuRail(
        act: AppCompatActivity,
        collapsed: Boolean,
        activeKey: String,
        onSelect: (String) -> Unit,
        onFocusIn: () -> Unit
    ): LinearLayout {
        val d = act.resources.displayMetrics.density
        val rail = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1118"))
            setPadding(
                if (collapsed) (6 * d).toInt() else (14 * d).toInt(),
                (14 * d).toInt(),
                if (collapsed) (6 * d).toInt() else (12 * d).toInt(),
                (10 * d).toInt()
            )
            layoutParams = LinearLayout.LayoutParams(
                if (collapsed) (54 * d).toInt() else (210 * d).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        rail.addView(TextView(act).apply {
            text = if (collapsed) "TV" else "Juggernaut"
            textSize = if (collapsed) 16f else 22f
            setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(null, Typeface.BOLD)
            gravity = if (collapsed) Gravity.CENTER else Gravity.START
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, 0, 0, (18 * d).toInt())
        })

        for (item in menuItems) {
            val active = item.key == activeKey
            val bg = GradientDrawable().apply {
                setColor(if (active) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
                cornerRadius = (8 * d).toFloat()
            }
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = bg
                setPadding(
                    if (collapsed) (6 * d).toInt() else (12 * d).toInt(),
                    (11 * d).toInt(),
                    if (collapsed) (6 * d).toInt() else (12 * d).toInt(),
                    (11 * d).toInt()
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (4 * d).toInt() }
                isFocusable = true
                isFocusableInTouchMode = false
            }
            row.addView(TextView(act).apply {
                text = item.icon
                textSize = 16f
                setTextColor(if (active) Color.BLACK else Color.WHITE)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    if (collapsed) ViewGroup.LayoutParams.MATCH_PARENT else (28 * d).toInt(),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })
            if (!collapsed) {
                row.addView(TextView(act).apply {
                    text = item.label
                    textSize = 15f
                    setTextColor(if (active) Color.BLACK else Color.parseColor("#E5E7EB"))
                    setPadding((8 * d).toInt(), 0, 0, 0)
                })
            }
            row.setOnFocusChangeListener { v, f ->
                onFocusIn()
                bg.setColor(Color.parseColor(when {
                    f -> "#D1D5DB"
                    active -> "#E5E7EB"
                    else -> "#00000000"
                }))
                v.animate().scaleX(if (f) 1.03f else 1f).scaleY(if (f) 1.03f else 1f).setDuration(70).start()
            }
            row.setOnClickListener { onSelect(item.key) }
            rail.addView(row)
        }
        return rail
    }

    fun buildGroupsPanel(
        act: AppCompatActivity,
        portals: List<PrefsManager.SavedPortal>,
        activePortalId: String?,
        groups: List<String>,
        selectedGroup: String,
        onPortalClick: (PrefsManager.SavedPortal) -> Unit,
        onGroupClick: (String) -> Unit,
        onFocusIn: () -> Unit,
        onEditGroups: () -> Unit
    ): ScrollView {
        val d = act.resources.displayMetrics.density
        val scroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#0D131A"))
            layoutParams = LinearLayout.LayoutParams((240 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * d).toInt(), (18 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        }
        scroll.addView(box)

        portals.forEach { p ->
            val isActive = p.id == activePortalId
            box.addView(TextView(act).apply {
                text = portalLabel(p) + if (isActive) "  ⌃" else "  ⌄"
                textSize = 16f
                setTextColor(if (isActive) Color.parseColor("#22D3EE") else Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                setPadding((8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt())
                isFocusable = true
                isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    onFocusIn()
                    v.animate().scaleX(if (f) 1.03f else 1f).scaleY(if (f) 1.03f else 1f).setDuration(70).start()
                }
                setOnClickListener { onPortalClick(p) }
            })
            if (isActive) {
                groups.forEach { g ->
                    val active = g == selectedGroup
                    val bg = GradientDrawable().apply {
                        setColor(if (active) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
                        cornerRadius = (8 * d).toFloat()
                    }
                    val row = TextView(act).apply {
                        text = g
                        textSize = 15f
                        setTextColor(if (active) Color.BLACK else Color.parseColor("#E2E8F0"))
                        setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                        background = bg
                        maxLines = 1
                        setPadding((22 * d).toInt(), (11 * d).toInt(), (10 * d).toInt(), (11 * d).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (2 * d).toInt() }
                        isFocusable = true
                        isFocusableInTouchMode = false
                    }
                    row.setOnFocusChangeListener { v, f ->
                        onFocusIn()
                        bg.setColor(Color.parseColor(when {
                            f -> "#D1D5DB"
                            active -> "#E5E7EB"
                            else -> "#00000000"
                        }))
                        (v as TextView).setTextColor(Color.parseColor(if (f || active) "#0B0F14" else "#E2E8F0"))
                        v.animate().scaleX(if (f) 1.02f else 1f).scaleY(if (f) 1.02f else 1f).setDuration(70).start()
                    }
                    row.setOnClickListener { onGroupClick(g) }
                    box.addView(row)
                }

                val editBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#13202B"))
                    setStroke((1 * d).toInt(), Color.parseColor("#22D3EE"))
                    cornerRadius = (8 * d).toFloat()
                }
                box.addView(TextView(act).apply {
                    text = "✎ Edit groups…"
                    textSize = 14f
                    setTextColor(Color.parseColor("#22D3EE"))
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER_VERTICAL
                    background = editBg
                    setPadding((16 * d).toInt(), (11 * d).toInt(), (10 * d).toInt(), (11 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (8 * d).toInt() }
                    isFocusable = true
                    isFocusableInTouchMode = false
                    setOnFocusChangeListener { v, f ->
                        onFocusIn()
                        editBg.setStroke(((if (f) 2 else 1) * d).toInt(), if (f) Color.WHITE else Color.parseColor("#22D3EE"))
                        v.animate().scaleX(if (f) 1.03f else 1f).scaleY(if (f) 1.03f else 1f).setDuration(70).start()
                    }
                    setOnClickListener { onEditGroups() }
                })
            }
        }
        return scroll
    }
}
