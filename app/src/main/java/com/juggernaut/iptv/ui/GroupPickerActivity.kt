private fun renderList(query: String) {
    listContainer.removeAllViews()
    val q = query.trim().lowercase()
    val filtered = if (q.isEmpty()) allGroups else allGroups.filter { it.lowercase().contains(q) }

    tvSelectedCount.text = "${selectedGroups.size} selected of ${allGroups.size} total groups"

    var firstFocusable: TextView? = null

    filtered.forEach { group ->
        val checked = selectedGroups.contains(group)
        val row = TextView(this).apply {
            text = (if (checked) "✓  " else "     ") + group
            textSize = 17f
            gravity = Gravity.CENTER
            isFocusable = true
            isFocusableInTouchMode = false
            setTextColor(if (checked) Color.parseColor("#22D3EE") else Color.WHITE)
            background = GradientDrawable().apply {
                setColor(if (checked) Color.parseColor("#164E63") else Color.parseColor("#1E293B"))
                setStroke(2, if (checked) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                cornerRadius = 22f
            }
            setPadding(24, 26, 24, 26)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }

            setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#0E7490"))
                        setStroke(4, Color.WHITE)
                        cornerRadius = 22f
                    }
                } else {
                    background = GradientDrawable().apply {
                        setColor(if (checked) Color.parseColor("#164E63") else Color.parseColor("#1E293B"))
                        setStroke(2, if (checked) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                        cornerRadius = 22f
                    }
                }
            }
            setOnClickListener {
                if (selectedGroups.contains(group)) selectedGroups.remove(group)
                else selectedGroups.add(group)
                renderList(etFilter.text.toString())
            }
        }
        listContainer.addView(row)
        if (firstFocusable == null) firstFocusable = row
    }
    firstFocusable?.requestFocus()
}
