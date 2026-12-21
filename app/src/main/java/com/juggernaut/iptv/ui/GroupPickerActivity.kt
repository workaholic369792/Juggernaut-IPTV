package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.model.ContentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GroupPickerActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var listContainer: LinearLayout
    private lateinit var etFilter: EditText
    private lateinit var tvCount: TextView
    private var allGroups: List<String> = emptyList()
    private val selected = mutableSetOf<String>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(28), dp(20), dp(28), dp(16))
        }
        root.addView(TextView(this).apply {
            text = "Edit Groups"; textSize = 22f; setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
        })
        tvCount = TextView(this).apply {
            textSize = 13f; setTextColor(Color.parseColor("#94A3B8")); gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(10))
        }
        root.addView(tvCount)

        etFilter = EditText(this).apply {
            hint = "Filter groups"
            setHintTextColor(Color.parseColor("#64748B")); setTextColor(Color.WHITE); textSize = 14f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111827")); setStroke(dp(2), Color.parseColor("#334155")); cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isFocusable = true; isFocusableInTouchMode = true
        }
        root.addView(etFilter)

        val sv = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) }
        }
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(listContainer)
        root.addView(sv)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, dp(10), 0, 0)
        }
        btnRow.addView(btn("SHOW ALL") {
            selected.addAll(allGroups); render(etFilter.text.toString())
        })
        btnRow.addView(btn("CLEAR") {
            selected.clear(); render(etFilter.text.toString())
        })
        btnRow.addView(btn("SAVE & RETURN") {
            if (selected.isEmpty()) {
                Toast.makeText(this, "Pick at least 1 group", Toast.LENGTH_SHORT).show()
                return@btn
            }
            prefs.setSelectedGroups(ContentType.LIVE.name, selected)
            IptvRepository.applyGroupFilter(selected)
            if (intent.getBooleanExtra("RETURN_TO_CALLER", false)) {
                finish()
            } else {
                startActivity(Intent(this, HomeActivity::class.java))
                finish()
            }
        })
        root.addView(btnRow)
        setContentView(root)

        etFilter.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { render(s.toString()) }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        lifecycleScope.launch {
            allGroups = withContext(Dispatchers.Default) { IptvRepository.getAllLiveGroups() }
            val saved = prefs.getSelectedGroups(ContentType.LIVE.name)
            if (saved.isNotEmpty()) selected.addAll(saved.filter { allGroups.contains(it) })
            else selected.addAll(allGroups)
            render("")
        }
    }

    private fun render(query: String) {
        listContainer.removeAllViews()
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) allGroups else allGroups.filter { it.lowercase().contains(q) }
        tvCount.text = "${selected.size} selected of ${allGroups.size}"
        filtered.forEach { group ->
            val checked = selected.contains(group)
            val bg = GradientDrawable().apply {
                setColor(if (checked) Color.parseColor("#164E63") else Color.parseColor("#1E293B"))
                setStroke(dp(2), if (checked) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                cornerRadius = dp(14).toFloat()
            }
            val row = TextView(this).apply {
                text = (if (checked) "✓  " else "     ") + group
                textSize = 15f; gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (checked) Color.parseColor("#22D3EE") else Color.WHITE)
                background = bg; setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    bg.setStroke(dp(if (f) 3 else 2), if (f) Color.WHITE else if (checked) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                }
                setOnClickListener {
                    if (selected.contains(group)) selected.remove(group) else selected.add(group)
                    render(etFilter.text.toString())
                }
            }
            listContainer.addView(row)
        }
    }

    private fun btn(label: String, click: () -> Unit): TextView {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B")); setStroke(dp(2), Color.parseColor("#22D3EE")); cornerRadius = dp(12).toFloat()
        }
        return TextView(this).apply {
            text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = bg; setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) }
            isFocusable = true; isFocusableInTouchMode = false
            setOnFocusChangeListener { v, f ->
                bg.setStroke(dp(if (f) 3 else 2), if (f) Color.WHITE else Color.parseColor("#22D3EE"))
            }
            setOnClickListener { click() }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
