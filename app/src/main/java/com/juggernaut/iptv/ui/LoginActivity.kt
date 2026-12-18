package com.juggernaut.iptv.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        prefs.getPortal()?.let { saved ->
            if (intent.getBooleanExtra("EDIT_PORTAL", false).not()) {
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

        setupModeToggle()
        setupQrCompanion()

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

    private fun setupModeToggle() {
        binding.rgMode.setOnCheckedChangeListener { _, checkedId ->
            val isXtream = checkedId == binding.rbXtream.id
            binding.etServer.visibility = if (isXtream) View.VISIBLE else View.GONE
            binding.etUsername.visibility = if (isXtream) View.VISIBLE else View.GONE
            binding.etPassword.visibility = if (isXtream) View.VISIBLE else View.GONE
            binding.etM3uUrl.visibility = if (isXtream) View.GONE else View.VISIBLE
        }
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
        binding.tvStatus.text = "Loading playlist groups..."

        lifecycleScope.launch {
            val result = IptvRepository.loadAllContent(config)
            if (result.isSuccess) {
                prefs.savePortal(config)
                // Always ask which groups to show first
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
}
