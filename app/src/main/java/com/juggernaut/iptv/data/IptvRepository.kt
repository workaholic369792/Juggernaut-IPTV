package com.juggernaut.iptv.data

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
import java.util.Locale
import java.util.concurrent.TimeUnit

object IptvRepository {
    class EpgList : ArrayList<EpgProgram>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()
    var epgMap: Map<String, EpgList> = emptyMap()

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            if (config.mode == "XTREAM") {
                val server = normalizeUrl(config.serverUrl)
                if (server.isBlank() || config.username.isBlank()) {
                    return@withContext Result.failure(Exception("Enter Server URL, Username, and Password"))
                }
                val base = "$server/player_api.php?username=${config.username}&password=${config.password}"
                liveItems = fetchXtreamStreams(config.copy(serverUrl = server), "$base&action=get_live_streams", ContentType.LIVE)
                vodItems = fetchXtreamStreams(config.copy(serverUrl = server), "$base&action=get_vod_streams", ContentType.VOD)
                seriesItems = fetchXtreamStreams(config.copy(serverUrl = server), "$base&action=get_series", ContentType.SERIES)

                if (liveItems.isEmpty() && vodItems.isEmpty() && seriesItems.isEmpty()) {
                    return@withContext Result.failure(Exception("No channels found. Check your Xtream login."))
                }

                val xmlUrl = normalizeUrl(config.epgUrl).ifBlank {
                    "$server/xmltv.php?username=${config.username}&password=${config.password}"
                }
                runCatching { loadEpgStream(xmlUrl) }
            } else {
                val m3u = normalizeUrl(config.m3uUrl)
                if (m3u.isBlank()) {
                    return@withContext Result.failure(Exception("Please enter a valid M3U URL"))
                }
                val parsed = fetchM3uStream(m3u)
                if (parsed.isEmpty()) {
                    return@withContext Result.failure(Exception("No channels loaded from M3U link"))
                }
                liveItems = parsed.filter { it.type == ContentType.LIVE }
                vodItems = parsed.filter { it.type == ContentType.VOD }
                seriesItems = parsed.filter { it.type == ContentType.SERIES }

                val epg = normalizeUrl(config.epgUrl)
                if (epg.isNotBlank()) runCatching { loadEpgStream(epg) }
            }
            Result.success(true)
        } catch (t: Throwable) {
            Result.failure(Exception(t.message ?: "Failed to load playlist"))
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
            val rawList = ArrayList<MediaItemModel>(arr.length())

            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val name = obj.optString("name", "Unknown")
                val cat = obj.optString("category_name", obj.optString("category_id", "General"))
                val logo = obj.optString("stream_icon", obj.optString("cover", ""))
                val epgId = obj.optString("epg_channel_id", "")

                val streamUrl = when (type) {
                    ContentType.LIVE -> {
                        val id = obj.optString("stream_id")
                        "${config.serverUrl}/live/${config.username}/${config.password}/$id.ts"
                    }
                    ContentType.VOD -> {
                        val id = obj.optString("stream_id")
                        val ext = obj.optString("container_extension", "mp4")
                        "${config.serverUrl}/movie/${config.username}/${config.password}/$id.$ext"
                    }
                    ContentType.SERIES -> {
                        val id = obj.optString("series_id")
                        "${config.serverUrl}/series/${config.username}/${config.password}/$id.mp4"
                    }
                }
                rawList.add(MediaItemModel(i.toString(), name, cat, streamUrl, logo, type, epgId))
            }
            return if (type == ContentType.LIVE) mergeFailoverVariants(rawList) else rawList
        }
    }

    private fun fetchM3uStream(url: String): List<MediaItemModel> {
        val req = Request.Builder().url(url).header("User-Agent", "JuggernautIPTV/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val stream = resp.body?.byteStream() ?: return emptyList()

            val items = mutableListOf<MediaItemModel>()
            var currentName = "Channel"
            var currentGroup = "General"
            var currentLogo = ""
            var currentEpg = ""

            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("#EXTINF:")) {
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
                        items.add(
                            MediaItemModel(
                                id = items.size.toString(),
                                name = currentName,
                                category = currentGroup,
                                streamUrl = trimmed,
                                logoUrl = currentLogo,
                                type = type,
                                epgChannelId = currentEpg
                            )
                        )
                    }
                }
            }
            return mergeFailoverVariants(items)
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

    private fun mergeFailoverVariants(list: List<MediaItemModel>): List<MediaItemModel> {
        val grouped = LinkedHashMap<String, MutableList<MediaItemModel>>()
        val tagRegex = Regex("""\b(4K|UHD|FHD|HD|SD|HEVC|H265|BACKUP)\b""", RegexOption.IGNORE_CASE)
        val cleanRegex = Regex("""[^A-Za-z0-9]""")

        for (item in list) {
            if (item.type != ContentType.LIVE) {
                grouped[item.id] = mutableListOf(item)
                continue
            }
            val cleanKey = item.name
                .replace(tagRegex, "")
                .replace(cleanRegex, "")
                .lowercase()
            grouped.getOrPut(cleanKey.ifBlank { item.name }) { mutableListOf() }.add(item)
        }
        return grouped.values.map { variants ->
            val primary = variants.first()
            if (variants.size > 1) {
                primary.copy(fallbackUrls = variants.drop(1).map { it.streamUrl })
            } else {
                primary
            }
        }
    }

    private fun loadEpgStream(url: String) {
        val req = Request.Builder().url(url).header("User-Agent", "JuggernautIPTV/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val stream = resp.body?.byteStream() ?: return

            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(stream, "UTF-8")

            val tempMap = HashMap<String, EpgList>()
            val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)

            var eventType = parser.eventType
            var channelId = ""
            var startMs = 0L
            var endMs = 0L
            var title = ""
            var desc = ""

            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "programme" -> {
                            channelId = parser.getAttributeValue(null, "channel") ?: ""
                            startMs = runCatching { fmt.parse(parser.getAttributeValue(null, "start") ?: "")?.time ?: 0L }.getOrDefault(0L)
                            endMs = runCatching { fmt.parse(parser.getAttributeValue(null, "stop") ?: "")?.time ?: 0L }.getOrDefault(0L)
                            title = ""
                            desc = ""
                        }
                        "title" -> title = runCatching { parser.nextText() }.getOrDefault("")
                        "desc" -> desc = runCatching { parser.nextText() }.getOrDefault("")
                    }
                } else if (eventType == XmlPullParser.END_TAG && parser.name == "programme" && channelId.isNotBlank()) {
                    tempMap.getOrPut(channelId) { EpgList() }
                        .add(EpgProgram(channelId, title, desc, startMs, endMs))
                }
                eventType = parser.next()
            }
            epgMap = tempMap
        }
    }

    fun getNowAndNext(channelId: String): Pair<String, String> {
        if (channelId.isBlank()) return "Live Broadcast" to ""
        val programs = epgMap[channelId] ?: return "Live Broadcast" to ""
        val now = System.currentTimeMillis()
        val currentIdx = programs.indexOfFirst { now in it.startTimeMs..it.endTimeMs }
        if (currentIdx == -1) return "Live Broadcast" to ""
        val current = programs[currentIdx].title
        val next = programs.getOrNull(currentIdx + 1)?.title?.let { "Next: $it" } ?: ""
        return current to next
    }
}
