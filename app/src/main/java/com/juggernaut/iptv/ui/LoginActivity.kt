package com.juggernaut.iptv.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.lifecycle.lifecycleScope
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.databinding.ActivityLoginBinding
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.PortalConfig
import com.juggernaut.iptv.network.LocalCompanionServer
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var prefs: PrefsManager
    private var companionServer: LocalCompanionServer? = null
    private var lastXtreamMode: Boolean? = null
    private var editPortalId: String? = null
    private var isEditMode = false
    private var isNewMode = false
    private val isTvDevice: Boolean get() = !window.decorView.isInTouchMode

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        editPortalId = intent.getStringExtra("PORTAL_ID")
        isEditMode = intent.getBooleanExtra("EDIT_PORTAL", false) || !editPortalId.isNullOrBlank()
        isNewMode = intent.getBooleanExtra("NEW_PORTAL", false)

        setupTvFocus()
        setupModeToggle()
        setupQrCompanion()
        addDeleteLoginButton()

        if (isEditMode) {
            val existing = prefs.getSavedPortals().firstOrNull { it.id == editPortalId }
                ?: prefs.getSavedPortals().firstOrNull()
            if (existing != null) {
                editPortalId = existing.id
                prefill(existing.toConfig())
                binding.tvStatus.text = "Editing: ${existing.name}"
            }
        } else if (isNewMode) {
            binding.tvStatus.text = "Enter new playlist details"
        } else {
            prefs.getPortal()?.let { saved ->
                val alreadyLoaded = IptvRepository.rawLive.isNotEmpty()
                if (alreadyLoaded) {
                    val savedGroups = prefs.getSelectedGroups(ContentType.LIVE.name)
                    if (savedGroups.isNotEmpty()) {
                        IptvRepository.applyGroupFilter(savedGroups)
                        startActivity(Intent(this@LoginActivity, HomeActivity::class.java))
                    } else {
                        startActivity(Intent(this@LoginActivity, GroupPickerActivity::class.java))
                    }
                    finish()
                    return
                } else {
                    connectWithConfig(saved)
                    return
                }
            }
        }

        binding.btnConnect.setOnClickListener {
            hideKeyboard()
            val isXtream = binding.rbXtream.isChecked
            val config = PortalConfig(
                mode = if (isXtream) "XTREAM" else "M3U",
                serverUrl = binding.etServer.text.toString().trim(),
                username = binding.etUsername.text.toString().trim(),
                password = binding.etPassword.text.toString().trim(),
                m3uUrl = binding.etM3uUrl.text.toString().trim(),
                epgUrl = binding.etEpgUrl.text.toString().trim()
            )
            connectWithConfig(config)
        }
    }

    private fun prefill(config: PortalConfig) {
        val isXtream = config.mode == "XTREAM"
        binding.rbXtream.isChecked = isXtream
        binding.rbM3u.isChecked = !isXtream
        binding.etServer.setText(config.serverUrl)
        binding.etUsername.setText(config.username)
        binding.etPassword.setText(config.password)
        binding.etM3uUrl.setText(config.m3uUrl)
        binding.etEpgUrl.setText(config.epgUrl)
        lastXtreamMode = null
        applyMode(isXtream, fromUserToggle = false)
    }

    private fun applyMode(isXtream: Boolean, fromUserToggle: Boolean = false) {
        if (lastXtreamMode == isXtream) return
        lastXtreamMode = isXtream

        binding.etServer.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etUsername.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etPassword.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etM3uUrl.visibility = if (isXtream) View.GONE else View.VISIBLE

        updateImeOptions()

        if (isTvDevice) {
            val target = if (isXtream) binding.etServer else binding.etM3uUrl
            target.requestFocus()
            if (fromUserToggle) showKeyboard(target)
        }
    }

    private fun updateImeOptions() {
        val fields = listOf(
            binding.etServer, binding.etUsername, binding.etPassword,
            binding.etM3uUrl, binding.etEpgUrl
        )
        fields.forEach { et ->
            et.imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            et.setOnEditorActionListener { v, actionId, event ->
                val isEnter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_NEXT ||
                    actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_GO ||
                    isEnter
                ) {
                    val next = nextVisibleView(v as EditText)
                    if (next is EditText) {
                        next.requestFocus()
                        if (isTvDevice) showKeyboard(next)
                    } else if (next != null) {
                        hideKeyboard()
                        next.requestFocus()
                        if (actionId == EditorInfo.IME_ACTION_DONE) binding.btnConnect.performClick()
                    }
                    true
                } else false
            }
        }
    }

    private fun nextVisibleView(current: EditText): View? {
        val fields = listOf(
            binding.etServer, binding.etUsername, binding.etPassword,
            binding.etM3uUrl, binding.etEpgUrl
        )
        val idx = fields.indexOf(current)
        if (idx >= 0) {
            for (i in idx + 1 until fields.size) {
                if (fields[i].visibility == View.VISIBLE) return fields[i]
            }
        }
        return binding.btnConnect
    }

    private fun setupModeToggle() {
        applyMode(binding.rbXtream.isChecked, fromUserToggle = false)
        binding.rgMode.setOnCheckedChangeListener { _, checkedId ->
            applyMode(checkedId == binding.rbXtream.id, fromUserToggle = true)
        }
    }

    private fun setupTvFocus() {
        val fields = listOf(
            binding.etServer, binding.etUsername, binding.etPassword,
            binding.etM3uUrl, binding.etEpgUrl
        )
        fields.forEach { et ->
            et.isFocusable = true
            et.isFocusableInTouchMode = true
            et.isCursorVisible = true
            et.setOnClickListener {
                et.requestFocus()
                showKeyboard(et)
            }
            et.setOnFocusChangeListener { v, hasFocus ->
                (v.background as? GradientDrawable)?.setStroke(
                    dp(if (hasFocus) 4 else 2),
                    if (hasFocus) Color.WHITE else Color.parseColor("#334155")
                )
            }
        }

        val connectBg = GradientDrawable().apply {
            setColor(Color.parseColor("#22D3EE")); cornerRadius = dp(18).toFloat(); setStroke(dp(2), Color.parseColor("#0891B2"))
        }
        binding.btnConnect.background = connectBg
        binding.btnConnect.isFocusable = true
        binding.btnConnect.isFocusableInTouchMode = false
        binding.btnConnect.setOnFocusChangeListener { v, hasFocus ->
            connectBg.setStroke(dp(if (hasFocus) 6 else 2), if (hasFocus) Color.WHITE else Color.parseColor("#0891B2"))
            v.animate().scaleX(if (hasFocus) 1.06f else 1f).scaleY(if (hasFocus) 1.06f else 1f).setDuration(100).start()
        }
    }

    private fun showKeyboard(et: EditText) {
        et.requestFocus()
        et.postDelayed({
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.root.windowToken, 0)
    }

    private fun addDeleteLoginButton() {
        val root = binding.root
        if (root !is ViewGroup) return
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#7F1D1D")); setStroke(dp(2), Color.parseColor("#EF4444")); cornerRadius = dp(16).toFloat()
        }
        val delBtn = TextView(this).apply {
            text = if (isEditMode) "🗑 DELETE THIS PLAYLIST" else "🗑 CLEAR PORTAL"
            textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = bg; setPadding(dp(18), dp(12), dp(18), dp(12))
            isFocusable = true; isFocusableInTouchMode = false
            setOnFocusChangeListener { v, hasFocus ->
                bg.setStroke(dp(if (hasFocus) 6 else 2), if (hasFocus) Color.WHITE else Color.parseColor("#EF4444"))
                v.animate().scaleX(if (hasFocus) 1.06f else 1f).scaleY(if (hasFocus) 1.06f else 1f).setDuration(100).start()
            }
            setOnClickListener {
                if (isEditMode && !editPortalId.isNullOrBlank()) {
                    prefs.deleteSavedPortal(editPortalId!!)
                } else {
                    prefs.clearPortal()
                }
                IptvRepository.clearAll()
                startActivity(Intent(this@LoginActivity, PortalManagerActivity::class.java))
                finish()
            }
        }
        val lp: ViewGroup.LayoutParams = when (root) {
            is ConstraintLayout -> ConstraintLayout.LayoutParams(-2, -2).apply {
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
                bottomMargin = dp(16); marginEnd = dp(16)
            }
            is FrameLayout -> FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM or Gravity.END; setMargins(dp(16), dp(16), dp(16), dp(16))
            }
            else -> LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.END; topMargin = dp(12); bottomMargin = dp(12)
            }
        }
        root.addView(delBtn, lp)
    }

    private fun setupQrCompanion() {
        runCatching {
            val url = LocalCompanionServer.getLocalIpUrl(this)
            binding.tvCompanionUrl.text = url
            binding.ivQrCode.setImageBitmap(LocalCompanionServer.generateQrBitmap(url))
            companionServer = LocalCompanionServer { receivedConfig ->
                runOnUiThread {
                    binding.tvStatus.text = "Received from phone! Connecting..."
                    connectWithConfig(receivedConfig)
                }
            }.also { it.start() }
        }
    }

    private fun connectWithConfig(config: PortalConfig) {
        binding.btnConnect.isEnabled = false
        binding.tvStatus.text = "Loading playlist..."
        lifecycleScope.launch {
            val result = IptvRepository.loadAllContent(config)
            if (result.isSuccess) {
                val saved = prefs.saveOrUpdateSavedPortal(config, if (isEditMode) editPortalId else null)
                binding.tvStatus.text = "Saved: ${saved.name}"
                startActivity(Intent(this@LoginActivity, GroupPickerActivity::class.java))
                finish()
            } else {
                binding.btnConnect.isEnabled = true
                val err = result.exceptionOrNull()?.message ?: "Connection failed"
                binding.tvStatus.text = "Error: $err"
            }
        }
    }

    override fun onDestroy() {
        runCatching { companionServer?.stop() }
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
