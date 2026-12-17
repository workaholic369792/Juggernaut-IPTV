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
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

object IptvRepository {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()
    var epgMap: Map<String, List<EpgProgram>> = emptyMap()

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            if (config.mode == "XTREAM") {
                val base = "${config.serverUrl}/player_api.php?username=${config.username}&password=${config.password}"
                liveItems = fetchXtreamStreams(config, "$base&action=get_live_streams", ContentType.LIVE)
                vodItems = fetchXtreamStreams(config, "$base&action=get_vod_streams", ContentType.VOD)
                seriesItems = fetchXtreamStreams(config, "$base&action=get_series", ContentType.SERIES)

                val xmlUrl = config.epgUrl.ifBlank {
                    "${config.serverUrl}/xmltv.php?username=${config.username}&password=${config.password}"
                }
                loadEpg(xmlUrl)
            } else {
                val parsed = fetchM3u(config.m3uUrl)
                liveItems = parsed.filter { it.type == ContentType.LIVE }
                vodItems = parsed.filter { it.type == ContentType.VOD }
                seriesItems = parsed.filter { it.type == ContentType.SERIES }
                if (config.epgUrl.isNotBlank()) loadEpg(config.epgUrl)
            }
            Result.success(true)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchXtreamStreams(config: PortalConfig, url: String, type: ContentType): List<MediaItemModel> {
        val body = httpGet(url) ?: return emptyList()
        val arr = JSONArray(body)
        val rawList = mutableListOf<MediaItemModel>()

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

    private fun fetchM3u(url: String): List<MediaItemModel> {
        val text = httpGet(url) ?: return emptyList()
        val lines = text.lines()
        val items = mutableListOf<MediaItemModel>()
        var currentName = ""
        var currentGroup = "General"
        var currentLogo = ""
        var currentEpg = ""

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXTINF:")) {
                currentName = trimmed.substringAfterLast(",").trim()
                currentGroup = Regex("""group-title="([^"]*)"""").find(trimmed)?.groupValues?.get(1) ?: "General"
                currentLogo = Regex("""tvg-logo="([^"]*)"""").find(trimmed)?.groupValues?.get(1) ?: ""
                currentEpg = Regex("""tvg-id="([^"]*)"""").find(trimmed)?.groupValues?.get(1) ?: ""
            } else if (trimmed.startsWith("http")) {
                val type = when {
                    trimmed.contains("/movie/") || trimmed.endsWith(".mkv") || trimmed.endsWith(".mp4") -> ContentType.VOD
                    trimmed.contains("/series/") -> ContentType.SERIES
                    else -> ContentType.LIVE
                }
                items.add(MediaItemModel(items.size.toString(), currentName, currentGroup, trimmed, currentLogo, type, currentEpg))
            }
        }
        return mergeFailoverVariants(items)
    }

    private fun mergeFailoverVariants(list: List<MediaItemModel>): List<MediaItemModel> {
        val grouped = LinkedHashMap<String, MutableList<MediaItemModel>>()
        for (item in list) {
            val cleanKey = item.name
                .replace(Regex("""\b(4K|UHD|FHD|HD|SD|HEVC|H265|BACKUP)\b""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""[^A-Za-z0-9]"""), "")
                .lowercase()
            grouped.getOrPut(cleanKey.ifBlank { item.name }) { mutableListOf() }.add(item)
        }
        return grouped.values.map { variants ->
            val primary = variants.first()
            primary.copy(fallbackUrls = variants.drop(1).map { it.streamUrl })
        }
    }

    private fun loadEpg(url: String) {
        val xml = httpGet(url) ?: return
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        val tempMap = mutableMapOf<String, MutableList<EpgProgram>>()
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
                    "title" -> title = parser.nextText()
                    "desc" -> desc = parser.nextText()
                }
            } else if (eventType == XmlPullParser.END_TAG && parser.name == "programme" && channelId.isNotBlank()) {
                tempMap.getOrPut(channelId) { mutableListOf() }
                    .add(EpgProgram(channelId, title, desc, startMs, endMs))
            }
            eventType = parser.next()
        }
        epgMap = tempMap
    }

    fun getNowAndNext(channelId: String): Pair<String, String> {
        val programs = epgMap[channelId] ?: return "Live Broadcast" to ""
        val now = System.currentTimeMillis()
        val currentIdx = programs.indexOfFirst { now in it.startTimeMs..it.endTimeMs }
        if (currentIdx == -1) return "Live Broadcast" to ""
        val current = programs[currentIdx].title
        val next = programs.getOrNull(currentIdx + 1)?.title?.let { "Next: $it" } ?: ""
        return current to next
    }

    private fun httpGet(url: String): String? {
        return runCatching {
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }
}
