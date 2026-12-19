package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.juggernaut.iptv.recording.RecordingManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingsActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private var firstFocus: View? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(28), dp(24), dp(28), dp(16))
        }
        val sv = ScrollView(this).apply { isFocusable = false; isFocusableInTouchMode = false; addView(root) }
        setContentView(sv)
        refresh()
    }

    override fun onResume() { super.onResume(); if (::root.isInitialized) refresh() }

    private fun tvFocus(v: View, bg: GradientDrawable) {
        v.isFocusable = true; v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, f ->
            bg.setStroke(dp(if (f) 5 else 2), if (f) Color.WHITE else Color.parseColor("#22D3EE"))
            view.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(90).start()
        }
    }

    private fun refresh() {
        root.removeAllViews()
        firstFocus = null
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "⏺ Recordings"; textSize = 24f; setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(null, Typeface.BOLD); layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        head.addView(makeBtn("← Back") { finish() })
        root.addView(head)

        val scheduled = RecordingManager.loadAll(this)
        root.addView(TextView(this).apply { text = "SCHEDULED / ACTIVE"; textSize = 16f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); setPadding(0, dp(20), 0, dp(8)) })
        if (scheduled.isEmpty()) {
            root.addView(TextView(this).apply { text = "No scheduled recordings."; textSize = 13f; setTextColor(Color.parseColor("#64748B")) })
        } else {
            val fmt = SimpleDateFormat("MM/dd/yyyy h:mm a", Locale.US)
            scheduled.forEach { rec ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke(dp(1), Color.parseColor("#334155")); cornerRadius = dp(16).toFloat() }
                    setPadding(dp(18), dp(14), dp(18), dp(14))
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                }
                card.addView(TextView(this).apply { text = rec.title; textSize = 15f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD) })
                card.addView(TextView(this).apply {
                    text = "${rec.status} • ${fmt.format(Date(rec.startTimeMs))}"
                    textSize = 12f; setTextColor(Color.parseColor("#22D3EE")); setPadding(0, dp(4), 0, dp(8))
                })
                if (rec.status == "COMPLETED" && rec.filePath.isNotBlank()) {
                    card.addView(makeBtn("▶ Play Saved") { playFile(File(rec.filePath), rec.title) })
                } else {
                    card.addView(makeBtn("⏹ Cancel / Remove") {
                        RecordingManager.cancelAlarm(this, rec.id); RecordingManager.remove(this, rec.id); refresh()
                    })
                }
                root.addView(card)
            }
        }

        val files = RecordingManager.listSavedFiles(this)
        root.addView(TextView(this).apply { text = "SAVED (${files.size})"; textSize = 16f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); setPadding(0, dp(20), 0, dp(8)) })
        if (files.isEmpty()) {
            root.addView(TextView(this).apply { text = "No saved recordings yet."; textSize = 13f; setTextColor(Color.parseColor("#64748B")) })
        } else files.forEach { file ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply { setColor(Color.parseColor("#111827")); setStroke(dp(1), Color.parseColor("#334155")); cornerRadius = dp(16).toFloat() }
                setPadding(dp(18), dp(14), dp(18), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            }
            card.addView(TextView(this).apply { text = file.name; textSize = 14f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD) })
            val mb = file.length() / (1024.0 * 1024.0)
            card.addView(TextView(this).apply { text = String.format(Locale.US, "%.2f MB", mb); textSize = 12f; setTextColor(Color.parseColor("#94A3B8")); setPadding(0, dp(4), 0, dp(8)) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeBtn("▶ Play") { playFile(file, file.nameWithoutExtension) })
            row.addView(makeBtn("🗑 Delete") { runCatching { file.delete() }; refresh() })
            card.addView(row)
            root.addView(card)
        }
        root.post { firstFocus?.requestFocus() }
    }

    private fun playFile(file: File, title: String) {
        if (!file.exists()) return
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", Uri.fromFile(file).toString()); putExtra("TITLE", title)
        })
    }

    private fun makeBtn(label: String, click: () -> Unit): TextView {
        val bg = GradientDrawable().apply { setColor(Color.parseColor("#1E293B")); setStroke(dp(2), Color.parseColor("#22D3EE")); cornerRadius = dp(14).toFloat() }
        val tv = TextView(this).apply {
            text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = bg; setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) }
            tvFocus(this, bg)
            setOnClickListener { click() }
        }
        if (firstFocus == null) firstFocus = tv
        return tv
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
