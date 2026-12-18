package com.juggernaut.iptv.data

import android.content.Context
import com.juggernaut.iptv.model.PortalConfig

class PrefsManager(context: Context) {
    private val prefs = context.getSharedPreferences("juggernaut_prefs", Context.MODE_PRIVATE)

    fun savePortal(config: PortalConfig) {
        prefs.edit()
            .putString("mode", config.mode)
            .putString("serverUrl", config.serverUrl.trimEnd('/'))
            .putString("username", config.username)
            .putString("password", config.password)
            .putString("m3uUrl", config.m3uUrl)
            .putString("epgUrl", config.epgUrl)
            .apply()
    }

    fun getPortal(): PortalConfig? {
        val mode = prefs.getString("mode", null) ?: return null
        return PortalConfig(
            mode = mode,
            serverUrl = prefs.getString("serverUrl", "") ?: "",
            username = prefs.getString("username", "") ?: "",
            password = prefs.getString("password", "") ?: "",
            m3uUrl = prefs.getString("m3uUrl", "") ?: "",
            epgUrl = prefs.getString("epgUrl", "") ?: ""
        )
    }

    fun clearPortal() {
        prefs.edit().remove("mode").apply()
    }

    fun setWallpaperIndex(index: Int) {
        prefs.edit().putInt("wallpaper_idx", index).apply()
    }

    fun getWallpaperIndex(): Int = prefs.getInt("wallpaper_idx", 0)

    fun getHiddenCategories(typeKey: String): Set<String> {
        return prefs.getStringSet("hidden_cats_$typeKey", emptySet()) ?: emptySet()
    }

    fun setHiddenCategories(typeKey: String, hidden: Set<String>) {
        prefs.edit().putStringSet("hidden_cats_$typeKey", hidden).apply()
    }

    fun getHiddenChannels(typeKey: String): Set<String> {
        return prefs.getStringSet("hidden_channels_$typeKey", emptySet()) ?: emptySet()
    }

    fun setHiddenChannels(typeKey: String, hidden: Set<String>) {
        prefs.edit().putStringSet("hidden_channels_$typeKey", hidden).apply()
    }
}
