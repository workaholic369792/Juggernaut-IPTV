package com.juggernaut.iptv.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.juggernaut.iptv.R
import com.juggernaut.iptv.data.PrefsManager

object TvGuidePanels {

    fun buildMenuRail(
        act: Context,
        collapsed: Boolean,
        selectedMenu: String,
        onSelect: (String) -> Unit,
        onFocusIn: () -> Unit
    ): View {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111418"))
            setPadding(if (collapsed) 6 else 16, 16, if (collapsed) 6 else 16, 16)
            layoutParams = ViewGroup.LayoutParams(
                if (collapsed) dp(act, 64) else dp(act, 220),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // --- Brand: projector / Smart TV image instead of "J" / "JMC" ---
        val brandRow = LinearLayout(act).apply {
            orientation = if (collapsed) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 8, 4, if (collapsed) 20 else 28)
        }

        val logoSize = if (collapsed) 48 else 52
        val logo = ImageView(act).apply {
            setImageResource(R.drawable.app_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(act, 10).toFloat()
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(act, logoSize), dp(act, logoSize)).apply {
                if (!collapsed) rightMargin = dp(act, 10)
            }
        }
        brandRow.addView(logo)

        if (!collapsed) {
            brandRow.addView(TextView(act).apply {
                text = "Juggernaut\nMedia Center"
                textSize = 16f
                setTextColor(Color.parseColor("#22D3EE"))
                setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD))
                letterSpacing = 0.04f
                maxLines = 2
            })
        }
        col.addView(brandRow)

        val items = listOf(
            "SEARCH" to "🔍|Search",
            "TV" to "📺|TV",
            "SPORTS" to "🏆|Sports",
            "MOVIES" to "🎬|Movies",
            "SHOWS" to "📼|Shows",
            "RECORDINGS" to "⏺|Recordings",
            "MY_LIST" to "🔖|My list"
        )

        items.forEach { (key, raw) ->
            val icon = raw.substringBefore("|")
            val label = raw.substringAfter("|")
            val isSelected = key == selectedMenu

            val tv = TextView(act).apply {
                text = if (collapsed) icon else "$icon  $label"
                textSize = if (collapsed) 18f else 16f
                gravity = if (collapsed) Gravity.CENTER else Gravity.CENTER_VERTICAL
                setTextColor(if (isSelected && !collapsed) Color.BLACK else Color.WHITE)
                setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(if (collapsed) 4 else 16, 18, if (collapsed) 4 else 16, 18)
                isFocusable = true
                isFocusableInTouchMode = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(act, 10).toFloat()
                    setColor(if (isSelected && !collapsed) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(act, 4) }
            }

            tv.setOnClickListener { onSelect(key) }
            tv.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    onFocusIn()
                    tv.setBackgroundColor(
                        if (isSelected && !collapsed) Color.parseColor("#E5E7EB")
                        else Color.parseColor("#2A313A")
                    )
                } else {
                    tv.setBackgroundColor(
                        if (isSelected && !collapsed) Color.parseColor("#E5E7EB")
                        else Color.TRANSPARENT
                    )
                }
            }
            col.addView(tv)
        }

        col.addView(View(act).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        val isSettings = selectedMenu == "SETTINGS"
        val settings = TextView(act).apply {
            text = if (collapsed) "⚙" else "⚙  Settings"
            textSize = if (collapsed) 18f else 16f
            gravity = if (collapsed) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setTextColor(if (isSettings && !collapsed) Color.BLACK else Color.parseColor("#CBD5E1"))
            setPadding(if (collapsed) 4 else 16, 18, if (collapsed) 4 else 16, 18)
            isFocusable = true
            isFocusableInTouchMode = true
            background = GradientDrawable().apply {
                cornerRadius = dp(act, 10).toFloat()
                setColor(if (isSettings && !collapsed) Color.parseColor("#E5E7EB") else Color.TRANSPARENT)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        settings.setOnClickListener { onSelect("SETTINGS") }
        settings.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                onFocusIn()
                settings.setBackgroundColor(Color.parseColor("#2A313A"))
            } else {
                settings.setBackgroundColor(
                    if (isSettings && !collapsed) Color.parseColor("#E5E7EB") else Color.TRANSPARENT
                )
            }
        }
        col.addView(settings)

        return col
    }

    fun buildGroupsPanel(
        act: Context,
        portals: List<PrefsManager.SavedPortal>,
        expandedPortalIds: Set<String>,
        activePortalId: String?,
        groupsByPortalId: Map<String, List<String>>,
        selectedGroup: String,
        onPortalClick: (PrefsManager.SavedPortal) -> Unit,
        onGroupClick: (PrefsManager.SavedPortal, String) -> Unit,
        onFocusIn: () -> Unit,
        onEditGroups: (PrefsManager.SavedPortal) -> Unit
    ): View {
        val scroll = ScrollView(act).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#161B22"))
        }

        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            layoutParams = ViewGroup.LayoutParams(dp(act, 240), ViewGroup.LayoutParams.MATCH_PARENT)
        }

        portals.forEach { portal ->
            val isExpanded = expandedPortalIds.contains(portal.id)
            val isActive = portal.id == activePortalId

            if (portals.size > 1) {
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(8, 12, 8, 12)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    background = GradientDrawable().apply {
                        cornerRadius = dp(act, 10).toFloat()
                        setColor(if (isActive) Color.parseColor("#1E293B") else Color.TRANSPARENT)
                    }
                }
                val nameTv = TextView(act).apply {
                    text = portal.name
                    textSize = 15f
                    setTextColor(if (isActive) Color.parseColor("#60A5FA") else Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val arrowTv = TextView(act).apply {
                    text = if (isExpanded) "⌃" else "⌄"
                    textSize = 18f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(16, 0, 8, 0)
                }
                row.addView(nameTv)
                row.addView(arrowTv)
                row.setOnClickListener { onPortalClick(portal) }
                row.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) {
                        onFocusIn()
                        row.setBackgroundColor(Color.parseColor("#2A313A"))
                    } else {
                        row.setBackgroundColor(if (isActive) Color.parseColor("#1E293B") else Color.TRANSPARENT)
                    }
                }
                col.addView(row)
            }

            if (portals.size == 1 || isExpanded) {
                val groups = groupsByPortalId[portal.id].orEmpty()
                groups.forEach { group ->
                    val isSelectedGroup = group == selectedGroup && isActive
                    val gRow = TextView(act).apply {
                        text = group
                        textSize = 15f
                        gravity = Gravity.CENTER_VERTICAL
                        setTextColor(if (isSelectedGroup) Color.WHITE else Color.parseColor("#D1D5DB"))
                        setTypeface(null, if (isSelectedGroup) Typeface.BOLD else Typeface.NORMAL)
                        setPadding(16, 14, 16, 14)
                        isFocusable = true
                        isFocusableInTouchMode = true
                        background = GradientDrawable().apply {
                            cornerRadius = dp(act, 10).toFloat()
                            setColor(if (isSelectedGroup) Color.parseColor("#2B323B") else Color.TRANSPARENT)
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(act, 2) }
                    }
                    gRow.setOnClickListener { onGroupClick(portal, group) }
                    gRow.setOnFocusChangeListener { _, hasFocus ->
                        if (hasFocus) {
                            onFocusIn()
                            gRow.setBackgroundColor(Color.parseColor("#3A414B"))
                            gRow.setTextColor(Color.WHITE)
                        } else {
                            gRow.setBackgroundColor(
                                if (isSelectedGroup) Color.parseColor("#2B323B") else Color.TRANSPARENT
                            )
                            gRow.setTextColor(
                                if (isSelectedGroup) Color.WHITE else Color.parseColor("#D1D5DB")
                            )
                        }
                    }
                    col.addView(gRow)
                }
            }
        }

        scroll.addView(col)
        return scroll
    }

    private fun dp(act: Context, v: Int): Int = (v * act.resources.displayMetrics.density).toInt()
}
