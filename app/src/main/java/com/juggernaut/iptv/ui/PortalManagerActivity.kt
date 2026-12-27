package com.juggernaut.iptv.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.ContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PortalManagerActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var llList: LinearLayout
    private lateinit var tvStatus: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)
        IptvRepository.init(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(28), dp(24), dp(28), dp(16))
        }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "PORTALS / PLAYLISTS"; textSize = 24f; setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        top.addView(makeBtn("← Back") { finish() })
        root.addView(top)

        val addBg = GradientDrawable().apply {
            setColor(Color.parseColor("#22D3EE")); cornerRadius = dp(16).toFloat(); setStroke(dp(2), Color.parseColor("#0891B2"))
        }
        val btnAdd = TextView(this).apply {
            text = "+  ADD NEW PLAYLIST"
            textSize = 15f; setTextColor(Color.BLACK); gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            background = addBg; setPadding(dp(18), dp(14), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
            tvFocus(this, addBg)
            setOnClickListener {
                startActivity(Intent(this@PortalManagerActivity, LoginActivity::class.java).apply {
                    putExtra("NEW_PORTAL", true)
                })
            }
        }
        root.addView(btnAdd)

        tvStatus = TextView(this).apply {
            text = ""; textSize = 13f; setTextColor(Color.parseColor("#22D3EE"))
            setPadding(0, dp(10), 0, dp(6))
        }
        root.addView(tvStatus)

        val sv = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isFocusable = false; isFocusableInTouchMode = false
        }
        llList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(llList)
        root.addView(sv)

        setContentView(root)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::llList.isInitialized) refresh()
    }

    private fun tvFocus(v: View, bg: GradientDrawable, base: Int = Color.parseColor("#334155")) {
        v.isFocusable = true; v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, f ->
            bg.setStroke(dp(if (f) 5 else 2), if (f) Color.WHITE else base)
            view.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(90).start()
        }
    }

    private fun refresh() {
        llList.removeAllViews()
        val portals = prefs.getSavedPortals()
        val activeId = prefs.getActivePortalId()

        if (portals.isEmpty()) {
            llList.addView(TextView(this).apply {
                text = "No playlists saved yet. Tap '+ ADD NEW PLAYLIST' above."
                textSize = 14f; setTextColor(Color.parseColor("#64748B")); setPadding(0, dp(20), 0, 0)
            })
            return
        }

        portals.forEach { p ->
            val isActive = p.id == activeId
            val cardBg = GradientDrawable().apply {
                setColor(if (isActive) Color.parseColor("#0B2636") else Color.parseColor("#111827"))
                setStroke(dp(if (isActive) 3 else 1), if (isActive) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                cornerRadius = dp(18).toFloat()
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg
                setPadding(dp(18), dp(16), dp(18), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            }

            val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            titleRow.addView(TextView(this).apply {
                text = p.name; textSize = 17f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            if (isActive) {
                titleRow.addView(TextView(this).apply {
                    text = "● ACTIVE"; textSize = 11f; setTextColor(Color.parseColor("#22D3EE"))
                    setTypeface(null, Typeface.BOLD); setPadding(dp(8), dp(2), dp(8), dp(2))
                })
            }
            card.addView(titleRow)

            val summary = when (p.mode) {
                "XTREAM" -> "XTREAM • ${p.serverUrl} • user: ${p.username}"
                else -> "M3U • ${p.m3uUrl.take(70)}${if (p.m3uUrl.length > 70) "…" else ""}"
            }
            card.addView(TextView(this).apply {
                text = summary; textSize = 12f; setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, dp(4), 0, dp(12))
            })

            val btnScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
            }
            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(makeBtn(if (isActive) "▶ RELOAD" else "▶ PLAY") { loadPortal(p) })
            btnRow.addView(makeBtn("📡 EPG") { showEpgSourcesDialog(p) })
            btnRow.addView(makeBtn("✎ EDIT") {
                startActivity(Intent(this@PortalManagerActivity, LoginActivity::class.java).apply {
                    putExtra("EDIT_PORTAL", true)
                    putExtra("PORTAL_ID", p.id)
                })
            })
            btnRow.addView(makeBtn("🏷 GROUPS") {
                prefs.setActivePortalId(p.id)
                prefs.savePortal(p.toConfig())
                startActivity(Intent(this@PortalManagerActivity, GroupPickerActivity::class.java).apply {
                    putExtra("RETURN_TO_CALLER", true)
                    putExtra("PORTAL_ID", p.id)
                })
            })
            btnRow.addView(makeBtn("✎ RENAME") { renameDialog(p) })
            btnRow.addView(makeBtn("🗑 DELETE", Color.parseColor("#EF4444")) { confirmDelete(p) })
            btnScroll.addView(btnRow)
            card.addView(btnScroll)

            llList.addView(card)
        }
    }

    private fun showEpgSourcesDialog(portal: PrefsManager.SavedPortal) {
        prefs.setActivePortalId(portal.id)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
            setBackgroundColor(Color.parseColor("#111418"))
        }

        val title = TextView(this).apply {
            text = "EPG sources"
            textSize = 20f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(title)

        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(360))
            addView(listCol)
        }
        root.addView(scroll)

        fun rebuildList() {
            listCol.removeAllViews()
            val sources = IptvRepository.listEpgSources()
            sources.forEach { src ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(Color.parseColor("#1A2029"))
                    }
                }

                val cb = CheckBox(this).apply {
                    isChecked = src.enabled
                    buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#22D3EE"))
                    setOnCheckedChangeListener { _, checked ->
                        IptvRepository.setSourceEnabled(src.id, checked)
                    }
                }
                row.addView(cb)

                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                }
                col.addView(TextView(this).apply {
                    text = src.name
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                })
                col.addView(TextView(this).apply {
                    text = src.url
                    textSize = 11f
                    setTextColor(Color.parseColor("#94A3B8"))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                row.addView(col)

                if (!src.isPlaylist && src.id.startsWith("custom:")) {
                    val del = TextView(this).apply {
                        text = "🗑"
                        textSize = 16f
                        setTextColor(Color.parseColor("#EF4444"))
                        setPadding(dp(10), dp(4), dp(4), dp(4))
                        setOnClickListener {
                            IptvRepository.removeCustomSource(src.id)
                            rebuildList()
                        }
                    }
                    row.addView(del)
                }

                listCol.addView(row)
            }
        }
        rebuildList()

        val addBtn = TextView(this).apply {
            text = "+  Add source"
            textSize = 15f
            setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(14), dp(8), dp(10))
            setOnClickListener {
                showAddCustomEpgDialog { rebuildList() }
            }
        }
        root.addView(addBtn)

        root.addView(TextView(this).apply {
            text = "EPG sources should be assigned in the playlist settings"
            textSize = 12f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(dp(8), dp(4), dp(8), dp(8))
        })

        val dlg = AlertDialog.Builder(this)
            .setView(root)
            .setPositiveButton("Refresh EPG", null)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            IptvRepository.forceRefreshEpg()
            Toast.makeText(this, "Refreshing EPG in background...", Toast.LENGTH_SHORT).show()
            rebuildList()
        }
    }

    private fun showAddCustomEpgDialog(onDone: () -> Unit) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val nameEd = EditText(this).apply {
            hint = "Source name (e.g. My EPG)"
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        val urlEd = EditText(this).apply {
            hint = "http://.../xmltv.php?username=...&password=..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
        }
        col.addView(nameEd)
        col.addView(urlEd)

        AlertDialog.Builder(this)
            .setTitle("Add EPG source")
            .setView(col)
            .setPositiveButton("Add") { _, _ ->
                val name = nameEd.text.toString().trim()
                val url = urlEd.text.toString().trim()
                if (url.isNotBlank()) {
                    val ok = IptvRepository.addCustomSource(name, url)
                    if (ok) {
                        Toast.makeText(this, "EPG source added", Toast.LENGTH_SHORT).show()
                        onDone()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadPortal(p: PrefsManager.SavedPortal) {
        prefs.setActivePortalId(p.id)
        prefs.savePortal(p.toConfig())
        tvStatus.text = "Loading ${p.name}..."
        lifecycleScope.launch {
            IptvRepository.clearAll()
            val res = IptvRepository.loadAllContent(p.toConfig())
            if (res.isSuccess) {
                getSharedPreferences("juggernaut_prefs", MODE_PRIVATE)
                    .edit().putLong("LAST_EPG_REFRESH_MS", System.currentTimeMillis()).apply()

                val savedGroups = prefs.getSelectedGroups(ContentType.LIVE.name)
                val hasMatching = savedGroups.isNotEmpty() &&
                        IptvRepository.rawLive.any { savedGroups.contains(it.category.ifBlank { "General" }) }
                if (hasMatching) {
                    IptvRepository.applyGroupFilter(savedGroups)
                    startActivity(Intent(this@PortalManagerActivity, HomeActivity::class.java))
                } else {
                    startActivity(Intent(this@PortalManagerActivity, GroupPickerActivity::class.java))
                }
                finish()
            } else {
                tvStatus.text = "Error: ${res.exceptionOrNull()?.message ?: "Failed to load"}"
            }
        }
    }

    private fun renameDialog(p: PrefsManager.SavedPortal) {
        val ed = EditText(this).apply {
            setText(p.name); setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
            hint = "Playlist name"; inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Playlist")
            .setView(ed)
            .setPositiveButton("Save") { _, _ ->
                prefs.renameSavedPortal(p.id, ed.text.toString())
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete(p: PrefsManager.SavedPortal) {
        AlertDialog.Builder(this)
            .setTitle("Delete Playlist?")
            .setMessage("Remove \"${p.name}\" from saved portals?")
            .setPositiveButton("Delete") { _, _ ->
                prefs.deleteSavedPortal(p.id)
                val activeId = prefs.getActivePortalId()
                val portals = prefs.getSavedPortals()
                if (activeId == null && portals.isNotEmpty()) {
                    prefs.setActivePortalId(portals.first().id)
                    prefs.savePortal(portals.first().toConfig())
                }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun makeBtn(label: String, accent: Int = Color.parseColor("#22D3EE"), click: () -> Unit): TextView {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B")); setStroke(dp(2), accent); cornerRadius = dp(12).toFloat()
        }
        val tv = TextView(this).apply {
            text = label; textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = bg; setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
            tvFocus(this, bg, accent)
            setOnClickListener { click() }
        }
        return tv
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
