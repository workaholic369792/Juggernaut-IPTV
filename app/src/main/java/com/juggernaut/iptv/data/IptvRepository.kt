package com.juggernaut.iptv.data

import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.EpgProgram
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object IptvRepository {
    class EpgList : ArrayList<EpgProgram>()
    data class GuideProgram(val channelId: String, val title: String, val startMs: Long, val endMs: Long)
    data class ChannelMatch(val item: MediaItemModel, val score: Int, val reason: String)

    var rawLive: List<MediaItemModel> = emptyList()
    var rawVod: List<MediaItemModel> = emptyList()
    var rawSeries: List<MediaItemModel> = emptyList()
    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()

    var epgMap: Map<String, EpgList> = emptyMap()
    var detectedEpgUrl: String = ""
    var epgStatusText: String = "Built-in guide active"

    fun clearAll() {
        rawLive = emptyList()
        rawVod = emptyList()
        rawSeries = emptyList()
        liveItems = emptyList()
        vodItems = emptyList()
        seriesItems = emptyList()
        epgMap = emptyMap()
        detectedEpgUrl = ""
        epgStatusText = "Built-in guide active"
    }

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            detectedEpgUrl = ""
            epgMap = emptyMap()
            epgStatusText = "Built-in guide active"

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
            Result.success(true)
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: "Failed to load playlist"))
        }
    }

    fun hasEpg(): Boolean = epgMap.isNotEmpty()

    suspend fun reloadEpgOnly(config: PortalConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val epgUrl = PlaylistFetcher.resolveEpgUrl(config, detectedEpgUrl)
        if (epgUrl.isBlank()) {
            epgStatusText = "No EPG URL found — built-in guide active"
            return@withContext false to epgStatusText
        }
        epgStatusText = "Refreshing EPG..."
        val (res, msg) = runCatching { PlaylistFetcher.loadEpg(epgUrl) }
            .getOrElse { null to "EPG error: ${it.message ?: "failed"}" }
        if (res != null) {
            epgMap = res
            epgStatusText = msg
            true to epgStatusText
        } else {
            epgStatusText = msg
            false to epgStatusText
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

    fun findSportsMatches(
        league: String,
        title: String,
        broadcasts: List<String>,
        limit: Int = 25
    ): List<ChannelMatch> {
        val pool = (rawLive.ifEmpty { liveItems })
            .distinctBy { "${it.name.lowercase()}|${it.category.lowercase()}|${it.streamUrl}" }

        val leagueKeys = when (league.uppercase()) {
            "NFL" -> listOf("nfl", "redzone", "cbs", "fox", "nbc", "espn", "prime", "sunday ticket", "event", "sports")
            "NBA" -> listOf("nba", "espn", "tnt", "abc", "nba tv", "league pass", "event", "sports")
            "WNBA" -> listOf("wnba", "nba tv", "espn", "ion", "prime", "event", "sports")
            "NASCAR" -> listOf("nascar", "fs1", "fs2", "fox sports", "usa", "nbc", "motorsport", "racing", "event")
            "UFC" -> listOf("ufc", "ppv", "fight", "event", "espn", "espn+", "tnt sports", "mma")
            "PFL" -> listOf("pfl", "ppv", "fight", "event", "mma", "espn", "dazn")
            "SOCCER" -> listOf("soccer", "football", "espn", "bein", "sky", "tnt", "usa", "peacock", "paramount", "event", "sports")
            "GOLF" -> listOf("golf", "pga", "cbs", "nbc", "espn", "sports")
            "TENNIS" -> listOf("tennis", "atp", "wta", "espn", "tennis channel", "sports")
            "BOWLING" -> listOf("bowl", "pba", "fox", "fs1", "espn", "sports")
            else -> listOf("sport", "espn", "ppv", "event")
        }

        val stopWords = setOf("vs", "at", "the", "and", "live", "cup", "series", "night", "main", "event", "round", "final", "championship")
        val titleKeys = title.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(" ")
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()

        val broadcastKeys = broadcasts.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

        return pool.mapNotNull { ch ->
            val name = ch.name.lowercase()
            val cat = ch.category.lowercase()
            val combined = "$name $cat"
            var score = 0
            var reason: String? = null

            if (titleKeys.any { name.contains(it) }) {
                score += 120
                reason = "Event match"
            }
            if (epgMap.isNotEmpty()) {
                val (nowTitle, _) = getNowAndNext(ch.id, ch.category, ch.name)
                if (titleKeys.any { nowTitle.lowercase().contains(it) }) {
                    score += 110
                    reason = reason ?: "EPG live"
                }
            }
            broadcastKeys.forEachIndexed { idx, b ->
                when {
                    name.contains(b) -> {
                        score += 100 - (idx * 5).coerceAtMost(30)
                        if (reason == null) reason = b.uppercase()
                    }
                    cat.contains(b) -> {
                        score += 65 - (idx * 5).coerceAtMost(20)
                        if (reason == null) reason = "${b.uppercase()} group"
                    }
                }
            }
            leagueKeys.forEachIndexed { idx, k ->
                if (combined.contains(k)) {
                    score += (if (name.contains(k)) 40 else 25) - (idx * 2).coerceAtMost(15)
                    if (reason == null) reason = k.uppercase()
                }
            }
            if (score > 0) ChannelMatch(ch, score, reason ?: "Sports") else null
        }.sortedByDescending { it.score }.take(limit)
    }

    fun getDayBounds(dayOffset: Int): Pair<Long, Long> = GuideData.getDayBounds(dayOffset)
    fun getProgramsForChannel(item: MediaItemModel, start: Long, end: Long): List<GuideProgram> =
        GuideData.getPrograms(item, start, end, epgMap)
    fun getNowAndNext(channelId: String, category: String = "", channelName: String = ""): Pair<String, String> =
        GuideData.getNowAndNext(channelId, category, channelName, epgMap)
}
