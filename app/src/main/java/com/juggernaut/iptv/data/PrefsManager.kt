package com.juggernaut.iptv.data

import android.content.Context
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import org.json.JSONArray
import org.json.JSONObject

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
        prefs.edit().clear().apply()
    }

    fun getSelectedGroups(typeKey: String): Set<String> {
        return prefs.getStringSet("selected_groups_$typeKey", emptySet()) ?: emptySet()
    }

    fun setSelectedGroups(typeKey: String, groups: Set<String>) {
        prefs.edit().putStringSet("selected_groups_$typeKey", groups).apply()
    }

    fun getFavourites(): Set<String> {
        return prefs.getStringSet("favourites", emptySet()) ?: emptySet()
    }

    fun toggleFavourite(streamUrl: String): Boolean {
        val set = getFavourites().toMutableSet()
        val added = if (set.contains(streamUrl)) {
            set.remove(streamUrl); false
        } else {
            set.add(streamUrl); true
        }
        prefs.edit().putStringSet("favourites", set).apply()
        return added
    }

    fun getHiddenChannels(): Set<String> {
        return prefs.getStringSet("hidden_channels", emptySet()) ?: emptySet()
    }

    fun setHiddenChannels(hidden: Set<String>) {
        prefs.edit().putStringSet("hidden_channels", hidden).apply()
    }

    fun saveLastWatched(item: MediaItemModel) {
        val obj = JSONObject().apply {
            put("id", item.id)
            put("name", item.name)
            put("category", item.category)
            put("streamUrl", item.streamUrl)
            put("logoUrl", item.logoUrl)
            put("type", item.type.name)
            put("epgChannelId", item.epgChannelId)
        }
        prefs.edit().putString("last_watched", obj.toString()).apply()
    }

    fun getLastWatched(): MediaItemModel? {
        val raw = prefs.getString("last_watched", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            MediaItemModel(
                id = o.optString("id"),
                name = o.optString("name"),
                category = o.optString("category"),
                streamUrl = o.optString("streamUrl"),
                logoUrl = o.optString("logoUrl"),
                type = com.juggernaut.iptv.model.ContentType.valueOf(o.optString("type", "LIVE")),
                epgChannelId = o.optString("epgChannelId")
            )
        }.getOrNull()
    }

    fun saveRecentItems(list: List<MediaItemModel>) {
        val arr = JSONArray()
        list.take(10).forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("category", item.category)
                put("streamUrl", item.streamUrl)
                put("logoUrl", item.logoUrl)
                put("type", item.type.name)
                put("epgChannelId", item.epgChannelId)
            })
        }
        prefs.edit().putString("recent_items", arr.toString()).apply()
    }

    fun getRecentItems(): List<MediaItemModel> {
        val raw = prefs.getString("recent_items", "[]") ?: "[]"
        val result = mutableListOf<MediaItemModel>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    MediaItemModel(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        category = o.optString("category"),
                        streamUrl = o.optString("streamUrl"),
                        logoUrl = o.optString("logoUrl"),
                        type = com.juggernaut.iptv.model.ContentType.valueOf(o.optString("type", "LIVE")),
                        epgChannelId = o.optString("epgChannelId")
                    )
                )
            }
        }
        return result
    }

    fun addRecentItem(item: MediaItemModel) {
        val current = getRecentItems().toMutableList()
        current.removeAll { it.streamUrl == item.streamUrl }
        current.add(0, item)
        saveRecentItems(current)
        saveLastWatched(item)
    }
}
