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

    var rawLive: List<MediaItemModel> = emptyList()
    var rawVod: List<MediaItemModel> = emptyList()
    var rawSeries: List<MediaItemModel> = emptyList()
    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()

    var epgMap: Map<String, EpgList> = emptyMap()
    var detectedEpgUrl: String = ""
    var epgStatusText: String = "EPG not loaded"

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            detectedEpgUrl = ""
            if (config.mode == "XTREAM") {
                val server = PlaylistFetcher.normalizeUrl(config.serverUrl)
                if (server.isBlank() || config.username.isBlank())
                    return@withContext Result.failure(Exception("Enter Server URL, Username, and Password"))
                val c = config.copy(serverUrl = server)
                val base = "$server/player_api.php?username=${config.username}&password=${config.password}"
                rawLive = PlaylistFetcher.fetchXtream(c, "$base&action=get_live_streams", ContentType.LIVE)
                rawVod = PlaylistFetcher.fetchXtream(c, "$base&action=get_vod_streams", ContentType.VOD)
                rawSeries = PlaylistFetcher.fetchXtream(c, "$base&action=get_series", ContentType.SERIES)
                if (rawLive.isEmpty() && rawVod.isEmpty() && rawSeries.isEmpty())
                    return@withContext Result.failure(Exception("No channels found."))
            } else {
                val m3u = PlaylistFetcher.normalizeUrl(config.m3uUrl)
                if (m3u.isBlank()) return@withContext Result.failure(Exception("Enter M3U URL"))
                val parsed = PlaylistFetcher.fetchM3uStream(m3u)
                if (parsed.isEmpty()) return@withContext Result.failure(Exception("No channels loaded"))
                rawLive = parsed.filter { it.type == ContentType.LIVE }
                rawVod = parsed.filter { it.type == ContentType.VOD }
                rawSeries = parsed.filter { it.type == ContentType.SERIES }
            }
            applyGroupFilter(emptySet())

            val epgUrl = PlaylistFetcher.resolveEpgUrl(config, detectedEpgUrl)
            if (epgUrl.isNotBlank()) {
                epgStatusText = "Loading EPG..."
                val res = runCatching { PlaylistFetcher.loadEpg(epgUrl) }.getOrNull()
                if (res != null) {
                    epgMap = res
                    epgStatusText = "EPG updated: ${res.values.sumOf { it.size }} programs"
                } else {
                    epgStatusText = "Built-in guide active"
                }
            } else {
                epgStatusText = "Built-in guide active"
            }
            Result.success(true)
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: "Failed to load playlist"))
        }
    }

    fun hasEpg(): Boolean = epgMap.isNotEmpty()

    suspend fun reloadEpgOnly(config: PortalConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val epgUrl = PlaylistFetcher.resolveEpgUrl(config, detectedEpgUrl)
        if (epgUrl.isBlank()) {
            epgStatusText = "Built-in guide active"
            return@withContext false to epgStatusText
        }
        epgStatusText = "Refreshing EPG..."
        val res = runCatching { PlaylistFetcher.loadEpg(epgUrl) }.getOrNull()
        if (res != null) {
            epgMap = res
            epgStatusText = "EPG updated: ${res.values.sumOf { it.size }} programs"
            true to epgStatusText
        } else {
            epgStatusText = "Built-in guide active"
            false to epgStatusText
        }
    }

    fun getAllLiveGroups(): List<String> =
        rawLive.map { it.category.ifBlank { "General" } }.distinct().sorted()

    fun getAllVodGroups(): List<String> =
        rawVod.map { it.category.ifBlank { "General" } }.distinct().sorted()

    fun getAllSeriesGroups(): List<String> =
        rawSeries.map { it.category.ifBlank { "General" } }.distinct().sorted()

    fun applyGroupFilter(selectedLiveGroups: Set<String>) {
        liveItems = if (selectedLiveGroups.isEmpty()) rawLive
        else rawLive.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
        if (liveItems.isEmpty() && selectedLiveGroups.isNotEmpty()) {
            vodItems = rawVod.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
            seriesItems = rawSeries.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
        } else {
            vodItems = rawVod
            seriesItems = rawSeries
        }
    }

    fun getDayBounds(dayOffset: Int): Pair<Long, Long> = GuideData.getDayBounds(dayOffset)
    fun getProgramsForChannel(item: MediaItemModel, start: Long, end: Long): List<GuideProgram> =
        GuideData.getPrograms(item, start, end, epgMap)
    fun getNowAndNext(channelId: String, category: String = "", channelName: String = ""): Pair<String, String> =
        GuideData.getNowAndNext(channelId, category, channelName, epgMap)
}
