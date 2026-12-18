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
    data class GuideProgram(val channelId: String, val title: String, val startMs: Long, val endMs: Long)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true).build()

    var rawLive: List<MediaItemModel> = emptyList()
    var rawVod: List<MediaItemModel> = emptyList()
    var rawSeries: List<MediaItemModel> = emptyList()
    var liveItems: List<MediaItemModel> = emptyList()
    var vodItems: List<MediaItemModel> = emptyList()
    var seriesItems: List<MediaItemModel> = emptyList()

    var epgMap: Map<String, EpgList> = emptyMap()
    var detectedEpgUrl: String = ""
    var epgStatusText: String = "EPG not loaded"

    private const val MAX_LIVE = 15000
    private const val MAX_VOD = 8000
    private const val MAX_SERIES = 3000

    suspend fun loadAllContent(config: PortalConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            detectedEpgUrl = ""
            if (config.mode == "XTREAM") {
                val server = normalizeUrl(config.serverUrl)
                if (server.isBlank() || config.username.isBlank())
                    return@withContext Result.failure(Exception("Enter Server URL, Username, and Password"))
                val base = "$server/player_api.php?username=${config.username}&password=${config.password}"
                rawLive = fetchXtream(config.copy(serverUrl = server), "$base&action=get_live_streams", ContentType.LIVE)
                rawVod = fetchXtream(config.copy(serverUrl = server), "$base&action=get_vod_streams", ContentType.VOD)
                rawSeries = fetchXtream(config.copy(serverUrl = server), "$base&action=get_series", ContentType.SERIES)
                if (rawLive.isEmpty() && rawVod.isEmpty() && rawSeries.isEmpty())
                    return@withContext Result.failure(Exception("No channels found."))
            } else {
                val m3u = normalizeUrl(config.m3uUrl)
                if (m3u.isBlank()) return@withContext Result.failure(Exception("Enter M3U URL"))
                val parsed = fetchM3uStream(m3u)
                if (parsed.isEmpty()) return@withContext Result.failure(Exception("No channels loaded"))
                rawLive = parsed.filter { it.type == ContentType.LIVE }
                rawVod = parsed.filter { it.type == ContentType.VOD }
                rawSeries = parsed.filter { it.type == ContentType.SERIES }
            }
            applyGroupFilter(emptySet())
            val epgUrl = resolveEpgUrl(config)
            if (epgUrl.isNotBlank()) {
                epgStatusText = "Loading EPG..."
                runCatching { loadEpgStream(epgUrl) }
            } else epgStatusText = "Built-in guide active"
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
        ok to epgStatusText
    }

    private fun resolveEpgUrl(config: PortalConfig): String {
        val explicit = normalizeUrl(config.epgUrl)
        if (explicit.isNotBlank()) return explicit
        if (detectedEpgUrl.isNotBlank()) return detectedEpgUrl
        if (config.mode == "XTREAM") {
            val server = normalizeUrl(config.serverUrl)
            if (server.isNotBlank() && config.username.isNotBlank())
                return "$server/xmltv.php?username=${config.username}&password=${config.password}"
        }
        val m3u = normalizeUrl(config.m3uUrl)
        if (m3u.isNotBlank()) {
            val uri = Uri.parse(m3u)
            val user = uri.getQueryParameter("username")
            val pass = uri.getQueryParameter("password")
            val base = "${uri.scheme}://${uri.host}${if (uri.port != -1) ":${uri.port}" else ""}"
            if (!user.isNullOrBlank() && !pass.isNullOrBlank())
                return "$base/xmltv.php?username=$user&password=$pass"
        }
        return ""
    }

    fun getAllLiveGroups(): List<String> {
        val liveGroups = rawLive.map { it.category.ifBlank { "General" } }.distinct().sorted()
        if (liveGroups.isNotEmpty()) return liveGroups
        return (rawLive + rawVod + rawSeries).map { it.category.ifBlank { "General" } }.distinct().sorted()
    }

    fun applyGroupFilter(selectedLiveGroups: Set<String>) {
        liveItems = if (selectedLiveGroups.isEmpty()) rawLive
        else rawLive.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
        if (liveItems.isEmpty() && selectedLiveGroups.isNotEmpty()) {
            vodItems = rawVod.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
            seriesItems = rawSeries.filter { selectedLiveGroups.contains(it.category.ifBlank { "General" }) }
        } else {
            vodItems = rawVod; seriesItems = rawSeries
        }
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.contains("://")) trimmed else "http://$trimmed"
    }

    private fun fetchXtream(config: PortalConfig, url: String, type: ContentType): List<MediaItemModel> {
        val req = Request.Builder().url(url).header("User-Agent", "Juggernaut/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            if (!body.trimStart().startsWith("[")) return emptyList()
            val arr = JSONArray(body)
            val cap = when (type) { ContentType.LIVE -> MAX_LIVE; ContentType.VOD -> MAX_VOD; else -> MAX_SERIES }
            val count = minOf(arr.length(), cap)
            val list = ArrayList<MediaItemModel>(count)
            for (i in 0 until count) {
                val o = arr.getJSONObject(i)
                val name = o.optString("name", "Unknown")
                val cat = o.optString("category_name", "General")
                val urlStr = when (type) {
                    ContentType.LIVE -> "${config.serverUrl}/live/${config.username}/${config.password}/${o.optString("stream_id")}.ts"
                    ContentType.VOD -> "${config.serverUrl}/movie/${config.username}/${config.password}/${o.optString("stream_id")}.${o.optString("container_extension", "mp4")}"
                    else -> "${config.serverUrl}/series/${config.username}/${config.password}/${o.optString("series_id")}.mp4"
                }
                list.add(MediaItemModel(i.toString(), name, cat, urlStr, o.optString("stream_icon", ""), type, o.optString("epg_channel_id", "")))
            }
            return list
        }
    }

    private fun fetchM3uStream(url: String): List<MediaItemModel> {
        val req = Request.Builder().url(url).header("User-Agent", "Juggernaut/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val stream = resp.body?.byteStream() ?: return emptyList()
            val items = mutableListOf<MediaItemModel>()
            var liveCount = 0; var vodCount = 0; var seriesCount = 0; var id = 0
            var name = "Channel"; var group = "General"; var logo = ""; var epgId = ""
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    if (liveCount >= MAX_LIVE && vodCount >= MAX_VOD && seriesCount >= MAX_SERIES) break
                    val t = line.trim()
                    if (t.startsWith("#EXTM3U")) {
                        val tvg = extractAttr(t, "x-tvg-url").ifBlank { extractAttr(t, "url-tvg") }
                        if (tvg.isNotBlank()) detectedEpgUrl = normalizeUrl(tvg)
                    } else if (t.startsWith("#EXTINF:")) {
                        name = t.substringAfterLast(",").trim().ifBlank { "Channel" }
                        group = extractAttr(t, "group-title").ifBlank { "General" }
                        logo = extractAttr(t, "tvg-logo")
                        epgId = extractAttr(t, "tvg-id")
                    } else if (t.startsWith("http", true)) {
                        val l = t.lowercase()
                        val type = when {
                            l.contains("/movie/") || l.endsWith(".mp4") || l.endsWith(".mkv") -> ContentType.VOD
                            l.contains("/series/") -> ContentType.SERIES
                            else -> ContentType.LIVE
                        }
                        if (type == ContentType.LIVE) { if (liveCount >= MAX_LIVE) continue; liveCount++ }
                        if (type == ContentType.VOD) { if (vodCount >= MAX_VOD) continue; vodCount++ }
                        if (type == ContentType.SERIES) { if (seriesCount >= MAX_SERIES) continue; seriesCount++ }
                        items.add(MediaItemModel(id.toString(), name, group, t, logo, type, epgId)); id++
                    }
                }
            }
            return items
        }
    }

    private fun extractAttr(line: String, attr: String): String {
        val key = "$attr=\""
        val s = line.indexOf(key, true)
        if (s == -1) return ""
        val vs = s + key.length
        val e = line.indexOf("\"", vs)
        return if (e == -1) "" else line.substring(vs, e)
    }

    private fun loadEpgStream(url: String): Boolean {
        val req = Request.Builder().url(url).header("User-Agent", "Juggernaut/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) { epgStatusText = "EPG error: ${resp.code}"; return false }
            val stream = resp.body?.byteStream() ?: return false
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(stream, "UTF-8")
            val map = HashMap<String, EpgList>()
            val f1 = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
            val f2 = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
            var ev = parser.eventType; var ch = ""; var st = 0L; var en = 0L; var title = ""; var cnt = 0
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    if (parser.name == "programme") {
                        ch = parser.getAttributeValue(null, "channel") ?: ""
                        st = parseTime(parser.getAttributeValue(null, "start") ?: "", f1, f2)
                        en = parseTime(parser.getAttributeValue(null, "stop") ?: "", f1, f2)
                        title = ""
                    } else if (parser.name == "title") title = runCatching { parser.nextText() }.getOrDefault("")
                } else if (ev == XmlPullParser.END_TAG && parser.name == "programme" && ch.isNotBlank() && title.isNotBlank()) {
                    map.getOrPut(ch) { EpgList() }.add(EpgProgram(ch, title, "", st, en)); cnt++
                }
                ev = parser.next()
            }
            if (map.isNotEmpty()) {
                epgMap = map
                epgStatusText = "EPG updated: $cnt programs"
                return true
            }
            epgStatusText = "Built-in guide active"
            return false
        }
    }

    private fun parseTime(raw: String, vararg f: SimpleDateFormat): Long {
        for (fmt in f) { val t = runCatching { fmt.parse(raw)?.time }.getOrNull(); if (t != null) return t }
        return 0L
    }

    fun getDayBounds(dayOffset: Int): Pair<Long, Long> = GuideData.getDayBounds(dayOffset)
    fun getProgramsForChannel(item: MediaItemModel, start: Long, end: Long): List<GuideProgram> =
        GuideData.getPrograms(item, start, end, epgMap)
    fun getNowAndNext(channelId: String, category: String = "", channelName: String = ""): Pair<String, String> =
        GuideData.getNowAndNext(channelId, category, channelName, epgMap)
}
