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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        setupFields()
        setupModeToggle()
        setupQrCompanion()

        prefs.getPortal()?.let { saved ->
            if (!intent.getBooleanExtra("EDIT_PORTAL", false)) {
                if (IptvRepository.rawLive.isNotEmpty()) {
                    val savedGroups = prefs.getSelectedGroups(ContentType.LIVE.name)
                    if (savedGroups.isNotEmpty()) {
                        IptvRepository.applyGroupFilter(savedGroups)
                        startActivity(Intent(this, HomeActivity::class.java))
                    } else startActivity(Intent(this, GroupPickerActivity::class.java))
                    finish(); return
                } else { connectWithConfig(saved); return }
            }
        }

        binding.btnConnect.setOnClickListener {
            hideKeyboard()
            val isXtream = binding.rbXtream.isChecked
            connectWithConfig(PortalConfig(
                mode = if (isXtream) "XTREAM" else "M3U",
                serverUrl = binding.etServer.text.toString().trim(),
                username = binding.etUsername.text.toString().trim(),
                password = binding.etPassword.text.toString().trim(),
                m3uUrl = binding.etM3uUrl.text.toString().trim(),
                epgUrl = binding.etEpgUrl.text.toString().trim()
            ))
        }
    }

    private fun setupFields() {
        val fields = listOf(binding.etServer, binding.etUsername, binding.etPassword, binding.etM3uUrl, binding.etEpgUrl)
        for (et in fields) {
            et.isFocusable = true
            et.isFocusableInTouchMode = true
            et.isCursorVisible = true
            et.setOnClickListener { et.requestFocus(); showKeyboard(et) }
            et.setOnKeyListener { v, code, ev ->
                if (ev.action == KeyEvent.ACTION_UP && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
                    showKeyboard(v as EditText); true
                } else false
            }
            et.setOnFocusChangeListener { v, f ->
                (v.background as? GradientDrawable)?.setStroke(dp(if (f) 4 else 2), if (f) Color.WHITE else Color.parseColor("#334155"))
                if (f) showKeyboard(et)
            }
        }
        binding.btnConnect.isFocusable = true
        binding.btnConnect.isFocusableInTouchMode = false
    }

    private fun showKeyboard(et: EditText) {
        et.requestFocus()
        et.postDelayed({
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(et, InputMethodManager.SHOW_FORCED)
        }, 120)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.root.windowToken, 0)
    }

    private fun applyMode(isXtream: Boolean) {
        binding.etServer.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etUsername.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etPassword.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etM3uUrl.visibility = if (isXtream) View.GONE else View.VISIBLE
        val target = if (isXtream) binding.etServer else binding.etM3uUrl
        target.requestFocus(); showKeyboard(target)
    }

    private fun setupModeToggle() {
        applyMode(binding.rbXtream.isChecked)
        binding.rgMode.setOnCheckedChangeListener { _, id -> applyMode(id == binding.rbXtream.id) }
    }

    private fun setupQrCompanion() {
        runCatching {
            val url = LocalCompanionServer.getLocalIpUrl(this)
            binding.tvCompanionUrl.text = url
            binding.ivQrCode.setImageBitmap(LocalCompanionServer.generateQrBitmap(url))
            companionServer = LocalCompanionServer { cfg ->
                runOnUiThread { binding.tvStatus.text = "Received from phone! Connecting..."; connectWithConfig(cfg) }
            }.also { it.start() }
        }
    }

    private fun connectWithConfig(config: PortalConfig) {
        binding.btnConnect.isEnabled = false
        binding.tvStatus.text = "Loading playlist..."
        lifecycleScope.launch {
            val result = IptvRepository.loadAllContent(config)
            if (result.isSuccess) {
                prefs.saveOrUpdateSavedPortal(config, null)
                startActivity(Intent(this@LoginActivity, GroupPickerActivity::class.java)); finish()
            } else {
                binding.btnConnect.isEnabled = true
                binding.tvStatus.text = "Error: ${result.exceptionOrNull()?.message ?: "Failed"}"
            }
        }
    }

    override fun onDestroy() { runCatching { companionServer?.stop() }; super.onDestroy() }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
