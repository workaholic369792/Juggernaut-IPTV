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
import com.juggernaut.iptv.data.SportsEvent
import com.juggernaut.iptv.data.SportsFetcher
import kotlinx.coroutines.launch

class SportsActivity : AppCompatActivity() {
    private var league = "NFL"
    private var weekOffset = 0
    private var query = ""
    private var events: List<SportsEvent> = emptyList()
    private lateinit var llTabs: LinearLayout
    private lateinit var tvRange: TextView
    private lateinit var llList: LinearLayout
    private lateinit var tvStatus: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070B12"))
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "SPORTS CENTRE"; textSize = 20f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        top.addView(actionBtn("← Back") { finish() })
        root.addView(top)

        llTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(hWrap(llTabs))

        tvRange = TextView(this).apply {
            textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD); setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(tvRange)

        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(weekBtn("‹ Previous") { weekOffset--; load() })
        r1.addView(weekBtn("This week") { weekOffset = 0; load() })
        r1.addView(weekBtn("Next ›") { weekOffset++; load() })
        root.addView(r1)

        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r2.addView(weekBtn("🔄 Refresh") { load() })
        r2.addView(weekBtn("🔍 Search") { search() })
        root.addView(r2)

        tvStatus = TextView(this).apply {
            textSize = 12f; setTextColor(Color.parseColor("#22D3EE")); setPadding(0, dp(6), 0, dp(4))
        }
        root.addView(tvStatus)

        val sv = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        llList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(llList)
        root.addView(sv)
        setContentView(root)
        buildTabs()
        load()
    }

    private fun buildTabs() {
        llTabs.removeAllViews()
        listOf("🏈 NFL" to "NFL", "🥊 UFC" to "UFC", "🥊 PFL" to "PFL").forEach { (label, key) ->
            llTabs.addView(TextView(this).apply {
                text = label; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(if (key == league) Color.parseColor("#6D28D9") else Color.parseColor("#111827"))
                    setStroke(dp(1), Color.parseColor("#334155")); cornerRadius = dp(14).toFloat()
                }
                setPadding(dp(16), dp(10), dp(16), dp(10))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
                setOnClickListener { league = key; buildTabs(); load() }
            })
        }
    }

    private fun load() {
        tvRange.text = SportsFetcher.getWeekRange(weekOffset).header
        tvStatus.text = "Loading $league..."
        llList.removeAllViews()
        lifecycleScope.launch {
            events = SportsFetcher.fetch(league, weekOffset)
            tvStatus.text = if (events.isEmpty()) "No $league events found" else "${events.size} $league events"
            render()
        }
    }

    private fun render() {
        llList.removeAllViews()
        val q = query.trim().lowercase()
        val list = if (q.isEmpty()) events else events.filter { it.title.lowercase().contains(q) }
        var lastDate = ""
        for (ev in list) {
            if (ev.dateHeader != lastDate) {
                lastDate = ev.dateHeader
                llList.addView(TextView(this).apply {
                    text = ev.dateHeader; textSize = 16f; setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD); setPadding(0, dp(12), 0, dp(4))
                })
                llList.addView(TextView(this).apply {
                    text = league; textSize = 12f; setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 0, 0, dp(6))
                })
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#111827")); setStroke(dp(1), Color.parseColor("#334155"))
                    cornerRadius = dp(14).toFloat()
                }
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                setOnClickListener { pickChannel(ev) }
            }
            card.addView(badge(ev.leftCode))
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            mid.addView(TextView(this).apply {
                text = ev.title; textSize = 15f; setTextColor(Color.WHITE)
                gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD)
            })
            mid.addView(TextView(this).apply {
                text = listOf(ev.scoreOrVs, ev.timeText).filter { it.isNotBlank() }.joinToString("  •  ")
                textSize = 13f; setTextColor(Color.parseColor("#CBD5E1")); gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            })
            card.addView(mid)
            card.addView(badge(ev.rightCode))
            llList.addView(card)
        }
    }

    private fun pickChannel(ev: SportsEvent) {
        val pool = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        val keys = when (ev.league) {
            "NFL" -> listOf("nfl", "espn", "fox sports", "cbs sports", "sports")
            "UFC" -> listOf("ufc", "fight", "espn", "ppv", "sports")
            "PFL" -> listOf("pfl", "fight", "mma", "espn", "sports")
            else -> listOf("sport", "espn")
        }
        val matches = pool.filter { ch -> keys.any { ch.name.lowercase().contains(it) } }.take(20)
        if (matches.isEmpty()) {
            Toast.makeText(this, "No matching sports channel in selected groups", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Watch ${ev.title}")
            .setItems(matches.map { "${it.name} [${it.category}]" }.toTypedArray()) { _, which ->
                val ch = matches[which]
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("STREAM_URL", ch.streamUrl)
                    putExtra("TITLE", "${ev.title} — ${ch.name}")
                })
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun search() {
        val ed = EditText(this).apply {
            hint = "Search team or fighter"; setText(query); setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B")); inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this).setTitle("Search $league").setView(ed)
            .setPositiveButton("Apply") { _, _ -> query = ed.text.toString().trim(); render() }
            .setNeutralButton("Clear") { _, _ -> query = ""; render() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun badge(code: String) = TextView(this).apply {
        text = code.take(3).uppercase(); textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#334155")); setStroke(dp(1), Color.parseColor("#64748B")); cornerRadius = dp(20).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
    }

    private fun weekBtn(label: String, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#111827")); setStroke(dp(1), Color.parseColor("#334155")); cornerRadius = dp(12).toFloat()
        }
        setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        setOnClickListener { click() }
    }

    private fun actionBtn(label: String, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(Color.parseColor("#1E293B")); cornerRadius = dp(10).toFloat() }
        setPadding(dp(12), dp(8), dp(12), dp(8)); setOnClickListener { click() }
    }

    private fun hWrap(v: View) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false; addView(v)
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
