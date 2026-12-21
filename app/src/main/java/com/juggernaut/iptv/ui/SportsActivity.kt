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
import com.juggernaut.iptv.model.MediaItemModel
import kotlinx.coroutines.launch

class SportsActivity : AppCompatActivity() {
    private var league = "NFL"; private var weekOffset = 0; private var query = ""
    private var events: List<SportsEvent> = emptyList()
    private lateinit var llTabs: LinearLayout
    private lateinit var tvRange: TextView
    private lateinit var llList: LinearLayout
    private lateinit var tvStatus: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#070B12"))
            setPadding(dp(14), dp(10), dp(14), dp(8))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "SPORTS CENTRE"; textSize = 18f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        top.addView(btn("← Back") { finish() })
        root.addView(top)

        llTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(hWrap(llTabs))

        tvRange = TextView(this).apply {
            textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD); setPadding(0, dp(6), 0, dp(4))
        }
        root.addView(tvRange)

        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(weekBtn("‹ Previous") {
            if (weekOffset > 0) { weekOffset--; load() }
            else Toast.makeText(this, "Past dates hidden — only current & upcoming", Toast.LENGTH_SHORT).show()
        })
        r1.addView(weekBtn("This week") { weekOffset = 0; load() })
        r1.addView(weekBtn("Next ›") { weekOffset++; load() })
        root.addView(r1)

        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r2.addView(weekBtn("🔄 Refresh") { load() })
        r2.addView(weekBtn("🔍 Search") { search() })
        root.addView(r2)

        tvStatus = TextView(this).apply {
            textSize = 11f; setTextColor(Color.parseColor("#22D3EE")); setPadding(0, dp(4), 0, dp(2))
        }
        root.addView(tvStatus)

        val sv = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isFocusable = false; isFocusableInTouchMode = false
        }
        llList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(llList); root.addView(sv)
        setContentView(root)
        buildTabs(); load()
    }

    private fun tvFocus(v: View, bg: GradientDrawable, base: Int = Color.parseColor("#334155")) {
        v.isFocusable = true; v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, f ->
            bg.setStroke(dp(if (f) 5 else 2), if (f) Color.WHITE else base)
            view.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(90).start()
        }
    }

    private fun buildTabs() {
        llTabs.removeAllViews()
        listOf(
            "🏈 NFL" to "NFL", "🏀 NBA" to "NBA", "🏀 WNBA" to "WNBA", "🏎️ NASCAR" to "NASCAR",
            "🥊 UFC" to "UFC", "🥊 PFL" to "PFL", "⚽ Soccer" to "SOCCER",
            "⛳ Golf" to "GOLF", "🎾 Tennis" to "TENNIS", "🎳 Bowling" to "BOWLING"
        ).forEach { (label, key) ->
            val active = key == league
            val bg = GradientDrawable().apply {
                setColor(if (active) Color.parseColor("#6D28D9") else Color.parseColor("#111827"))
                setStroke(dp(if (active) 2 else 1), if (active) Color.parseColor("#A855F7") else Color.parseColor("#334155"))
                cornerRadius = dp(12).toFloat()
            }
            llTabs.addView(TextView(this).apply {
                text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = bg; setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) }
                tvFocus(this, bg)
                setOnClickListener { league = key; weekOffset = 0; buildTabs(); load() }
            })
        }
    }

    private fun load() {
        tvRange.text = SportsFetcher.getWeekRange(weekOffset).header
        tvStatus.text = "Loading $league..."
        llList.removeAllViews()
        lifecycleScope.launch {
            events = SportsFetcher.fetch(league, weekOffset)
            tvStatus.text = if (events.isEmpty()) "No upcoming $league events" else "${events.size} $league events • Tap card to watch, hold to pick channel"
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
                    text = ev.dateHeader; textSize = 14f; setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD); setPadding(0, dp(8), 0, dp(2))
                })
                llList.addView(TextView(this).apply {
                    text = league; textSize = 11f; setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 0, 0, dp(4))
                })
            }
            val cardBg = GradientDrawable().apply {
                setColor(Color.parseColor("#111827")); setStroke(dp(2), Color.parseColor("#334155")); cornerRadius = dp(12).toFloat()
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = cardBg; setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
                tvFocus(this, cardBg)
                setOnClickListener { playBestMatch(ev) }
                setOnLongClickListener { showChannelPicker(ev); true }
            }
            card.addView(badge(ev.leftCode))
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            mid.addView(TextView(this).apply {
                text = ev.title; textSize = 14f; setTextColor(Color.WHITE)
                gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD)
            })
            mid.addView(TextView(this).apply {
                text = listOf(ev.scoreOrVs, ev.timeText).filter { it.isNotBlank() }.joinToString("  •  ")
                textSize = 12f; setTextColor(Color.parseColor("#CBD5E1")); gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
            card.addView(mid)
            card.addView(badge(ev.rightCode))
            llList.addView(card)
        }
    }

    // Auto-pick best matching channel and launch PlayerActivity directly
    private fun playBestMatch(ev: SportsEvent) {
        val candidates = scoreChannels(ev)
        if (candidates.isEmpty()) {
            Toast.makeText(this, "No matching sports channel in selected groups. Try selecting Sports/NFL/PPV groups.", Toast.LENGTH_LONG).show()
            return
        }
        val ch = candidates.first()
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("STREAM_URL", ch.streamUrl)
            putExtra("TITLE", "${ev.title} — ${ch.name}")
        })
    }

    private fun showChannelPicker(ev: SportsEvent) {
        val matches = scoreChannels(ev)
        if (matches.isEmpty()) {
            Toast.makeText(this, "No matching sports channel in selected groups", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Choose Channel for ${ev.title}")
            .setItems(matches.map { "${it.name} [${it.category}]" }.toTypedArray()) { _, which ->
                val ch = matches[which]
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("STREAM_URL", ch.streamUrl)
                    putExtra("TITLE", "${ev.title} — ${ch.name}")
                })
            }.setNegativeButton("Cancel", null).show()
    }

    private fun scoreChannels(ev: SportsEvent): List<MediaItemModel> {
        val pool = IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive }
        val stop = setOf("at", "vs", "vs.", "-", "final", "live", "race", "series", "cup", "championship", "main", "card", "night", "fight", "tour", "world", "2026", "2027")
        val titleWords = ev.title.lowercase().split(" ", "-", "vs", "at").map { it.trim() }.filter { it.length >= 2 && !stop.contains(it) }
        val codes = listOf(ev.leftCode.lowercase(), ev.rightCode.lowercase()).filter { it.length == 3 && it != "nsc" && it != "car" && it != "bowl" && it != "pba" }
        val leagueKeys = when (ev.league) {
            "NFL" -> listOf("nfl", "redzone", "sunday ticket", "espn", "fox sports", "cbs sports", "nbc")
            "NBA" -> listOf("nba", "tnt", "espn", "abc", "nba tv")
            "WNBA" -> listOf("wnba", "nba tv", "espn", "prime")
            "NASCAR" -> listOf("nascar", "fs1", "fox sports", "usa", "motor", "racing")
            "UFC" -> listOf("ufc", "espn", "ppv", "fight", "combat")
            "PFL" -> listOf("pfl", "mma", "fight", "espn", "ppv")
            "SOCCER" -> listOf("soccer", "football", "espn", "bein", "sky", "premier", "champions")
            "GOLF" -> listOf("golf", "pga", "espn", "golf channel")
            "TENNIS" -> listOf("tennis", "atp", "wta", "espn")
            "BOWLING" -> listOf("bowl", "pba", "espn")
            else -> listOf("sport", "espn")
        }
        val generic = listOf("sport", "espn", "ppv", "event", "24/7", "fox", "cbs", "nbc", "tnt", "usa", "abc")

        return pool.map { ch ->
            val n = ch.name.lowercase()
            val cat = ch.category.lowercase()
            var score = 0
            for (w in titleWords) if (n.contains(w)) score += 100
            for (c in codes) if (n.contains(c)) score += 80
            for (k in leagueKeys) if (n.contains(k) || cat.contains(k)) score += 40
            for (g in generic) if (n.contains(g)) score += 15
            ch to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.streamUrl }.take(25)
    }

    private fun search() {
        val ed = EditText(this).apply {
            hint = "Search team or driver"; setText(query); setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B")); inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this).setTitle("Search $league").setView(ed)
            .setPositiveButton("Apply") { _, _ -> query = ed.text.toString().trim(); render() }
            .setNeutralButton("Clear") { _, _ -> query = ""; render() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun badge(code: String) = TextView(this).apply {
        text = code.take(3).uppercase(); textSize = 11f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setTypeface(null, Typeface.BOLD)
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#334155")); setStroke(dp(1), Color.parseColor("#64748B")); cornerRadius = dp(16).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
    }

    private fun weekBtn(label: String, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#111827")); setStroke(dp(2), Color.parseColor("#334155")); cornerRadius = dp(10).toFloat()
        }
        background = bg; setPadding(dp(8), dp(8), dp(8), dp(8))
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        tvFocus(this, bg)
        setOnClickListener { click() }
    }

    private fun btn(label: String, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        val bg = GradientDrawable().apply { setColor(Color.parseColor("#1E293B")); setStroke(dp(2), Color.parseColor("#475569")); cornerRadius = dp(10).toFloat() }
        background = bg; setPadding(dp(10), dp(6), dp(10), dp(6))
        tvFocus(this, bg)
        setOnClickListener { click() }
    }

    private fun hWrap(v: View) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false; isFocusable = false; addView(v)
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
