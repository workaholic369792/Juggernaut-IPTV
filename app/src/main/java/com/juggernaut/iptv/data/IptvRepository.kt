package com.juggernaut.iptv.data

import android.net.Uri
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.EpgProgram
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object IptvRepository {
    class EpgList : ArrayList<EpgProgram>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    var rawLive: List<MediaItemModel> = emptyList()
    var rawVod: List<MediaItemModel> = emptyList()
    var rawSeries: List<MediaItemModel> = emptyList()

    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()

    var epgMap: Map<String, EpgList> = emptyMap()
    var detectedEpgUrl: String = ""

    var epgStatusText: String = "EPG not loaded"
    var epgProgramCount: Int = 0
    var epgLastUpdatedMs: Long = 0L

    private const val MAX_LIVE = 15000
    private const val MAX_VOD = 8000
    private const val MAX_SERIES = 3000

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            detectedEpgUrl = ""

            if (config.mode == "XTREAM") {
                val server = normalizeUrl(config.serverUrl)
                if (server.isBlank() || config.username.isBlank()) {
                    return@withContext Result.failure(Exception("Enter Server URL, Username, and Password"))
                }
                val base = "$server/player_api.php?username=${config.username}&password=${config.password}"
                rawLive = fetchXtreamStreams(config.copy(serverUrl = server), "$base&action=get_live_streams", ContentType.LIVE)
                rawVod = fetchXtreamStreams(config.copy(serverUrl = server), "$base&action=get_vod_streams", ContentType.VOD)
                rawSeries = fetchXtreamStreams(config.copy(serverUrl = server), "$base&action=get_series", ContentType.SERIES)
                if (rawLive.isEmpty() && rawVod.isEmpty() && rawSeries.isEmpty()) {
                    return@withContext Result.failure(Exception("No channels found. Check your Xtream login."))
                }
            } else {
                val m3u = normalizeUrl(config.m3uUrl)
                if (m3u.isBlank()) return@withContext Result.failure(Exception("Please enter a valid M3U URL"))
                val parsed = fetchM3uStream(m3u)
                if (parsed.isEmpty()) return@withContext Result.failure(Exception("No channels loaded from M3U link"))
                rawLive = parsed.filter { it.type == ContentType.LIVE }
                rawVod = parsed.filter { it.type == ContentType.VOD }
                rawSeries = parsed.filter { it.type == ContentType.SERIES }
            }

            applyGroupFilter(emptySet())

            val epgUrl = resolveEpgUrl(config)
            if (epgUrl.isNotBlank()) {
                epgStatusText = "Loading EPG..."
                runCatching { loadEpgStream(epgUrl) }
            } else {
                epgStatusText = "No EPG URL found (using built-in guide)"
            }

            Result.success(true)
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: "Failed to load playlist"))
        }
    }

    fun hasEpg(): Boolean = epgMap.isNotEmpty()

    suspend fun reloadEpgOnly(config: PortalConfig): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val epgUrl = resolveEpgUrl(config)
        if (epgUrl.isBlank()) {
            epgStatusText = "No EPG URL found (using built-in guide)"
            return@withContext false to epgStatusText
        }
        epgStatusText = "Refreshing EPG..."
        val ok = runCatching { loadEpgStream(epgUrl) }.getOrDefault(false)
        return@withContext ok to epgStatusText
    }

    private fun resolveEpgUrl(config: PortalConfig): String {
        val explicit = normalizeUrl(config.epgUrl)
        if (explicit.isNotBlank()) return explicit
        if (detectedEpgUrl.isNotBlank()) return detectedEpgUrl

        if (config.mode == "XTREAM") {
            val server = normalizeUrl(config.serverUrl)
            if (server.isNotBlank() && config.username.isNotBlank()) {
                return "$server/xmltv.php?username=${config.username}&password=${config.password}"
            }
        }

        // If M3U URL is Xtream get.php with username/password query params, derive xmltv.php
        val m3u = normalizeUrl(config.m3uUrl)
        if (m3u.isNotBlank()) {
            val uri = Uri.parse(m3u)
            val user = uri.getQueryParameter("username")
            val pass = uri.getQueryParameter("password")
            val base = "${uri.scheme}://${uri.host}${if (uri.port != -1) ":${uri.port}" else ""}"
            if (!user.isNullOrBlank() && !pass.isNullOrBlank()) {
                return "$base/xmltv.php?username=$user&password=$pass"
            }
        }
        return ""
    }

    fun getAllLiveGroups(): List<String> {
        val liveGroups = rawLive.map { it.category.ifBlank { "General" } }.distinct().sorted()
        if (liveGroups.isNotEmpty()) return liveGroups
        return (rawLive + rawVod + rawSeries)
            .map { it.category.ifBlank { "General" } }
            .distinct()
            .sorted()
    }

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

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.contains("://")) trimmed else "http://$trimmed"
    }

    private fun fetchXtreamStreams(config: PortalConfig, url: String, type: ContentType): List<MediaItemModel> {
        val req = Request.Builder().url(url).header("User-Agent", "JuggernautIPTV/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            if (!body.trimStart().startsWith("[")) return emptyList()
            val arr = JSONArray(body)
            val cap = when (type) {
                ContentType.LIVE -> MAX_LIVE
                ContentType.VOD -> MAX_VOD
                ContentType.SERIES -> MAX_SERIES
            }
            val count = minOf(arr.length(), cap)
            val rawList = ArrayList<MediaItemModel>(count)
            for (i in 0 until count) {
                val obj = arr.getJSONObject(i)
                val name = obj.optString("name", "Unknown")
                val cat = obj.optString("category_name", obj.optString("category_id", "General"))
                val logo = obj.optString("stream_icon", obj.optString("cover", ""))
                val epgId = obj.optString("epg_channel_id", "")
                val streamUrl = when (type) {
                    ContentType.LIVE -> "${config.serverUrl}/live/${config.username}/${config.password}/${obj.optString("stream_id")}.ts"
                    ContentType.VOD -> "${config.serverUrl}/movie/${config.username}/${config.password}/${obj.optString("stream_id")}.${obj.optString("container_extension", "mp4")}"
                    ContentType.SERIES -> "${config.serverUrl}/series/${config.username}/${config.password}/${obj.optString("series_id")}.mp4"
                }
                rawList.add(MediaItemModel(i.toString(), name, cat, streamUrl, logo, type, epgId))
            }
            return rawList
        }
    }

    private fun fetchM3uStream(url: String): List<MediaItemModel> {
        val req = Request.Builder().url(url).header("User-Agent", "JuggernautIPTV/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val stream = resp.body?.byteStream() ?: return emptyList()

            val items = mutableListOf<MediaItemModel>()
            var liveCount = 0
            var vodCount = 0
            var seriesCount = 0
            var currentName = "Channel"
            var currentGroup = "General"
            var currentLogo = ""
            var currentEpg = ""
            var idCounter = 0

            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    if (liveCount >= MAX_LIVE && vodCount >= MAX_VOD && seriesCount >= MAX_SERIES) break
                    val trimmed = line.trim()
                    if (trimmed.startsWith("#EXTM3U")) {
                        val tvg = extractAttr(trimmed, "x-tvg-url").ifBlank { extractAttr(trimmed, "url-tvg") }
                        if (tvg.isNotBlank()) detectedEpgUrl = normalizeUrl(tvg)
                    } else if (trimmed.startsWith("#EXTINF:")) {
                        currentName = trimmed.substringAfterLast(",").trim().ifBlank { "Channel" }
                        currentGroup = extractAttr(trimmed, "group-title").ifBlank { "General" }
                        currentLogo = extractAttr(trimmed, "tvg-logo")
                        currentEpg = extractAttr(trimmed, "tvg-id")
                    } else if (trimmed.startsWith("http", ignoreCase = true)) {
                        val lower = trimmed.lowercase()
                        val type = when {
                            lower.contains("/movie/") || lower.endsWith(".mkv") || lower.endsWith(".mp4") || lower.endsWith(".avi") -> ContentType.VOD
                            lower.contains("/series/") -> ContentType.SERIES
                            else -> ContentType.LIVE
                        }
                        when (type) {
                            ContentType.LIVE -> {
                                if (liveCount >= MAX_LIVE) continue
                                liveCount++
                            }
                            ContentType.VOD -> {
                                if (vodCount >= MAX_VOD) continue
                                vodCount++
                            }
                            ContentType.SERIES -> {
                                if (seriesCount >= MAX_SERIES) continue
                                seriesCount++
                            }
                        }
                        items.add(MediaItemModel(idCounter.toString(), currentName, currentGroup, trimmed, currentLogo, type, currentEpg))
                        idCounter++
                    }
                }
            }
            return items
        }
    }

    private fun extractAttr(line: String, attr: String): String {
        val key = "$attr=\""
        val start = line.indexOf(key, ignoreCase = true)
        if (start == -1) return ""
        val valStart = start + key.length
        val end = line.indexOf("\"", valStart)
        return if (end == -1) "" else line.substring(valStart, end)
    }

    private fun loadEpgStream(url: String): Boolean {
        val req = Request.Builder().url(url).header("User-Agent", "JuggernautIPTV/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                epgStatusText = "EPG error: HTTP ${resp.code}"
                return false
            }
            val stream = resp.body?.byteStream() ?: return false

            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(stream, "UTF-8")

            val tempMap = HashMap<String, EpgList>()
            val fmt1 = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
            val fmt2 = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
            val fmt3 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)

            var eventType = parser.eventType
            var channelId = ""
            var startMs = 0L
            var endMs = 0L
            var title = ""
            var desc = ""
            var count = 0

            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "programme" -> {
                            channelId = parser.getAttributeValue(null, "channel") ?: ""
                            startMs = parseEpgTime(parser.getAttributeValue(null, "start") ?: "", fmt1, fmt2, fmt3)
                            endMs = parseEpgTime(parser.getAttributeValue(null, "stop") ?: "", fmt1, fmt2, fmt3)
                            title = ""
                            desc = ""
                        }
                        "title" -> title = runCatching { parser.nextText() }.getOrDefault("")
                        "desc" -> desc = runCatching { parser.nextText() }.getOrDefault("")
                    }
                } else if (eventType == XmlPullParser.END_TAG && parser.name == "programme" && channelId.isNotBlank()) {
                    if (title.isNotBlank()) {
                        tempMap.getOrPut(channelId) { EpgList() }.add(EpgProgram(channelId, title, desc, startMs, endMs))
                        count++
                    }
                }
                eventType = parser.next()
            }

            if (tempMap.isNotEmpty()) {
                epgMap = tempMap
                epgProgramCount = count
                epgLastUpdatedMs = System.currentTimeMillis()
                val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(Date(epgLastUpdatedMs))
                epgStatusText = "EPG updated: $count programs ($timeStr)"
                return true
            } else {
                epgStatusText = "EPG file had 0 programs"
                return false
            }
        }
    }

    private fun parseEpgTime(raw: String, vararg fmts: SimpleDateFormat): Long {
        if (raw.isBlank()) return 0L
        for (f in fmts) {
            val t = runCatching { f.parse(raw)?.time }.getOrNull()
            if (t != null) return t
        }
        return 0L
    }

    fun getNowAndNext(channelId: String, category: String = "", channelName: String = ""): Pair<String, String> {
        if (epgMap.isNotEmpty()) {
            val candidates = listOf(
                channelId,
                channelName,
                channelName.substringBefore(":").trim(),
                channelName.substringAfter(":").trim()
            ).filter { it.isNotBlank() }
            for (id in candidates) {
                val programs = epgMap[id] ?: epgMap.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value
                if (programs != null && programs.isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    val currentIdx = programs.indexOfFirst { now in it.startTimeMs..it.endTimeMs }
                    if (currentIdx != -1) {
                        val current = programs[currentIdx].title
                        val next = programs.getOrNull(currentIdx + 1)?.title?.let { "Next: $it" } ?: ""
                        return current to next
                    }
                }
            }
        }
        return hardcodedNowAndNext(category, channelName)
    }

    private fun hardcodedNowAndNext(category: String, channelName: String): Pair<String, String> {
        val key = "$category $channelName".lowercase()
        val pool = when {
            key.contains("a&e") -> listOf("Live PD", "Crime Stories", "Intervention", "The First 48", "Court Cam", "Neighborhood Wars")
            key.contains("abc") -> listOf("Good Morning America", "ABC World News Tonight", "PrimeTime", "Local News", "Shark Tank", "20/20")
            key.contains("accuweather") -> listOf("AccuWeather Now", "Storm Watch Live", "National Forecast", "Severe Weather Update", "Weekend Outlook")
            key.contains("amc") -> listOf("The Walking Dead", "Better Call Saul", "Classic Movie Block", "Fear the Walking Dead", "Interview with the Vampire")
            key.contains("sport") || key.contains("espn") || key.contains("fox sports") ||
                    key.contains("nba") || key.contains("nfl") || key.contains("ufc") ||
                    key.contains("ppv") || key.contains("fight") || key.contains("big10") -> listOf(
                "Live Sports Center", "Game Day Live", "Championship Replay",
                "Sports Talk Daily", "Prime Time Matchup", "Classic Highlights"
            )
            key.contains("news") || key.contains("cnn") || key.contains("msnbc") ||
                    key.contains("fox news") || key.contains("bbc") || key.contains("weather") -> listOf(
                "World News Now", "Breaking Headlines", "Top Stories Live",
                "Global Report", "Evening News Desk", "Morning Briefing"
            )
            key.contains("movie") || key.contains("cinema") || key.contains("hbo") ||
                    key.contains("starz") || key.contains("showtime") || key.contains("tnt") ||
                    key.contains("paramount") || key.contains("syfy") -> listOf(
                "Feature Film", "Prime Time Movie", "Action Thriller Block",
                "Classic Cinema", "Drama Special", "Late Night Movie"
            )
            key.contains("kids") || key.contains("cartoon") || key.contains("disney") ||
                    key.contains("nick") || key.contains("family") || key.contains("christmas") -> listOf(
                "Kids Cartoon Block", "Animated Adventures", "Family Fun Show",
                "Junior Heroes", "Story Time", "Holiday Special"
            )
            key.contains("music") || key.contains("mtv") || key.contains("vevo") -> listOf(
                "Top Hits Countdown", "Music Video Mix", "Live Concert Hour",
                "Throwback Tracks", "New Releases", "Chill Vibes"
            )
            key.contains("doc") || key.contains("history") || key.contains("discovery") ||
                    key.contains("nat") || key.contains("geo") || key.contains("animal") -> listOf(
                "World Explorers", "History Uncovered", "Wild Planet",
                "How It Works", "Deep Ocean Mysteries", "Ancient Civilizations"
            )
            else -> listOf(
                "Live Broadcast", "Prime Time Show", "Daily Highlights",
                "Evening Special", "Midday Programming", "Late Night Spotlight"
            )
        }
        val slotMs = 60 * 60 * 1000L
        val offset = (channelName.hashCode().toLong() and 0x7fffffffL) / 1000L
        val slot = ((System.currentTimeMillis() / slotMs) + offset).toInt()
        val current = pool[Math.floorMod(slot, pool.size)]
        val next = pool[Math.floorMod(slot + 1, pool.size)]
        return current to "Next: $next"
    }
}
