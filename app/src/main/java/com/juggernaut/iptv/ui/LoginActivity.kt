package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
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
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        setupTvFocus()
        setupModeToggle()
        setupQrCompanion()
        addDeleteLoginButton()

        prefs.getPortal()?.let { saved ->
            if (!intent.getBooleanExtra("EDIT_PORTAL", false)) {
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
                } else {
                    connectWithConfig(saved)
                }
                return
            }
        }

        binding.btnConnect.setOnClickListener {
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

    private fun applyMode(isXtream: Boolean) {
        binding.etServer.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etUsername.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etPassword.visibility = if (isXtream) View.VISIBLE else View.GONE
        binding.etM3uUrl.visibility = if (isXtream) View.GONE else View.VISIBLE

        if (isXtream) {
            binding.etServer.requestFocus()
        } else {
            binding.etM3uUrl.requestFocus()
        }
    }

    private fun setupModeToggle() {
        applyMode(binding.rbXtream.isChecked)

        binding.rgMode.setOnCheckedChangeListener { _, checkedId ->
            applyMode(checkedId == binding.rbXtream.id)
        }

        // Direct click listeners so D-pad center works on TV/Fire TV even if RadioGroup quirks
        for (i in 0 until binding.rgMode.childCount) {
            val child = binding.rgMode.getChildAt(i)
            child.isFocusable = true
            child.isFocusableInTouchMode = false
            child.setOnClickListener {
                val rb = child as? RadioButton ?: return@setOnClickListener
                rb.isChecked = true
                binding.rgMode.check(rb.id)
                applyMode(rb.id == binding.rbXtream.id)
            }
            child.setOnFocusChangeListener { v, hasFocus ->
                v.animate()
                    .scaleX(if (hasFocus) 1.15f else 1f)
                    .scaleY(if (hasFocus) 1.15f else 1f)
                    .setDuration(100)
                    .start()
                v.alpha = if (hasFocus) 1f else 0.85f
            }
        }
    }

    private fun setupTvFocus() {
        val fields = listOf(
            binding.etServer, binding.etUsername, binding.etPassword,
            binding.etM3uUrl, binding.etEpgUrl
        )
        fields.forEach { et ->
            et.isFocusable = true
            et.isFocusableInTouchMode = false
            et.setOnFocusChangeListener { v, hasFocus ->
                (v.background as? GradientDrawable)?.setStroke(
                    if (hasFocus) 4 else 2,
                    if (hasFocus) Color.WHITE else Color.parseColor("#334155")
                )
            }
        }

        val connectBg = GradientDrawable().apply {
            setColor(Color.parseColor("#22D3EE"))
            cornerRadius = 18f
            setStroke(2, Color.parseColor("#0891B2"))
        }
        binding.btnConnect.background = connectBg
        binding.btnConnect.isFocusable = true
        binding.btnConnect.isFocusableInTouchMode = false
        binding.btnConnect.setOnFocusChangeListener { v, hasFocus ->
            connectBg.setStroke(if (hasFocus) 6 else 2, if (hasFocus) Color.WHITE else Color.parseColor("#0891B2"))
            v.animate()
                .scaleX(if (hasFocus) 1.06f else 1f)
                .scaleY(if (hasFocus) 1.06f else 1f)
                .setDuration(100)
                .start()
        }
    }

    private fun addDeleteLoginButton() {
        val root = binding.root
        if (root !is ViewGroup) return

        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#7F1D1D"))
            setStroke(2, Color.parseColor("#EF4444"))
            cornerRadius = 16f
        }
        val delBtn = TextView(this).apply {
            text = "🗑 DELETE SAVED LOGIN / CLEAR PORTAL"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = bg
            setPadding(dp(18), dp(12), dp(18), dp(12))
            isFocusable = true
            isFocusableInTouchMode = false
            setOnFocusChangeListener { v, hasFocus ->
                bg.setStroke(if (hasFocus) 6 else 2, if (hasFocus) Color.WHITE else Color.parseColor("#EF4444"))
                v.animate()
                    .scaleX(if (hasFocus) 1.06f else 1f)
                    .scaleY(if (hasFocus) 1.06f else 1f)
                    .setDuration(100)
                    .start()
            }
            setOnClickListener {
                prefs.clearPortal()
                IptvRepository.clearAll()
                binding.etServer.setText("")
                binding.etUsername.setText("")
                binding.etPassword.setText("")
                binding.etM3uUrl.setText("")
                binding.etEpgUrl.setText("")
                binding.tvStatus.text = "Saved login deleted. Enter a new login."
                binding.btnConnect.isEnabled = true
            }
        }

        val lp: ViewGroup.LayoutParams = when (root) {
            is ConstraintLayout -> ConstraintLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                endToEnd = ConstraintLayout.LayoutParams.PARENT_ID
                bottomMargin = dp(16)
                marginEnd = dp(16)
            }
            is FrameLayout -> FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(dp(16), dp(16), dp(16), dp(16))
            }
            else -> LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.END
                topMargin = dp(12)
                bottomMargin = dp(12)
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
                prefs.savePortal(config)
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
