package com.juggernaut.iptv.data

import android.content.Context
import android.content.SharedPreferences
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.EpgProgram
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections

object IptvRepository {
    class EpgList : ArrayList<EpgProgram>()
    data class GuideProgram(val channelId: String, val title: String, val startMs: Long, val endMs: Long)
    data class ChannelMatch(val item: MediaItemModel, val score: Int, val reason: String)

    data class EpgSource(
        val id: String,
        val name: String,
        val url: String,
        val isPlaylist: Boolean,
        val enabled: Boolean,
        val loaded: Boolean
    )

    private val REGION_URLS = linkedMapOf(
        "USA" to "https://www.open-epg.com/files/unitedstates.xml.gz",
        "CANADA" to "https://www.open-epg.com/files/canada.xml.gz",
        "UK" to "https://www.open-epg.com/files/unitedkingdom.xml.gz"
    )

    private const val PREFS_NAME = "juggernaut_prefs"
    private const val KEY_CUSTOM_SOURCES = "custom_epg_sources_json"
    private const val KEY_DISABLED_SOURCES = "disabled_epg_source_ids"

    private var appContext: Context? = null
    private val epgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val backupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val epgLock = Any()

    private val loadingUrls: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val loadedUrls: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val epgByUrl: MutableMap<String, Map<String, EpgList>> =
        Collections.synchronizedMap(linkedMapOf())

    var rawLive: List<MediaItemModel> = emptyList()
    var rawVod: List<MediaItemModel> = emptyList()
    var rawSeries: List<MediaItemModel> = emptyList()
    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()

    var epgMap: Map<String, EpgList> = emptyMap()
    var backupEpgMaps: List<Map<String, EpgList>> = emptyList()
    var detectedEpgUrl: String = ""
    var epgStatusText: String = "Built-in guide active"

    @Volatile
    var epgVersion: Int = 0

    private var activeConfig: PortalConfig? = null
    private var primaryEpgUrl: String = ""

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs(): SharedPreferences? =
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun clearAll() {
        rawLive = emptyList()
        rawVod = emptyList()
        rawSeries = emptyList()
        liveItems = emptyList()
        vodItems = emptyList()
        seriesItems = emptyList()
        epgMap = emptyMap()
        backupEpgMaps = emptyList()
        epgByUrl.clear()
        detectedEpgUrl = ""
        epgStatusText = "Built-in guide active"
        activeConfig = null
        primaryEpgUrl = ""
        loadedUrls.clear()
        loadingUrls.clear()
    }

    fun isEpgLoading(): Boolean = loadingUrls.isNotEmpty()

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            detectedEpgUrl = ""
            epgMap = emptyMap()
            backupEpgMaps = emptyList()
            epgByUrl.clear()
            loadedUrls.clear()
            loadingUrls.clear()
            epgStatusText = "Built-in guide active"
            activeConfig = config

            if (config.mode == "XTREAM") {
                var server = PlaylistFetcher.extractServerBase(config.serverUrl)
                var username = config.username.trim()
                var password = config.password.trim()

                // If user pasted full get.php URL into Server field with blank credentials, parse them
                if (server.isNotBlank() && (username.isBlank() || password.isBlank())) {
                    val raw = PlaylistFetcher.normalizeUrl(config.serverUrl)
                    val uri = android.net.Uri.parse(raw)
                    val u = uri.getQueryParameter("username")
                    val p = uri.getQueryParameter("password")
                    if (!u.isNullOrBlank()) username = u
                    if (!p.isNullOrBlank()) password = p
                }

                if (server.isBlank() || username.isBlank() || password.isBlank())
                    return@withContext Result.failure(Exception("Enter Server URL, Username, and Password"))

                val c = config.copy(serverUrl = server, username = username, password = password)
                activeConfig = c

                val encUser = android.net.Uri.encode(username)
                val encPass = android.net.Uri.encode(password)
                val base = "$server/player_api.php?username=$encUser&password=$encPass"

                val err = StringBuilder()
                rawLive = try {
                    PlaylistFetcher.fetchXtreamLive(c, "$base&action=get_live_streams")
                } catch (t: Throwable) {
                    err.append(t.message ?: "Xtream live failed")
                    emptyList()
                }
                rawVod = try {
                    PlaylistFetcher.fetchXtreamVod(c, "$base&action=get_vod_streams")
                } catch (_: Throwable) { emptyList() }
                rawSeries = emptyList()

                if (rawLive.isEmpty()) {
                    // Fallback to M3U get.php with the same credentials
                    val fallbackUrl = "$server/get.php?username=$encUser&password=$encPass&type=m3u_plus&output=ts"
                    val parsed = try {
                        PlaylistFetcher.fetchM3uStream(fallbackUrl)
                    } catch (t: Throwable) {
                        err.append("; M3U fallback: ${t.message ?: "failed"}")
                        emptyList()
                    }
                    if (parsed.isNotEmpty()) {
                        rawLive = parsed.filter { it.type == ContentType.LIVE }
                        rawVod = parsed.filter { it.type == ContentType.VOD }
                        rawSeries = parsed.filter { it.type == ContentType.SERIES }
                        if (rawLive.isEmpty()) rawLive = parsed
                    }
                }

                if (rawLive.isEmpty() && rawVod.isEmpty())
                    return@withContext Result.failure(Exception("No channels found. $err"))
            } else {
                val rawM3u = config.m3uUrl.trim()
                val m3u = PlaylistFetcher.normalizeUrl(rawM3u)
                if (m3u.isBlank() || (!m3u.startsWith("http://", true) && !m3u.startsWith("https://", true)))
                    return@withContext Result.failure(Exception("Enter full M3U URL starting with http://"))

                val normalizedConfig = config.copy(m3uUrl = m3u)
                activeConfig = normalizedConfig

                val parsed = try {
                    PlaylistFetcher.fetchM3uStream(m3u)
                } catch (t: Throwable) {
                    return@withContext Result.failure(Exception(t.message ?: "Failed to load M3U"))
                }

                if (parsed.isEmpty())
                    return@withContext Result.failure(Exception("No channels loaded. The server returned an unsupported playlist."))

                rawLive = parsed.filter { it.type == ContentType.LIVE }
                rawVod = parsed.filter { it.type == ContentType.VOD }
                rawSeries = parsed.filter { it.type == ContentType.SERIES }
                if (rawLive.isEmpty()) rawLive = parsed
            }

            applyGroupFilter(emptySet())

            startEpgLoadInBackground(activeConfig ?: config)

            Result.success(true)
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: "Failed to load playlist"))
        }
    }

    fun startEpgLoadInBackground(config: PortalConfig? = activeConfig) {
        val cfg = config ?: return
        epgScope.launch {
            val epgUrl = PlaylistFetcher.resolveEpgUrl(cfg, detectedEpgUrl)
            primaryEpgUrl = epgUrl
            if (epgUrl.isNotBlank() && !isSourceDisabled("playlist")) {
                if (!loadedUrls.contains(epgUrl) && loadingUrls.add(epgUrl)) {
                    try {
                        epgStatusText = "Loading playlist EPG..."
                        val result = runCatching { PlaylistFetcher.loadEpg(epgUrl) }.getOrNull()
                        val res = result?.first
                        if (res != null && res.isNotEmpty()) {
                            synchronized(epgLock) {
                                epgMap = res
                                loadedUrls.add(epgUrl)
                                epgVersion++
                            }
                            epgStatusText = result.second ?: "Playlist EPG loaded"
                        } else {
                            epgStatusText = result?.second ?: "No EPG in playlist"
                        }
                    } finally {
                        loadingUrls.remove(epgUrl)
                    }
                }
            } else if (epgUrl.isBlank()) {
                epgStatusText = "No EPG in playlist — add one in EPG sources"
            }

            val customs = listEpgSources().filter {
                it.enabled && it.id.startsWith("custom:") && it.url.isNotBlank()
            }
            for (src in customs) {
                startLoadBackupUrl(src.url, src.id)
            }
        }
    }

    fun ensureBackupEpgForGroup(groupName: String) {
        val region = detectRegion(groupName) ?: return
        val url = REGION_URLS[region] ?: return
        val id = "region:$region"
        if (isSourceDisabled(id)) return
        startLoadBackupUrl(url, id)
    }

    private fun detectRegion(groupName: String): String? {
        val g = groupName.uppercase()
            .replace(Regex("[^A-Z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (g.isEmpty()) return null

        if (g.contains("CANADA") || g.contains("CANADIAN") || g == "CA" ||
            g.startsWith("CA ") || g.contains(" CA ") || g.contains("CA TSN") || g.contains("TSN")
        ) return "CANADA"

        if (g.contains("UK") || g.contains("UNITED KINGDOM") || g.contains("ENGLISH") ||
            g.contains("EPL") || g.contains("PREMIER LEAGUE") || g.contains("SCOTTISH") ||
            g.contains("EFL") || g.contains("FA CUP") || g.contains("SKY SPORTS") ||
            g.contains("BETFRED") || g.contains("RUGBY") || g.contains("IFOLLOW") ||
            g.contains("LEAGUE OF IRELAND") || g.contains("NATIONAL LEAGUE")
        ) return "UK"

        if (g.contains("USA") || g.contains(" US ") || g.startsWith("US ") || g.contains("AMERICA") ||
            g.contains("NFL") || g.contains("NBA") || g.contains("MLB") || g.contains("NHL") ||
            g.contains("NCAA") || g.contains("MLS") || g.contains("WNBA") || g.contains("UFL") ||
            g.contains("PGA") || g.contains("ESPN") || g.contains("DAZN") || g.contains("SPORTS") ||
            g.contains("PPV") || g.contains("LIVE EVENTS") || g.contains("LOCALS") || g.contains("24/7") ||
            g.contains("KIDS") || g.contains("MOVIES") || g.contains("ENTERTAINMENT") ||
            g.contains("NEWS") || g.contains("MUSIC") || g.contains("PREMIUM")
        ) return "USA"

        return null
    }

    private fun startLoadBackupUrl(url: String, sourceId: String) {
        if (url.isBlank() || isSourceDisabled(sourceId)) return
        if (loadedUrls.contains(url)) return
        if (!loadingUrls.add(url)) return

        backupScope.launch {
            try {
                val result = runCatching { PlaylistFetcher.loadEpg(url) }.getOrNull()
                val res = result?.first
                if (res != null && res.isNotEmpty()) {
                    synchronized(epgLock) {
                        epgByUrl[url] = res
                        backupEpgMaps = epgByUrl.values.toList()
                        loadedUrls.add(url)
                        epgVersion++
                    }
                    epgStatusText = "EPG loaded: $sourceId (${backupEpgMaps.size} backups)"
                }
            } catch (_: Throwable) { }
            finally {
                loadingUrls.remove(url)
            }
        }
    }

    fun forceRefreshEpg() {
        val config = activeConfig ?: return
        synchronized(epgLock) {
            epgMap = emptyMap()
            backupEpgMaps = emptyList()
            epgByUrl.clear()
            loadedUrls.clear()
            loadingUrls.clear()
            epgVersion++
        }
        startEpgLoadInBackground(config)
    }

    fun hasEpg(): Boolean = epgMap.isNotEmpty() || backupEpgMaps.isNotEmpty()

    suspend fun reloadEpgOnly(config: PortalConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        forceRefreshEpg()
        true to epgStatusText
    }
        fun listEpgSources(): List<EpgSource> {
        val p = prefs()
        val disabled = p?.getStringSet(KEY_DISABLED_SOURCES, emptySet())?.toSet() ?: emptySet()
        val out = mutableListOf<EpgSource>()

        val pUrl = primaryEpgUrl.ifBlank {
            activeConfig?.let { PlaylistFetcher.resolveEpgUrl(it, detectedEpgUrl) } ?: ""
        }
        out.add(
            EpgSource(
                id = "playlist",
                name = "Playlist EPG",
                url = pUrl.ifBlank { "Not detected" },
                isPlaylist = true,
                enabled = !disabled.contains("playlist"),
                loaded = pUrl.isNotBlank() && loadedUrls.contains(pUrl)
            )
        )

        REGION_URLS.forEach { (region, url) ->
            val id = "region:$region"
            out.add(
                EpgSource(
                    id = id,
                    name = "$region (backup)",
                    url = url,
                    isPlaylist = false,
                    enabled = !disabled.contains(id),
                    loaded = loadedUrls.contains(url)
                )
            )
        }

        for (custom in loadCustomSources()) {
            out.add(
                EpgSource(
                    id = custom.first,
                    name = custom.second,
                    url = custom.third,
                    isPlaylist = false,
                    enabled = !disabled.contains(custom.first),
                    loaded = loadedUrls.contains(custom.third)
                )
            )
        }
        return out
    }

    private fun isSourceDisabled(id: String): Boolean {
        val disabled = prefs()?.getStringSet(KEY_DISABLED_SOURCES, emptySet()) ?: return false
        return disabled.contains(id)
    }

    private fun urlForSourceId(id: String): String? {
        if (id.startsWith("region:")) {
            val region = id.removePrefix("region:")
            return REGION_URLS[region]
        }
        return loadCustomSources().firstOrNull { it.first == id }?.third
    }

    fun setSourceEnabled(id: String, enabled: Boolean) {
        val p = prefs() ?: return
        val set = (p.getStringSet(KEY_DISABLED_SOURCES, emptySet()) ?: emptySet()).toMutableSet()
        if (enabled) set.remove(id) else set.add(id)
        p.edit().putStringSet(KEY_DISABLED_SOURCES, set).apply()

        if (enabled) {
            if (id == "playlist") {
                activeConfig?.let { startEpgLoadInBackground(it) }
            } else {
                val url = urlForSourceId(id) ?: return
                startLoadBackupUrl(url, id)
            }
        }
    }

    private fun loadCustomSources(): List<Triple<String, String, String>> {
        val p = prefs() ?: return emptyList()
        val raw = p.getString(KEY_CUSTOM_SOURCES, "[]") ?: "[]"
        val out = mutableListOf<Triple<String, String, String>>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Triple(o.optString("id"), o.optString("name"), o.optString("url")))
            }
        }
        return out
    }

    private fun saveCustomSources(list: List<Triple<String, String, String>>) {
        val p = prefs() ?: return
        val arr = JSONArray()
        for ((id, name, url) in list) {
            arr.put(JSONObject().put("id", id).put("name", name).put("url", url))
        }
        p.edit().putString(KEY_CUSTOM_SOURCES, arr.toString()).apply()
    }

    fun addCustomSource(name: String, url: String): Boolean {
        val cleanUrl = PlaylistFetcher.normalizeUrl(url)
        if (cleanUrl.isBlank()) return false
        val list = loadCustomSources().toMutableList()
        val id = "custom:${System.currentTimeMillis()}"
        val cleanName = name.trim().ifBlank { cleanUrl.substringAfter("://").substringBefore("/").take(24) }
        list.add(Triple(id, cleanName, cleanUrl))
        saveCustomSources(list)
        startLoadBackupUrl(cleanUrl, id)
        return true
    }

    fun removeCustomSource(id: String) {
        val custom = loadCustomSources().firstOrNull { it.first == id }
        val list = loadCustomSources().filterNot { it.first == id }
        saveCustomSources(list)
        val p = prefs()
        val set = (p?.getStringSet(KEY_DISABLED_SOURCES, emptySet()) ?: emptySet()).toMutableSet()
        set.remove(id)
        p?.edit()?.putStringSet(KEY_DISABLED_SOURCES, set)?.apply()

        if (custom != null) {
            val url = custom.third
            synchronized(epgLock) {
                epgByUrl.remove(url)
                loadedUrls.remove(url)
                backupEpgMaps = epgByUrl.values.toList()
                epgVersion++
            }
        }
    }

    fun getAllLiveGroups(): List<String> =
        rawLive.map { it.category.ifBlank { "General" } }.distinct().sorted()

    fun applyGroupFilter(selectedLiveGroups: Set<String>) {
        liveItems = if (selectedLiveGroups.isEmpty()) rawLive
        else rawLive.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
        vodItems = rawVod
        seriesItems = rawSeries
    }

    private fun normalizeSportsText(raw: String): String = raw.lowercase()
        .replace("+", " plus ")
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun findSportsMatches(
        league: String,
        title: String,
        broadcasts: List<String>,
        limit: Int = 30
    ): List<ChannelMatch> {
        val pool = (rawLive.ifEmpty { liveItems })
            .distinctBy { "${it.name.lowercase()}|${it.category.lowercase()}|${it.streamUrl}" }

        val leagueTokens = when (league.uppercase()) {
            "NFL" -> listOf("nfl", "sunday ticket", "redzone", "football", "cbs", "fox", "nbc", "espn", "prime", "ppv", "event", "sport")
            "NBA" -> listOf("nba", "basketball", "espn", "tnt", "abc", "ppv", "event", "sport")
            "WNBA" -> listOf("wnba", "nba", "basketball", "espn", "prime", "ion", "ppv", "event", "sport")
            "NASCAR" -> listOf("nascar", "motorsport", "racing", "f1", "formula 1", "dirtvision", "flosports", "fox", "nbc", "ppv", "event", "sport")
            "UFC" -> listOf("ufc", "mma", "boxing", "fight", "ppv", "event", "espn", "dazn", "sport")
            "PFL" -> listOf("pfl", "mma", "fight", "ppv", "event", "espn", "dazn", "sport")
            "SOCCER" -> listOf("soccer", "football", "mls", "premier", "liga", "serie", "bundesliga", "uefa", "champions", "fanatiz", "bein", "peacock", "dazn", "event", "sport")
            "GOLF" -> listOf("golf", "pga", "lpga", "cbs", "nbc", "espn", "sport")
            "TENNIS" -> listOf("tennis", "atp", "wta", "espn", "sky", "ppv", "event", "sport")
            "BOWLING" -> listOf("bowl", "pba", "fox", "fs1", "espn", "sport")
            else -> listOf("sport", "espn", "ppv", "event")
        }

        val networkTokens = mapOf(
            "espn" to listOf("espn", "espn plus"),
            "abc" to listOf("abc", "local abc", "abc locals"),
            "cbs" to listOf("cbs", "local cbs", "cbs locals"),
            "fox" to listOf("fox", "local fox", "fox locals", "fs1", "fs2"),
            "nbc" to listOf("nbc", "local nbc", "nbc locals", "peacock"),
            "peacock" to listOf("peacock"),
            "prime" to listOf("prime", "amazon"),
            "amazon" to listOf("amazon", "prime"),
            "dazn" to listOf("dazn"),
            "sky" to listOf("sky", "sky sports"),
            "tnt" to listOf("tnt", "sports"),
            "ppv" to listOf("ppv", "live events", "events")
        )

        val stopWords = setOf(
            "vs", "at", "the", "and", "live", "cup", "series", "night",
            "main", "event", "round", "final", "championship", "game"
        )
        val titleKeys = normalizeSportsText(title)
            .split(" ")
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()

        val normBroadcasts = broadcasts.map(::normalizeSportsText).filter { it.isNotEmpty() }
        val expandedBroadcastTokens = normBroadcasts.flatMap { b ->
            val mapped = networkTokens.entries
                .filter { (k, _) -> b.contains(k) }
                .flatMap { it.value }
            listOf(b) + mapped
        }.distinct()

        return pool.mapNotNull { ch ->
            val name = normalizeSportsText(ch.name)
            val cat = normalizeSportsText(ch.category)
            var score = 0
            var reason: String? = null

            if (titleKeys.any { name.contains(it) }) {
                score += 150
                reason = "Event match"
            }
            if (hasEpg()) {
                val (nowTitle, _) = getNowAndNext(ch.id, ch.category, ch.name)
                val nowNorm = normalizeSportsText(nowTitle)
                if (titleKeys.any { nowNorm.contains(it) }) {
                    score += 125
                    reason = reason ?: "EPG live"
                }
            }
            expandedBroadcastTokens.forEachIndexed { idx, tok ->
                when {
                    name.contains(tok) -> {
                        score += (110 - idx * 4).coerceAtLeast(45)
                        if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                    }
                    cat.contains(tok) -> {
                        score += (90 - idx * 4).coerceAtLeast(35)
                        if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                    }
                }
            }
            leagueTokens.forEachIndexed { idx, tok ->
                val inCat = cat.contains(tok)
                val inName = name.contains(tok)
                if (inCat || inName) {
                    val base = if (idx == 0 && inCat) 85 else if (inCat) 60 else 45
                    score += (base - idx * 3).coerceAtLeast(15)
                    if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                }
            }
            if (cat.contains("24 7") || cat.contains("replay") || cat.contains("radio") || cat.contains("movie")) {
                score -= 35
            }
            if (score > 0) ChannelMatch(ch, score, reason ?: ch.category.ifBlank { "Sports" }) else null
        }.sortedByDescending { it.score }.take(limit)
    }

    fun getDayBounds(dayOffset: Int): Pair<Long, Long> = GuideData.getDayBounds(dayOffset)

    fun getProgramsForChannel(item: MediaItemModel, start: Long, end: Long): List<GuideProgram> {
        val main = GuideData.getPrograms(item, start, end, epgMap)
        if (main.isNotEmpty()) return main
        for (map in backupEpgMaps) {
            val progs = GuideData.getPrograms(item, start, end, map)
            if (progs.isNotEmpty()) return progs
        }
        return emptyList()
    }

    fun getNowAndNext(channelId: String, category: String = "", channelName: String = ""): Pair<String, String> {
        val primary = GuideData.getNowAndNext(channelId, category, channelName, epgMap)
        if (primary.first.isNotBlank() && primary.first != "No information") return primary
        for (map in backupEpgMaps) {
            val backup = GuideData.getNowAndNext(channelId, category, channelName, map)
            if (backup.first.isNotBlank() && backup.first != "No information") return backup
        }
        return primary
    }
}
