package com.juggernaut.iptv.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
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

    private val isTvDevice: Boolean by lazy {
        val pm = packageManager
        pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            pm.hasSystemFeature("android.hardware.type.television") ||
            !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }

    private fun appPrefs() = getSharedPreferences("juggernaut_prefs", MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        IptvRepository.init(applicationContext)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        val isEditPortal = intent.getBooleanExtra("EDIT_PORTAL", false)
        val isNewPortal = intent.getBooleanExtra("NEW_PORTAL", false)

        if (!isEditPortal && !isNewPortal) {
            val savedConfig: PortalConfig? = prefs.getSavedPortals()
                .firstOrNull { it.id == prefs.getActivePortalId() }?.toConfig()
                ?: prefs.getSavedPortals().firstOrNull()?.toConfig()
                ?: prefs.getPortal()

            if (savedConfig != null) {
                if (IptvRepository.rawLive.isNotEmpty() || IptvRepository.rawVod.isNotEmpty()) {
                    routeAfterLoad()
                    finish()
                    return
                } else {
                    binding.btnConnect.isEnabled = false
                    binding.tvStatus.text = "Loading saved playlist..."
                    connectWithConfig(savedConfig, autoStart = true)
                    return
                }
            }
        }

        setupFields()
        setupModeToggle()
        setupQrCompanion()

        binding.btnConnect.setOnClickListener {
            hideKeyboard()
            val isXtream = binding.rbXtream.isChecked
            connectWithConfig(
                PortalConfig(
                    mode = if (isXtream) "XTREAM" else "M3U",
                    serverUrl = binding.etServer.text.toString().trim(),
                    username = binding.etUsername.text.toString().trim(),
                    password = binding.etPassword.text.toString().trim(),
                    m3uUrl = binding.etM3uUrl.text.toString().trim(),
                    epgUrl = binding.etEpgUrl.text.toString().trim()
                ),
                autoStart = false
            )
        }
    }

    private fun routeAfterLoad() {
        val savedGroups = prefs.getSelectedGroups(ContentType.LIVE.name)
        if (savedGroups.isNotEmpty()) IptvRepository.applyGroupFilter(savedGroups)
        val lastScreen = appPrefs().getString("last_screen", "home")
        when {
            savedGroups.isEmpty() -> startActivity(Intent(this, GroupPickerActivity::class.java))
            lastScreen == "guide" -> startActivity(Intent(this, TvGuideActivity::class.java))
            else -> startActivity(Intent(this, HomeActivity::class.java))
        }
    }

    private fun allFields(): List<EditText> = listOf(
        binding.etServer, binding.etUsername, binding.etPassword,
        binding.etM3uUrl, binding.etEpgUrl
    )

    private fun visibleFields(): List<EditText> = allFields().filter { it.visibility == View.VISIBLE }

    private fun setupFields() {
        for (et in allFields()) {
            et.inputType = et.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE.inv()
            et.maxLines = 1
            et.setHorizontallyScrolling(true)

            et.isFocusable = true
            et.isFocusableInTouchMode = true
            et.isClickable = true
            et.isCursorVisible = true

            et.setOnClickListener {
                et.requestFocus()
                showKeyboard(et)
            }

            et.setOnKeyListener { v, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    keyCode == KeyEvent.KEYCODE_ENTER ||
                    keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                ) {
                    if (event.action == KeyEvent.ACTION_UP) {
                        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        if (imm?.isActive(et) != true) {
                            showKeyboard(et)
                            true
                        } else false
                    } else false
                } else false
            }

            et.setOnEditorActionListener { v, actionId, event ->
                val cur = v as? EditText ?: return@setOnEditorActionListener false
                when {
                    actionId == EditorInfo.IME_ACTION_NEXT -> {
                        moveFocusToNext(cur)
                        true
                    }
                    actionId == EditorInfo.IME_ACTION_DONE ||
                        actionId == EditorInfo.IME_ACTION_GO -> {
                        connectNow()
                        true
                    }
                    event != null && event.keyCode == KeyEvent.KEYCODE_ENTER &&
                        event.action == KeyEvent.ACTION_DOWN -> {
                        val vis = visibleFields()
                        if (cur == vis.lastOrNull()) connectNow() else moveFocusToNext(cur)
                        true
                    }
                    else -> false
                }
            }

            et.setOnFocusChangeListener { v, hasFocus ->
                (v.background as? GradientDrawable)?.setStroke(
                    dp(if (hasFocus) 4 else 2),
                    if (hasFocus) Color.WHITE else Color.parseColor("#334155")
                )
            }
        }

        binding.btnConnect.isFocusable = true
        binding.btnConnect.isFocusableInTouchMode = false
        updateImeOptions()
    }

    private fun updateImeOptions() {
        val vis = visibleFields()
        vis.forEachIndexed { i, et ->
            et.imeOptions = if (i == vis.lastIndex) {
                EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            } else {
                EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            }
        }
    }

    private fun moveFocusToNext(current: EditText) {
        val vis = visibleFields()
        val idx = vis.indexOf(current)
        if (idx >= 0 && idx + 1 < vis.size) {
            val next = vis[idx + 1]
            next.requestFocus()
            next.post { showKeyboard(next) }
        } else {
            hideKeyboard()
            binding.btnConnect.requestFocus()
        }
    }

    private fun connectNow() {
        hideKeyboard()
        binding.btnConnect.requestFocus()
        if (binding.btnConnect.isEnabled) binding.btnConnect.performClick()
    }

    private fun showKeyboard(et: EditText) {
        et.requestFocus()
        et.postDelayed({
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }, 80)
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

        updateImeOptions()

        val target = if (isXtream) binding.etServer else binding.etM3uUrl
        target.requestFocus()
        if (isTvDevice) showKeyboard(target)
    }

    private fun setupModeToggle() {
        applyMode(binding.rbXtream.isChecked)
        binding.rgMode.setOnCheckedChangeListener { _, id ->
            applyMode(id == binding.rbXtream.id)
        }
    }

    private fun setupQrCompanion() {
        runCatching {
            val url = LocalCompanionServer.getLocalIpUrl(this)
            binding.tvCompanionUrl.text = url
            binding.ivQrCode.setImageBitmap(LocalCompanionServer.generateQrBitmap(url))
            companionServer = LocalCompanionServer { cfg ->
                runOnUiThread {
                    binding.tvStatus.text = "Received from phone! Connecting..."
                    connectWithConfig(cfg, autoStart = false)
                }
            }.also { it.start() }
        }
    }

    private fun connectWithConfig(config: PortalConfig, autoStart: Boolean = false) {
        binding.btnConnect.isEnabled = false
        binding.tvStatus.text = "Loading playlist..."
        lifecycleScope.launch {
            val result = IptvRepository.loadAllContent(config)
            if (result.isSuccess) {
                appPrefs().edit().putLong("LAST_EPG_REFRESH_MS", 0L).apply()

                val portalId = if (intent.getBooleanExtra("EDIT_PORTAL", false)) {
                    intent.getStringExtra("PORTAL_ID")
                } else null

                if (!autoStart || prefs.getSavedPortals().isEmpty()) {
                    prefs.saveOrUpdateSavedPortal(config, portalId)
                }

                val savedGroups = prefs.getSelectedGroups(ContentType.LIVE.name)
                if (savedGroups.isNotEmpty()) IptvRepository.applyGroupFilter(savedGroups)

                if (autoStart) {
                    val lastScreen = appPrefs().getString("last_screen", "home")
                    when {
                        savedGroups.isEmpty() -> startActivity(Intent(this@LoginActivity, GroupPickerActivity::class.java))
                        lastScreen == "guide" -> startActivity(Intent(this@LoginActivity, TvGuideActivity::class.java))
                        else -> startActivity(Intent(this@LoginActivity, HomeActivity::class.java))
                    }
                } else {
                    startActivity(Intent(this@LoginActivity, GroupPickerActivity::class.java))
                }
                finish()
            } else {
                binding.btnConnect.isEnabled = true
                binding.tvStatus.text = "Error: ${result.exceptionOrNull()?.message ?: "Failed"}"
            }
        }
    }

    override fun onDestroy() {
        runCatching { companionServer?.stop() }
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
