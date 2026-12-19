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
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "SPORTS CENTRE"
            textSize = 20f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        top.addView(btn("← Back") { finish() })
        root.addView(top)

        llTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(hWrap(llTabs))

        tvRange = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(tvRange)

        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r1.addView(weekBtn("‹ Previous") {
            if (weekOffset > 0) {
                weekOffset--
                load()
            } else {
                Toast.makeText(this, "Past dates hidden — only current & upcoming", Toast.LENGTH_SHORT).show()
            }
        })
        r1.addView(weekBtn("This week") { weekOffset = 0; load() })
        r1.addView(weekBtn("Next ›") { weekOffset++; load() })
        root.addView(r1)

        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r2.addView(weekBtn("🔄 Refresh") { load() })
        r2.addView(weekBtn("🔍 Search") { search() })
        root.addView(r2)

        tvStatus = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#22D3EE"))
            setPadding(0, dp(6), 0, dp(4))
        }
        root.addView(tvStatus)

        val sv = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            isFocusable = false
            isFocusableInTouchMode = false
        }
        llList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(llList)
        root.addView(sv)
        setContentView(root)
        buildTabs()
        load()
    }

    private fun tvFocus(v: View, bg: GradientDrawable, base: Int = Color.parseColor("#334155")) {
        v.isFocusable = true
        v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, f ->
            bg.setStroke(dp(if (f) 6 else 2), if (f) Color.WHITE else base)
            view.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(100).start()
        }
    }

    private fun buildTabs() {
        llTabs.removeAllViews()
        listOf(
            "🏈 NFL" to "NFL",
            "🏀 NBA" to "NBA",
            "🏀 WNBA" to "WNBA",
            "🏎️ NASCAR" to "NASCAR",
            "🥊 UFC" to "UFC",
            "🥊 PFL" to "PFL",
            "⚽ Soccer" to "SOCCER",
            "⛳ Golf" to "GOLF",
            "🎾 Tennis" to "TENNIS",
            "🎳 Bowling" to "BOWLING"
        ).forEach { (label, key) ->
            val active = key == league
            val bg = GradientDrawable().apply {
                setColor(if (active) Color.parseColor("#6D28D9") else Color.parseColor("#111827"))
                setStroke(dp(if (active) 3 else 2), if (active) Color.parseColor("#A855F7") else Color.parseColor("#334155"))
                cornerRadius = dp(14).toFloat()
            }
            val tab = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = bg
                setPadding(dp(16), dp(10), dp(16), dp(10))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
                tvFocus(this, bg)
                setOnClickListener { league = key; weekOffset = 0; buildTabs(); load() }
            }
            llTabs.addView(tab)
        }
    }

    private fun load() {
        tvRange.text = SportsFetcher.getWeekRange(weekOffset).header
        tvStatus.text = "Loading $league..."
        llList.removeAllViews()
        lifecycleScope.launch {
            events = SportsFetcher.fetch(league, weekOffset)
            tvStatus.text = if (events.isEmpty()) "No upcoming $league events" else "${events.size} $league events"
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
                    text = ev.dateHeader
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, dp(12), 0, dp(4))
                })
                llList.addView(TextView(this).apply {
                    text = league
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, 0, 0, dp(6))
                })
            }
            val cardBg = GradientDrawable().apply {
                setColor(Color.parseColor("#111827"))
                setStroke(dp(2), Color.parseColor("#334155"))
                cornerRadius = dp(14).toFloat()
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                tvFocus(this, cardBg)
                setOnClickListener { pickChannel(ev) }
            }
            card.addView(badge(ev.leftCode))
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            mid.addView(TextView(this).apply {
                text = ev.title
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
            })
            mid.addView(TextView(this).apply {
                text = listOf(ev.scoreOrVs, ev.timeText).filter { it.isNotBlank() }.joinToString("  •  ")
                textSize = 13f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            })
            card.addView(mid)
            card.addView(badge(ev.rightCode))
            llList.addView(card)
        }
    }

    private fun pickChannel(ev: SportsEvent) {
        val matches = IptvRepository.findSportsMatches(
            league = ev.league,
            title = ev.title,
            broadcasts = ev.broadcasts,
            limit = 80
        )

        val groups = matches
            .map { it.item.category.ifBlank { "General" } }
            .distinct()

        val broadcastLine = if (ev.broadcasts.isNotEmpty()) {
            "Airs on: ${ev.broadcasts.joinToString(", ")}"
        } else {
            "Look for: ${ev.league} / ESPN / CBS / PPV / Events"
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(ev.title)

        if (groups.isNotEmpty()) {
            val groupLabels: Array<String> = groups.map { grp ->
                val count = matches.count { (it.item.category.ifBlank { "General" }) == grp }
                "▶ $grp  ($count channels)"
            }.toTypedArray()

            builder.setMessage("$broadcastLine\nSelect a playlist group to open channels:")
                .setItems(groupLabels) { _, which ->
                    val chosenGroup = groups[which]
                    val groupChannels = matches
                        .filter { (it.item.category.ifBlank { "General" }) == chosenGroup }
                        .distinctBy { "${it.item.name.lowercase()}|${it.item.streamUrl}" }

                    val chLabels: Array<String> = groupChannels.map { m ->
                        val reason = m.reason.ifBlank { chosenGroup }
                        "▶ ${m.item.name}  [$reason]"
                    }.toTypedArray()

                    AlertDialog.Builder(this)
                        .setTitle("${ev.title} — $chosenGroup")
                        .setItems(chLabels) { _, chIdx ->
                            val ch = groupChannels[chIdx].item
                            startActivity(Intent(this, PlayerActivity::class.java).apply {
                                putExtra("STREAM_URL", ch.streamUrl)
                                putExtra("TITLE", "${ev.title} — ${ch.name}")
                            })
                        }
                        .setNegativeButton("Back", null)
                        .show()
                }
        } else {
            builder.setMessage("$broadcastLine\nPlaylist groups: none matched in loaded live list")
                .setPositiveButton("Browse Live TV") { _, _ ->
                    startActivity(Intent(this, BrowserActivity::class.java))
                }
        }

        builder.setNegativeButton("Close", null).show()
    }

    private fun search() {
        val ed = EditText(this).apply {
            hint = "Search team or driver"
            setText(query)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this).setTitle("Search $league").setView(ed)
            .setPositiveButton("Apply") { _, _ -> query = ed.text.toString().trim(); render() }
            .setNeutralButton("Clear") { _, _ -> query = ""; render() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun badge(code: String) = TextView(this).apply {
        text = code.take(3).uppercase()
        textSize = 12f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setTypeface(null, Typeface.BOLD)
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#334155"))
            setStroke(dp(1), Color.parseColor("#64748B"))
            cornerRadius = dp(20).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
    }

    private fun weekBtn(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#111827"))
            setStroke(dp(2), Color.parseColor("#334155"))
            cornerRadius = dp(12).toFloat()
        }
        background = bg
        setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        tvFocus(this, bg)
        setOnClickListener { click() }
    }

    private fun btn(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B"))
            setStroke(dp(2), Color.parseColor("#475569"))
            cornerRadius = dp(10).toFloat()
        }
        background = bg
        setPadding(dp(12), dp(8), dp(12), dp(8))
        tvFocus(this, bg)
        setOnClickListener { click() }
    }

    private fun hWrap(v: View) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        addView(v)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
