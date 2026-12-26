package com.juggernaut.iptv.data

import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.EpgProgram
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object IptvRepository {
    class EpgList : ArrayList<EpgProgram>()
    data class GuideProgram(val channelId: String, val title: String, val startMs: Long, val endMs: Long)
    data class ChannelMatch(val item: MediaItemModel, val score: Int, val reason: String)

    private val BACKUP_EPG_URLS = listOf(
        "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz",
        "https://epgshare01.online/epgshare01/epg_ripper_US_LOCALS1.xml.gz",
        "https://epgshare01.online/epgshare01/epg_ripper_US_SPORTS1.xml.gz",
        "https://www.open-epg.com/files/unitedstates.xml.gz",
        "https://www.open-epg.com/files/unitedkingdom.xml.gz",
        "https://www.open-epg.com/files/canada.xml.gz"
    )

    private val backupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    // Increments each time EPG data changes; TvGuideActivity watches this to rebuild
    @Volatile
    var epgVersion: Int = 0

    private var activeConfig: PortalConfig? = null
    @Volatile
    private var epgLoading = false

    fun clearAll() {
        rawLive = emptyList()
        rawVod = emptyList()
        rawSeries = emptyList()
        liveItems = emptyList()
        vodItems = emptyList()
        seriesItems = emptyList()
        epgMap = emptyMap()
        backupEpgMaps = emptyList()
        detectedEpgUrl = ""
        epgStatusText = "Built-in guide active"
        activeConfig = null
        epgLoading = false
    }

    fun isEpgLoading(): Boolean = epgLoading

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            detectedEpgUrl = ""
            epgMap = emptyMap()
            backupEpgMaps = emptyList()
            epgStatusText = "Built-in guide active"
            activeConfig = config

            if (config.mode == "XTREAM") {
                val server = PlaylistFetcher.normalizeUrl(config.serverUrl)
                if (server.isBlank() || config.username.isBlank() || config.password.isBlank())
                    return@withContext Result.failure(Exception("Enter Server URL, Username, and Password"))
                val c = config.copy(serverUrl = server)
                val base = "$server/player_api.php?username=${config.username}&password=${config.password}"
                rawLive = runCatching { PlaylistFetcher.fetchXtreamLive(c, "$base&action=get_live_streams") }.getOrElse { emptyList() }
                rawVod = runCatching { PlaylistFetcher.fetchXtreamVod(c, "$base&action=get_vod_streams") }.getOrElse { emptyList() }
                rawSeries = emptyList()
                if (rawLive.isEmpty() && rawVod.isEmpty())
                    return@withContext Result.failure(Exception("No channels found. Check Xtream login."))
            } else {
                val m3u = PlaylistFetcher.normalizeUrl(config.m3uUrl)
                if (m3u.isBlank() || (!m3u.startsWith("http://", true) && !m3u.startsWith("https://", true)))
                    return@withContext Result.failure(Exception("Enter full M3U URL starting with http://"))
                val parsed = runCatching { PlaylistFetcher.fetchM3uStream(m3u) }.getOrElse { emptyList() }
                if (parsed.isEmpty()) return@withContext Result.failure(Exception("No channels loaded. Check M3U URL."))
                rawLive = parsed.filter { it.type == ContentType.LIVE }
                rawVod = parsed.filter { it.type == ContentType.VOD }
                rawSeries = parsed.filter { it.type == ContentType.SERIES }
                if (rawLive.isEmpty()) rawLive = parsed
            }

            applyGroupFilter(emptySet())

            // Playlist returns immediately; EPG loads in background
            startEpgLoadInBackground(config)

            Result.success(true)
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: "Failed to load playlist"))
        }
    }

    fun startEpgLoadInBackground(config: PortalConfig? = activeConfig) {
        val cfg = config ?: return
        if (epgLoading) return
        epgLoading = true
        epgStatusText = "Loading playlist EPG..."
        backupScope.launch {
            // 1) Playlist's own EPG — fast path
            try {
                val epgUrl = PlaylistFetcher.resolveEpgUrl(cfg, detectedEpgUrl)
                if (epgUrl.isNotBlank()) {
                    val result: Pair<Map<String, EpgList>?, String>? = runCatching {
                        PlaylistFetcher.loadEpg(epgUrl)
                    }.getOrNull()
                    val res = result?.first
                    if (res != null) {
                        epgMap = res
                        epgStatusText = result.second
                        epgVersion++          // Guide rebuilds now with primary EPG
                    }
                }
            } catch (_: Throwable) { }

            // 2) Backup EPGs in parallel — fill in what the playlist EPG missed
            backupScope.launch {
                try {
                    val backups = loadBackupEpgsParallel()
                    backupEpgMaps = backups
                    if (backups.isNotEmpty()) {
                        epgStatusText = "Backup EPG active (${backups.size}/${BACKUP_EPG_URLS.size})"
                    }
                } catch (_: Throwable) { }
                epgVersion++              // Guide rebuilds again with backup data
                epgLoading = false
            }
        }
    }

    fun forceRefreshEpg() {
        val config = activeConfig
        if (config == null) {
            epgStatusText = "No active playlist"
            return
        }
        epgMap = emptyMap()
        backupEpgMaps = emptyList()
        epgVersion++
        epgLoading = false
        startEpgLoadInBackground(config)
    }

    private suspend fun loadBackupEpgsParallel(): List<Map<String, EpgList>> = coroutineScope {
        BACKUP_EPG_URLS.map { url ->
            async(Dispatchers.IO) {
                val result: Pair<Map<String, EpgList>?, String>? = runCatching {
                    PlaylistFetcher.loadEpg(url)
                }.getOrNull()
                result?.first
            }
        }.awaitAll().filterNotNull().filter { it.isNotEmpty() }
    }

    fun hasEpg(): Boolean = epgMap.isNotEmpty() || backupEpgMaps.isNotEmpty()

    suspend fun reloadEpgOnly(config: PortalConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        forceRefreshEpg()
        true to epgStatusText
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
