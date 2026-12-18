 package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.juggernaut.iptv.recording.RecordingManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingsActivity : AppCompatActivity() {

    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(32, 28, 32, 20)
        }
        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)

        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) refresh()
    }

    private fun refresh() {
        root.removeAllViews()

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = "⏺ Recordings & Scheduled"
            textSize = 26f
            setTextColor(Color.parseColor("#22D3EE"))
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(makeButton("← Back") { finish() })
        root.addView(headerRow)

        val scheduled = RecordingManager.loadAll(this)
        root.addView(sectionTitle("SCHEDULED / ACTIVE"))
        if (scheduled.isEmpty()) {
            root.addView(emptyText("No scheduled recordings. Open TV Guide or Live TV and tap ⏺ on a channel."))
        } else {
            val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.US)
            scheduled.sortedBy { it.startTimeMs }.forEach { rec ->
                val row = cardBox()
                row.addView(TextView(this).apply {
                    text = rec.title
                    textSize = 17f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                })
                row.addView(TextView(this).apply {
                    text = "${rec.status} • ${fmt.format(Date(rec.startTimeMs))} – ${fmt.format(Date(rec.endTimeMs))}"
                    textSize = 13f
                    setTextColor(Color.parseColor("#22D3EE"))
                    setPadding(0, 6, 0, 10)
                })
                val actionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                if (rec.status == "COMPLETED" && rec.filePath.isNotBlank()) {
                    actionRow.addView(makeButton("▶ Play Saved") {
                        playLocalFile(File(rec.filePath), rec.title)
                    })
                } else {
                    actionRow.addView(makeButton("⏹ Cancel / Remove") {
                        RecordingManager.cancelAlarm(this, rec.id)
                        RecordingManager.remove(this, rec.id)
                        refresh()
                    })
                }
                row.addView(actionRow)
                root.addView(row)
            }
        }

        val files = RecordingManager.listSavedFiles(this)
        root.addView(sectionTitle("SAVED TO MEMORY (${files.size})"))
        if (files.isEmpty()) {
            root.addView(emptyText("No saved recordings yet."))
        } else {
            files.forEach { file ->
                val row = cardBox()
                row.addView(TextView(this).apply {
                    text = file.name
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                })
                val mb = file.length() / (1024.0 * 1024.0)
                row.addView(TextView(this).apply {
                    text = String.format(Locale.US, "%.2f MB • Saved in app memory", mb)
                    textSize = 13f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 4, 0, 10)
                })
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(makeButton("▶ Play") {
                    playLocalFile(file, file.nameWithoutExtension)
                })
                actions.addView(makeButton("🗑 Delete") {
                    runCatching { file.delete() }
                    refresh()
                })
                row.addView(actions)
                root.addView(row)
            }
        }
    }

    private fun playLocalFile(file: File, title: String) {
        if (!file.exists()) return
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", Uri.fromFile(file).toString())
            putExtra("TITLE", title)
        })
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, 24, 0, 10)
    }

    private fun emptyText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.parseColor("#64748B"))
        setPadding(0, 6, 0, 12)
    }

    private fun cardBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#111827"))
            setStroke(1, Color.parseColor("#334155"))
            cornerRadius = 20f
        }
        setPadding(22, 18, 22, 18)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 12 }
    }

    private fun makeButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B"))
            setStroke(2, Color.parseColor("#22D3EE"))
            cornerRadius = 16f
        }
        setPadding(22, 12, 22, 12)
        isFocusable = true
        isFocusableInTouchMode = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = 12 }
        setOnClickListener { onClick() }
    }
}
