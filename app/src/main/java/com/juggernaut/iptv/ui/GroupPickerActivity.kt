package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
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
    private lateinit var tvSelectedCount: TextView

    private var allGroups: List<String> = emptyList()
    private val selectedGroups = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090B10"))
            setPadding(48, 36, 48, 36)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val title = TextView(this).apply {
            text = "Categories"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        root.addView(title)

        tvSelectedCount = TextView(this).apply {
            text = "Select the groups you want displayed"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 16)
        }
        root.addView(tvSelectedCount)

        etFilter = EditText(this).apply {
            hint = "Filter categories"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 15f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111827"))
                setStroke(2, Color.parseColor("#334155"))
                cornerRadius = 18f
            }
            setPadding(28, 20, 28, 20)
        }
        root.addView(etFilter)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { topMargin = 18 }
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 16, 0, 0)
        }

        val btnAll = Button(this).apply {
            text = "ALL"
            isFocusable = true
            isFocusableInTouchMode = false
            setOnClickListener {
                if (selectedGroups.size == allGroups.size) selectedGroups.clear()
                else selectedGroups.addAll(allGroups)
                renderList(etFilter.text.toString())
            }
        }
        val btnSave = Button(this).apply {
            text = "SAVE & CONTINUE"
            isFocusable = true
            isFocusableInTouchMode = false
            setOnClickListener {
                if (selectedGroups.isEmpty()) {
                    Toast.makeText(this@GroupPickerActivity, "Pick at least 1 group", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                prefs.setSelectedGroups(ContentType.LIVE.name, selectedGroups)
                IptvRepository.applyGroupFilter(selectedGroups)
                startActivity(Intent(this@GroupPickerActivity, HomeActivity::class.java))
                finish()
            }
        }

        btnRow.addView(btnAll)
        btnRow.addView(btnSave)
        root.addView(btnRow)

        setContentView(root)

        etFilter.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { renderList(s.toString()) }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        lifecycleScope.launch {
            allGroups = withContext(Dispatchers.Default) {
                IptvRepository.getAllLiveGroups()
            }
            if (allGroups.isEmpty()) {
                val portal = prefs.getPortal()
                if (portal != null) {
                    tvSelectedCount.text = "Reloading playlist..."
                    IptvRepository.loadAllContent(portal)
                    allGroups = withContext(Dispatchers.Default) {
                        IptvRepository.getAllLiveGroups()
                    }
                }
            }
            if (allGroups.isEmpty()) {
                tvSelectedCount.text = "No groups found. Check your playlist URL/credentials."
                return@launch
            }
            val saved = prefs.getSelectedGroups(ContentType.LIVE.name)
            if (saved.isNotEmpty()) {
                selectedGroups.addAll(saved.filter { allGroups.contains(it) })
            }
            renderList("")
        }
    }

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
}
