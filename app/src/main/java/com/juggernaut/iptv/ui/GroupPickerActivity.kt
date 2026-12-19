package com.juggernaut.iptv.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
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
    private val isTvDevice: Boolean get() = !window.decorView.isInTouchMode

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = PrefsManager(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(dp(40), dp(24), dp(40), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "Categories / Groups"; textSize = 26f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD)
        })
        tvCount = TextView(this).apply {
            text = "Select groups to show"; textSize = 14f; setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(12))
        }
        root.addView(tvCount)

        etFilter = EditText(this).apply {
            hint = "Filter groups"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 15f
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#111827")); setStroke(dp(2), Color.parseColor("#334155")); cornerRadius = dp(18).toFloat()
            }
            background = bg
            setPadding(dp(24), dp(16), dp(24), dp(16))
            isFocusable = true; isFocusableInTouchMode = true
            setOnClickListener { showKeyboard(this) }
            setOnFocusChangeListener { v, f ->
                bg.setStroke(dp(if (f) 4 else 2), if (f) Color.WHITE else Color.parseColor("#334155"))
            }
        }
        root.addView(etFilter)

        val sv = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) }
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(listContainer)
        root.addView(sv)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }
        val btnAllBg = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B")); setStroke(dp(2), Color.parseColor("#475569")); cornerRadius = dp(16).toFloat()
        }
        val btnAll = TextView(this).apply {
            text = "ALL"; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = btnAllBg; setPadding(dp(24), dp(12), dp(24), dp(12))
            tvFocus(this, btnAllBg)
            setOnClickListener {
                if (selected.size == allGroups.size) selected.clear() else selected.addAll(allGroups)
                render(etFilter.text.toString(), focusFirst = false)
            }
        }
        val btnSaveBg = GradientDrawable().apply {
            setColor(Color.parseColor("#22D3EE")); cornerRadius = dp(16).toFloat(); setStroke(dp(2), Color.parseColor("#0891B2"))
        }
        val btnSave = TextView(this).apply {
            text = "SAVE & CONTINUE"; textSize = 15f; setTextColor(Color.BLACK); gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            background = btnSaveBg; setPadding(dp(24), dp(12), dp(24), dp(12))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(14) }
            tvFocus(this, btnSaveBg)
            setOnClickListener {
                if (selected.isEmpty()) {
                    Toast.makeText(this@GroupPickerActivity, "Pick at least 1 group", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                prefs.setSelectedGroups(ContentType.LIVE.name, selected)
                IptvRepository.applyGroupFilter(selected)
                startActivity(Intent(this@GroupPickerActivity, HomeActivity::class.java))
                finish()
            }
        }
        btnRow.addView(btnAll); btnRow.addView(btnSave)
        root.addView(btnRow)
        setContentView(root)

        etFilter.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { render(s.toString(), focusFirst = false) }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        lifecycleScope.launch {
            allGroups = withContext(Dispatchers.Default) { IptvRepository.getAllLiveGroups() }
            val saved = prefs.getSelectedGroups(ContentType.LIVE.name)
            if (saved.isNotEmpty()) selected.addAll(saved.filter { allGroups.contains(it) })
            render("", focusFirst = isTvDevice)
        }
    }

    private fun tvFocus(v: View, bg: GradientDrawable) {
        v.isFocusable = true
        v.isFocusableInTouchMode = false
        v.setOnFocusChangeListener { view, hasFocus ->
            bg.setStroke(dp(if (hasFocus) 6 else 2), if (hasFocus) Color.WHITE else Color.parseColor("#334155"))
            view.animate().scaleX(if (hasFocus) 1.06f else 1f).scaleY(if (hasFocus) 1.06f else 1f).setDuration(100).start()
        }
    }

    private fun showKeyboard(et: EditText) {
        et.requestFocus()
        et.postDelayed({
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    private fun render(query: String, focusFirst: Boolean) {
        listContainer.removeAllViews()
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) allGroups else allGroups.filter { it.lowercase().contains(q) }
        tvCount.text = "${selected.size} selected of ${allGroups.size} groups"
        var first: View? = null

        filtered.forEach { group ->
            val checked = selected.contains(group)
            val bg = GradientDrawable().apply {
                setColor(if (checked) Color.parseColor("#164E63") else Color.parseColor("#1E293B"))
                setStroke(dp(if (checked) 3 else 2), if (checked) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                cornerRadius = dp(20).toFloat()
            }
            val row = TextView(this).apply {
                text = (if (checked) "✓  " else "     ") + group
                textSize = 17f; gravity = Gravity.CENTER
                setTextColor(if (checked) Color.parseColor("#22D3EE") else Color.WHITE)
                background = bg
                setPadding(dp(20), dp(20), dp(20), dp(20))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                isFocusable = true; isFocusableInTouchMode = false
                setOnFocusChangeListener { v, f ->
                    bg.setStroke(dp(if (f) 5 else if (checked) 3 else 2), if (f) Color.WHITE else if (checked) Color.parseColor("#22D3EE") else Color.parseColor("#334155"))
                    v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(80).start()
                }
                setOnClickListener { v ->
                    if (selected.contains(group)) selected.remove(group) else selected.add(group)
                    val nowChecked = selected.contains(group)
                    (v as TextView).text = (if (nowChecked) "✓  " else "     ") + group
                    v.setTextColor(if (nowChecked) Color.parseColor("#22D3EE") else Color.WHITE)
                    bg.setColor(if (nowChecked) Color.parseColor("#164E63") else Color.parseColor("#1E293B"))
                    bg.setStroke(
                        dp(if (v.hasFocus()) 5 else if (nowChecked) 3 else 2),
                        if (v.hasFocus()) Color.WHITE else if (nowChecked) Color.parseColor("#22D3EE") else Color.parseColor("#334155")
                    )
                    tvCount.text = "${selected.size} selected of ${allGroups.size} groups"
                }
            }
            listContainer.addView(row)
            if (first == null) first = row
        }

        if (focusFirst && first != null && !etFilter.hasFocus()) {
            listContainer.post { first?.requestFocus() }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
