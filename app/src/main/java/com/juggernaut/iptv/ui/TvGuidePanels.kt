package com.juggernaut.iptv.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
            setBackgroundColor(Color.parseColor("#0B0F14"))
            setPadding(12, 16, 12, 16)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val items = listOf(
            "TV" to "TV",
            "MOVIES" to "🎬",
            "SHOWS" to "📺",
            "SEARCH" to "🔍",
            "RECORDINGS" to "⏺",
            "SETTINGS" to "⚙"
        )

        items.forEach { (key, label) ->
            val isSelected = key == selectedMenu
            val tv = TextView(act).apply {
                text = label
                textSize = if (collapsed) 18f else 16f
                gravity = Gravity.CENTER
                setTextColor(if (isSelected) Color.parseColor("#60A5FA") else Color.parseColor("#94A3B8"))
                setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(16, 20, 16, 20)
                isFocusable = true
                isFocusableInTouchMode = true
                background = GradientDrawable().apply {
                    cornerRadius = 12f
                    setColor(if (isSelected) Color.parseColor("#1E293B") else Color.TRANSPARENT)
                }
            }
            tv.setOnClickListener { onSelect(key) }
            tv.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    onFocusIn()
                    tv.setBackgroundColor(Color.parseColor("#334155"))
                } else {
                    tv.setBackgroundColor(if (isSelected) Color.parseColor("#1E293B") else Color.TRANSPARENT)
                }
            }
            col.addView(tv)
        }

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
        }

        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(Color.parseColor("#0B0F14"))
        }

        val allHeader = TextView(act).apply {
            text = "All playlists"
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(8, 12, 8, 12)
        }
        col.addView(allHeader)

        portals.forEach { portal ->
            val isExpanded = expandedPortalIds.contains(portal.id)
            val isActive = portal.id == activePortalId

            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 12, 8, 12)
                isFocusable = true
                isFocusableInTouchMode = true
                background = GradientDrawable().apply {
                    cornerRadius = 12f
                    setColor(if (isActive) Color.parseColor("#1E293B") else Color.parseColor("#11161D"))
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

            row.setOnClickListener {
                onPortalClick(portal)
            }

            row.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    onFocusIn()
                    row.setBackgroundColor(Color.parseColor("#334155"))
                } else {
                    row.setBackgroundColor(if (isActive) Color.parseColor("#1E293B") else Color.parseColor("#11161D"))
                }
            }

            col.addView(row)

            if (isExpanded) {
                val groups = groupsByPortalId[portal.id].orEmpty()
                groups.forEach { group ->
                    val isSelectedGroup = group == selectedGroup && isActive
                    val gRow = TextView(act).apply {
                        text = group
                        textSize = 14f
                        setTextColor(if (isSelectedGroup) Color.parseColor("#60A5FA") else Color.parseColor("#CBD5E1"))
                        setPadding(32, 10, 16, 10)
                        isFocusable = true
                        isFocusableInTouchMode = true
                        background = GradientDrawable().apply {
                            cornerRadius = 8f
                            setColor(Color.parseColor("#0F172A"))
                        }
                    }

                    gRow.setOnClickListener {
                        onGroupClick(portal, group)
                    }

                    gRow.setOnFocusChangeListener { _, hasFocus ->
                        if (hasFocus) {
                            onFocusIn()
                            gRow.setBackgroundColor(Color.parseColor("#334155"))
                            gRow.setTextColor(Color.WHITE)
                        } else {
                            gRow.setBackgroundColor(Color.parseColor("#0F172A"))
                            gRow.setTextColor(if (isSelectedGroup) Color.parseColor("#60A5FA") else Color.parseColor("#CBD5E1"))
                        }
                    }

                    col.addView(gRow)
                }
            }
        }

        scroll.addView(col)
        return scroll
    }
}
