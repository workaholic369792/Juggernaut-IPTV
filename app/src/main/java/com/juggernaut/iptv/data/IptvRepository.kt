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
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object IptvRepository {
    class EpgList : ArrayList<EpgProgram>()

    data class GuideProgram(
        val channelId: String,
        val title: String,
        val startMs: Long,
        val endMs: Long
    )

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
                epgStatusText = "Built-in guide active"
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
            epgStatusText = "Built-in guide active"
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
                epgStatusText = "Built-in guide active"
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

    // Returns [dayStartMs, nextDayStartMs] for dayOffset (-1 = yesterday, 0 = today, 1 = tomorrow)
    fun getDayBounds(dayOffset: Int): Pair<Long, Long> {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val start = cal.timeInMillis

        val calEnd = Calendar.getInstance()
        calEnd.timeInMillis = start
        calEnd.add(Calendar.DAY_OF_YEAR, 1)
        return start to calEnd.timeInMillis
    }

    fun getProgramsForChannel(
        item: MediaItemModel,
        dayStartMs: Long,
        dayEndMs: Long
    ): List<GuideProgram> {
        // 1) Try real EPG first
        if (epgMap.isNotEmpty()) {
            val candidates = listOf(
                item.epgChannelId,
                item.name,
                item.name.substringBefore(":").trim(),
                item.name.substringAfter(":").trim()
            ).filter { it.isNotBlank() }

            for (id in candidates) {
                val list = epgMap[id]
                    ?: epgMap.entries.firstOrNull { it.key.equals(id, ignoreCase = true) }?.value
                if (!list.isNullOrEmpty()) {
                    val overlapping = list
                        .filter { it.endTimeMs > dayStartMs && it.startTimeMs < dayEndMs }
                        .map {
                            GuideProgram(
                                channelId = item.id,
                                title = it.title.ifBlank { "Program" },
                                startMs = it.startTimeMs,
                                endMs = it.endTimeMs
                            )
                        }
                        .sortedBy { it.startMs }

                    if (overlapping.isNotEmpty()) {
                        return clipAndPadSchedule(overlapping, dayStartMs, dayEndMs, item.name)
                    }
                }
            }
        }

        // 2) Deterministic hardcoded daily schedule so every channel has full blocks
        return generateHardcodedDaySchedule(item, dayStartMs, dayEndMs)
    }

    private fun clipAndPadSchedule(
        raw: List<GuideProgram>,
        dayStartMs: Long,
        dayEndMs: Long,
        fallbackTitle: String
    ): List<GuideProgram> {
        val out = mutableListOf<GuideProgram>()
        var cursor = dayStartMs
        for (p in raw) {
            val s = maxOf(p.startMs, dayStartMs)
            val e = minOf(p.endMs, dayEndMs)
            if (e <= cursor) continue
            if (s > cursor) {
                out.add(GuideProgram("pad", "Scheduled Programming", cursor, s))
            }
            out.add(GuideProgram(p.channelId, p.title, maxOf(s, cursor), e))
            cursor = e
        }
        if (cursor < dayEndMs) {
            out.add(GuideProgram("pad", fallbackTitle, cursor, dayEndMs))
        }
        return out
    }

    private fun generateHardcodedDaySchedule(
        item: MediaItemModel,
        dayStartMs: Long,
        dayEndMs: Long
    ): List<GuideProgram> {
        val dayIndex = (dayStartMs / (24 * 60 * 60 * 1000L)).toInt()
        val seed = (item.name.hashCode() * 31 + dayIndex * 17)
        val titles = showPoolFor(item.category, item.name)

        val durationsMin: IntArray = when {
            item.name.lowercase().contains("accu") -> intArrayOf(240, 180, 120)
            item.name.lowercase().contains("20/20") || item.name.lowercase().contains("abc") ->
                intArrayOf(100, 120, 60, 90)
            item.name.lowercase().contains("amc") -> intArrayOf(135, 150, 120, 90)
            else -> intArrayOf(60, 90, 120, 45, 135, 60, 90)
        }

        // Offset start minute so blocks don't all align to 00
        val baseOffsetMin = ((kotlin.math.abs(seed) % 45) + 5)
        val cursorStart = dayStartMs + baseOffsetMin * 60_000L

        val result = mutableListOf<GuideProgram>()
        if (cursorStart > dayStartMs) {
            result.add(
                GuideProgram(
                    channelId = item.id,
                    title = titles[0],
                    startMs = dayStartMs,
                    endMs = cursorStart
                )
            )
        }

        var cursor = if (cursorStart < dayStartMs) dayStartMs else cursorStart
        var idx = 1
        while (cursor < dayEndMs) {
            val dur = durationsMin[(kotlin.math.abs(seed) + idx) % durationsMin.size]
            val end = minOf(cursor + dur * 60_000L, dayEndMs)
            val title = titles[(kotlin.math.abs(seed) + idx) % titles.size]
            result.add(GuideProgram(item.id, title, cursor, end))
            cursor = end
            idx++
        }
    
