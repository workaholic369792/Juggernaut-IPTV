private fun buildTabs() {
    llTabs.removeAllViews()
    val tabs = listOf(
        "🏈 NFL" to "NFL",
        "🥊 UFC" to "UFC",
        "🥊 PFL" to "PFL",
        "⚽ Soccer" to "SOCCER",
        "⛳ Golf" to "GOLF",
        "🎾 Tennis" to "TENNIS",
        "🎳 Bowling" to "BOWLING"
    )
    tabs.forEach { (label, key) ->
        val active = key == league
        val bg = GradientDrawable().apply {
            setColor(if (active) Color.parseColor("#6D28D9") else Color.parseColor("#111827"))
            setStroke(dp(if (active) 3 else 2), if (active) Color.parseColor("#A855F7") else Color.parseColor("#334155"))
            cornerRadius = dp(14).toFloat()
        }
        val tab = TextView(this).apply {
            text = label; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = bg; setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
            tvFocus(this, bg)
            setOnClickListener { league = key; buildTabs(); load() }
        }
        llTabs.addView(tab)
        if (active) llTabs.post { tab.requestFocus() }
    }
}
