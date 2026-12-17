package com.juggernaut.iptv.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.juggernaut.iptv.data.IptvRepository
import com.juggernaut.iptv.data.PrefsManager
import com.juggernaut.iptv.databinding.ActivityHomeBinding
import com.juggernaut.iptv.model.ContentType

class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var prefs: PrefsManager

    private val themes = listOf(
        intArrayOf(Color.parseColor("#090B10"), Color.parseColor("#0F172A")),
        intArrayOf(Color.parseColor("#06121E"), Color.parseColor("#0A2E38")),
        intArrayOf(Color.parseColor("#14091A"), Color.parseColor("#2A0F36")),
        intArrayOf(Color.parseColor("#160D06"), Color.parseColor("#331A08"))
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = PrefsManager(this)

        applyTheme(prefs.getWallpaperIndex())

        binding.tvLiveCount.text = "${IptvRepository.liveItems.size} Channels"
        binding.tvVodCount.text = "${IptvRepository.vodItems.size} Movies"
        binding.tvSeriesCount.text = "${IptvRepository.seriesItems.size} Series"

        binding.cardLiveTv.setOnClickListener { openBrowser(ContentType.LIVE) }
        binding.cardMovies.setOnClickListener { openBrowser(ContentType.VOD) }
        binding.cardSeries.setOnClickListener { openBrowser(ContentType.SERIES) }

        binding.btnWallpaper.setOnClickListener {
            val next = (prefs.getWallpaperIndex() + 1) % themes.size
            prefs.setWallpaperIndex(next)
            applyTheme(next)
        }

        binding.btnChangePortal.setOnClickListener {
            prefs.clearPortal()
            startActivity(Intent(this, LoginActivity::class.java).putExtra("EDIT_PORTAL", true))
            finish()
        }
    }

    private fun applyTheme(index: Int) {
        val colors = themes[index % themes.size]
        val grad = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors)
        binding.homeRoot.background = grad
    }

    private fun openBrowser(type: ContentType) {
        startActivity(Intent(this, BrowserActivity::class.java).putExtra("CONTENT_TYPE", type.name))
    }
}
