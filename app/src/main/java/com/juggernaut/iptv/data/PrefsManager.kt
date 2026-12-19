package com.juggernaut.iptv.data

import android.content.Context
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import org.json.JSONArray
import org.json.JSONObject

class PrefsManager(context: Context) {
    private val prefs = context.getSharedPreferences("juggernaut_prefs", Context.MODE_PRIVATE)

    data class SavedPortal(
        val id: String,
        val name: String,
        val mode: String,
        val serverUrl: String,
        val username: String,
        val password: String,
        val m3uUrl: String,
        val epgUrl: String
    ) {
        fun toConfig() = PortalConfig(
            mode = mode,
            serverUrl = serverUrl,
            username = username,
            password = password,
            m3uUrl = m3uUrl,
            epgUrl = epgUrl
        )
    }

    fun autoPortalName(config: PortalConfig): String {
        val host = config.serverUrl.ifBlank { config.m3uUrl }
            .substringAfter("://").substringBefore("/").substringBefore("?")
        return when {
            config.mode == "XTREAM" && host.isNotBlank() -> "Xtream • $host"
            config.mode == "XTREAM" -> "Xtream • ${config.username.ifBlank { "Portal" }}"
            host.isNotBlank() -> "M3U • $host"
            else -> "M3U Playlist"
        }
    }

    fun getSavedPortals(): MutableList<SavedPortal> {
        val raw = prefs.getString("portals_json", "[]") ?: "[]"
        val list = mutableListOf<SavedPortal>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    SavedPortal(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        mode = o.optString("mode", "M3U"),
                        serverUrl = o.optString("serverUrl", ""),
                        username = o.optString("username", ""),
                        password = o.optString("password", ""),
                        m3uUrl = o.optString("m3uUrl", ""),
                        epgUrl = o.optString("epgUrl", "")
                    )
                )
            }
        }
        // Migrate old single portal if needed
        if (list.isEmpty()) {
            getPortal()?.let { old ->
                val p = SavedPortal(
                    id = "p_" + System.currentTimeMillis(),
                    name = autoPortalName(old),
                    mode = old.mode,
                    serverUrl = old.serverUrl,
                    username = old.username,
                    password = old.password,
                    m3uUrl = old.m3uUrl,
                    epgUrl = old.epgUrl
                )
                list.add(p)
                saveSavedPortals(list)
                setActivePortalId(p.id)
            }
        }
        return list
    }

    private fun saveSavedPortals(list: List<SavedPortal>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("mode", p.mode)
                put("serverUrl", p.serverUrl)
                put("username", p.username)
                put("password", p.password)
                put("m3uUrl", p.m3uUrl)
                put("epgUrl", p.epgUrl)
            })
        }
        prefs.edit().putString("portals_json", arr.toString()).apply()
    }

    fun getActivePortalId(): String? = prefs.getString("active_portal_id", null)

    fun setActivePortalId(id: String?) {
        prefs.edit().putString("active_portal_id", id).apply()
    }

    fun saveOrUpdateSavedPortal(config: PortalConfig, editId: String? = null, customName: String? = null): SavedPortal {
        val list = getSavedPortals()
        val existingIdx = if (!editId.isNullOrBlank()) list.indexOfFirst { it.id == editId } else -1
        val name = customName?.takeIf { it.isNotBlank() }
            ?: if (existingIdx >= 0) list[existingIdx].name else autoPortalName(config)

        val saved = if (existingIdx >= 0) {
            list[existingIdx].copy(
                name = name,
                mode = config.mode,
                serverUrl = config.serverUrl.trimEnd('/'),
                username = config.username,
                password = config.password,
                m3uUrl = config.m3uUrl,
                epgUrl = config.epgUrl
            )
        } else {
            SavedPortal(
                id = "p_" + System.currentTimeMillis(),
                name = name,
                mode = config.mode,
                serverUrl = config.serverUrl.trimEnd('/'),
                username = config.username,
                password = config.password,
                m3uUrl = config.m3uUrl,
                epgUrl = config.epgUrl
            )
        }
        if (existingIdx >= 0) list[existingIdx] = saved else list.add(saved)
        saveSavedPortals(list)
        setActivePortalId(saved.id)
        savePortal(config)
        return saved
    }

    fun deleteSavedPortal(id: String) {
        val list = getSavedPortals()
        val removed = list.firstOrNull { it.id == id }
        list.removeAll { it.id == id }
        saveSavedPortals(list)
        if (getActivePortalId() == id) {
            setActivePortalId(null)
            clearPortal()
        } else if (removed == null) {
            clearPortal()
        }
    }

    fun renameSavedPortal(id: String, newName: String) {
        val list = getSavedPortals()
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) {
            list[idx] = list[idx].copy(name = newName.trim().ifBlank { list[idx].name })
            saveSavedPortals(list)
        }
    }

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
        prefs.edit()
            .remove("mode")
            .remove("serverUrl")
            .remove("username")
            .remove("password")
            .remove("m3uUrl")
            .remove("epgUrl")
            .apply()
    }

    fun getSelectedGroups(typeKey: String): Set<String> =
        prefs.getStringSet("selected_groups_$typeKey", emptySet()) ?: emptySet()

    fun setSelectedGroups(typeKey: String, groups: Set<String>) {
        prefs.edit().putStringSet("selected_groups_$typeKey", groups).apply()
    }

    fun getFavourites(): Set<String> =
        prefs.getStringSet("favourites", emptySet()) ?: emptySet()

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

    fun getHiddenChannels(): Set<String> =
        prefs.getStringSet("hidden_channels", emptySet()) ?: emptySet()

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
                type = ContentType.valueOf(o.optString("type", "LIVE")),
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
                        type = ContentType.valueOf(o.optString("type", "LIVE")),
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
