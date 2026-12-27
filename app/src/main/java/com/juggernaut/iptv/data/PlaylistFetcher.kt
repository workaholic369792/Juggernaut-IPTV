package com.juggernaut.iptv.data

import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.EpgProgram
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

internal object PlaylistFetcher {
    private const val MAX_LIVE = 15000
    private const val MAX_VOD = 2000
    private const val MAX_SERIES = 500
    private const val MAX_EPG_PROGRAMS = 120000

    private val UA_LIST = listOf(
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
        "VLC/3.0.18 LibVLC/3.0.18",
        "IPTVSmarters/1.0"
    )

    private val rxQuality = Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264)\\b")
    private val rxRegion = Regex("\\b(east|west|central|mountain|pacific)\\b")
    private val rxNoise = Regex("\\b(channel|network|television|tv|plus|the)\\b")
    private val rxPrefix = Regex("(?i)^[a-z]{2,3}\\s*\\|\\s*")
    private val rxSuffix = Regex("(?i)\\s*\\|\\s*.*$")
    private val rxNonAlnum = Regex("[^a-z0-9]")

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    private fun req(url: String, ua: String = UA_LIST.first()) = Request.Builder()
        .url(url)
        .header("User-Agent", ua)
        .build()

    fun normalizeUrl(raw: String): String {
        var t = raw.trim()
        if (t.isBlank()) return ""
        if (!t.contains("://")) t = "http://$t"
        return t.replace(" ", "%20")
    }

    fun extractServerBase(raw: String): String {
        var s = normalizeUrl(raw)
        val lower = s.lowercase()
        val idxs = listOf(
            lower.indexOf("/player_api.php"),
            lower.indexOf("/get.php"),
            lower.indexOf("/xmltv.php")
        ).filter { it >= 0 }
        if (idxs.isNotEmpty()) s = s.substring(0, idxs.min())
        return s.trimEnd('/')
    }

    private fun appendParamIfMissing(url: String, key: String, value: String): String {
        val regex = Regex("(?i)[?&]" + Regex.escape(key) + "=")
        if (regex.containsMatchIn(url)) return url
        val sep = when {
            url.endsWith("?") || url.endsWith("&") -> ""
            url.contains("?") -> "&"
            else -> "?"
        }
        return "$url$sep$key=$value"
    }

    fun fixM3uUrl(raw: String): String {
        var u = normalizeUrl(raw)
        if (u.contains("get.php", true) &&
            u.contains("username=", true) &&
            u.contains("password=", true)
        ) {
            u = appendParamIfMissing(u, "type", "m3u_plus")
            u = appendParamIfMissing(u, "output", "ts")
        }
        return u
    }

    fun resolveEpgUrl(config: PortalConfig, detected: String): String {
        val explicit = normalizeUrl(config.epgUrl)
        val looksM3u = explicit.contains("get.php", true) ||
            explicit.contains("type=m3u", true) ||
            explicit.endsWith(".m3u", true)
        if (explicit.isNotBlank() && !looksM3u) return explicit
        if (detected.isNotBlank()) return detected
        if (config.mode == "XTREAM") {
            val s = extractServerBase(config.serverUrl)
            if (s.isNotBlank() && config.username.isNotBlank()) {
                val u = Uri.encode(config.username)
                val p = Uri.encode(config.password)
                return "$s/xmltv.php?username=$u&password=$p"
            }
        }
        val m3u = normalizeUrl(config.m3uUrl)
        if (m3u.startsWith("http", true)) {
            val uri = Uri.parse(m3u)
            val u = uri.getQueryParameter("username")
            val p = uri.getQueryParameter("password")
            val base = "${uri.scheme}://${uri.host}${if (uri.port != -1) ":${uri.port}" else ""}"
            if (!u.isNullOrBlank() && !p.isNullOrBlank()) {
                return "$base/xmltv.php?username=${Uri.encode(u)}&password=${Uri.encode(p)}"
            }
        }
        return ""
    }

    fun fetchXtreamLive(config: PortalConfig, url: String): List<MediaItemModel> {
        var lastError: String? = null
        for (ua in UA_LIST) {
            try {
                var result: List<MediaItemModel>? = null
                client.newCall(req(url, ua)).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code}"
                        return@use
                    }
                    val body = resp.body?.string() ?: throw IllegalStateException("Empty response")
                    val cleaned = body.trim().removePrefix("\uFEFF").trim()
                    if (cleaned.startsWith("<")) {
                        lastError = "Server returned HTML instead of Xtream JSON"
                        return@use
                    }
                    if (!cleaned.startsWith("[")) {
                        lastError = "Unexpected Xtream response: ${cleaned.take(80)}"
                        return@use
                    }
                    val arr = JSONArray(cleaned)
                    val count = minOf(arr.length(), MAX_LIVE)
                    val list = ArrayList<MediaItemModel>(count)
                    val encUser = Uri.encode(config.username)
                    val encPass = Uri.encode(config.password)
                    val baseServer = config.serverUrl.trimEnd('/')
                    for (i in 0 until count) {
                        val o = arr.getJSONObject(i)
                        val sid = o.optString("stream_id")
                        val streamUrl = "$baseServer/live/$encUser/$encPass/$sid.ts"
                        list.add(MediaItemModel(
                            i.toString(),
                            o.optString("name", "Unknown"),
                            o.optString("category_name", "General"),
                            streamUrl,
                            o.optString("stream_icon", ""),
                            ContentType.LIVE,
                            o.optString("epg_channel_id", "")
                        ))
                    }
                    if (list.isNotEmpty()) {
                        result = list
                    } else {
                        lastError = "Xtream live streams array is empty"
                    }
                }
                val res = result
                if (res != null) return res
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
            }
        }
        throw IllegalStateException("Xtream load failed: ${lastError ?: "unknown error"}")
    }

    private fun readStr(jr: JsonReader): String = when (jr.peek()) {
        JsonToken.STRING -> jr.nextString()
        JsonToken.NUMBER -> jr.nextString()
        else -> { jr.skipValue(); "" }
    }

    fun fetchXtreamVod(config: PortalConfig, url: String): List<MediaItemModel> {
        return try {
            client.newCall(req(url)).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val reader = resp.body?.charStream() ?: return emptyList()
                val list = ArrayList<MediaItemModel>()
                val encUser = Uri.encode(config.username)
                val encPass = Uri.encode(config.password)
                val baseServer = config.serverUrl.trimEnd('/')
                JsonReader(reader).use { jr ->
                    jr.beginArray()
                    var i = 0
                    while (jr.hasNext() && i < MAX_VOD) {
                        jr.beginObject()
                        var name = "Unknown"; var cat = "Movies"; var logo = ""; var sid = ""; var ext = "mp4"
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "name" -> name = readStr(jr)
                                "category_name" -> cat = readStr(jr)
                                "stream_icon" -> logo = readStr(jr)
                                "stream_id" -> sid = readStr(jr)
                                "container_extension" -> ext = readStr(jr).ifBlank { "mp4" }
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                        if (sid.isNotBlank()) {
                            val streamUrl = "$baseServer/movie/$encUser/$encPass/$sid.$ext"
                            list.add(MediaItemModel(i.toString(), name, cat, streamUrl, logo, ContentType.VOD, ""))
                            i++
                        }
                    }
                    jr.endArray()
                }
                list
            }
        } catch (_: Throwable) { emptyList() }
    }
        fun fetchM3uStream(url: String): List<MediaItemModel> {
        val fixedUrl = fixM3uUrl(url)
        var lastError: String? = null

        for (ua in UA_LIST) {
            try {
                var result: List<MediaItemModel>? = null
                var errInUse: String? = null
                client.newCall(req(fixedUrl, ua)).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        errInUse = "HTTP ${resp.code}"
                        return@use
                    }
                    val rawStream = resp.body?.byteStream() ?: throw IllegalStateException("Empty response body")
                    val stream = maybeGunzip(rawStream)
                    val items = mutableListOf<MediaItemModel>()
                    var lc = 0; var vc = 0; var sc = 0; var id = 0
                    var name = "Channel"; var group = "General"; var logo = ""; var epgId = ""
                    var sawExtInf = false
                    var firstNonBlank: String? = null

                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                        for (line in lines) {
                            if (lc >= MAX_LIVE && vc >= MAX_VOD && sc >= MAX_SERIES) break
                            val t = line.trim()
                            if (t.isEmpty()) continue
                            if (firstNonBlank == null) firstNonBlank = t

                            if (t.startsWith("#EXTM3U", true)) {
                                val tvg = attr(t, "x-tvg-url").ifBlank { attr(t, "url-tvg") }
                                if (tvg.isNotBlank()) IptvRepository.detectedEpgUrl = normalizeUrl(tvg)
                            } else if (t.startsWith("#EXTINF:", true)) {
                                sawExtInf = true
                                name = t.substringAfterLast(",").trim()
                                    .ifBlank { attr(t, "tvg-name").trim() }
                                    .ifBlank { "Channel" }
                                group = attr(t, "group-title").ifBlank { "General" }
                                logo = attr(t, "tvg-logo")
                                epgId = attr(t, "tvg-id")
                            } else if (!t.startsWith("#") && (t.contains("://") || t.startsWith("//"))) {
                                val streamUrl = if (t.startsWith("//")) "http:$t" else t
                                val l = streamUrl.lowercase()
                                val g = group.lowercase()
                                val isLiveUrl = l.contains("/live/") || l.endsWith(".ts") || l.contains(".m3u8")
                                val isVodUrl = l.contains("/movie/") || l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".avi")
                                val isSeriesUrl = l.contains("/series/")
                                val isVodGroup = g.contains("vod") || g.contains("movie") || g.contains("cinema")
                                val isLiveGroup = g.contains("live") || g.contains("24/7") || g.contains("channel") || g.contains("ppv")
                                val type = when {
                                    isSeriesUrl -> ContentType.SERIES
                                    isLiveGroup -> ContentType.LIVE
                                    isVodGroup -> ContentType.VOD
                                    isLiveUrl -> ContentType.LIVE
                                    isVodUrl -> ContentType.VOD
                                    else -> ContentType.LIVE
                                }
                                if (type == ContentType.LIVE) { if (lc >= MAX_LIVE) continue; lc++ }
                                if (type == ContentType.VOD) { if (vc >= MAX_VOD) continue; vc++ }
                                if (type == ContentType.SERIES) { if (sc >= MAX_SERIES) continue; sc++ }
                                items.add(MediaItemModel(id.toString(), name, group, streamUrl, logo, type, epgId))
                                id++
                            }
                        }
                    }

                    if (items.isNotEmpty()) {
                        result = items
                    } else {
                        val fb = firstNonBlank ?: ""
                        errInUse = when {
                            fb.startsWith("<") -> "Server returned HTML/XML instead of M3U"
                            !sawExtInf && fb.isNotEmpty() -> "No #EXTINF entries found (response: ${fb.take(60)})"
                            else -> "No valid channel URLs found in playlist"
                        }
                    }
                }
                val res = result
                if (res != null) return res
                lastError = errInUse
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
            }
        }
        throw IllegalStateException("M3U load failed: ${lastError ?: "unknown error"}")
    }

    private fun attr(line: String, key: String): String {
        val k = "$key=\""
        val s = line.indexOf(k, 0, true)
        if (s == -1) return ""
        val vs = s + k.length
        val e = line.indexOf("\"", vs)
        return if (e == -1) "" else line.substring(vs, e)
    }

    private fun maybeGunzip(input: InputStream): InputStream {
        val buffered = if (input is BufferedInputStream) input else BufferedInputStream(input)
        buffered.mark(2)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()
        return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(buffered) else buffered
    }

    private fun normAlias(s: String): String = s.lowercase()
        .replace(rxQuality, "")
        .replace(rxRegion, "")
        .replace(rxNoise, "")
        .replace(rxPrefix, "")
        .replace(rxSuffix, "")
        .replace(rxNonAlnum, "")

    fun loadEpg(url: String): Pair<Map<String, IptvRepository.EpgList>?, String> {
        return try {
            client.newCall(req(url)).execute().use { resp ->
                if (!resp.isSuccessful) return null to "EPG error: HTTP ${resp.code}"
                val raw = resp.body?.byteStream() ?: return null to "EPG empty"
                val stream = maybeGunzip(raw)
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(SanitizingReader(InputStreamReader(stream, Charsets.UTF_8)))

                val map = HashMap<String, IptvRepository.EpgList>(2048)
                val aliases = HashMap<String, String>(4096)
                val f1 = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
                val f2 = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
                val now = System.currentTimeMillis()

                var ev = parser.eventType
                var chId = ""
                var st = 0L
                var en = 0L
                var title = ""
                var total = 0

                var inChannel = false
                var currentChannelId = ""

                while (ev != XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        XmlPullParser.START_TAG -> {
                            when (parser.name) {
                                "channel" -> {
                                    inChannel = true
                                    currentChannelId = parser.getAttributeValue(null, "id")?.lowercase() ?: ""
                                }
                                "display-name" -> if (inChannel && currentChannelId.isNotBlank()) {
                                    val dn = runCatching { parser.nextText() }.getOrDefault("")
                                    val n = normAlias(dn)
                                    if (n.isNotBlank()) aliases[n] = currentChannelId
                                }
                                "programme" -> {
                                    chId = parser.getAttributeValue(null, "channel")?.lowercase() ?: ""
                                    st = parseTime(parser.getAttributeValue(null, "start") ?: "", f1, f2)
                                    en = parseTime(parser.getAttributeValue(null, "stop") ?: "", f1, f2)
                                    title = ""
                                }
                                "title" -> title = runCatching { parser.nextText() }.getOrDefault("")
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            when (parser.name) {
                                "channel" -> {
                                    if (inChannel && currentChannelId.isNotBlank()) {
                                        val normId = normAlias(currentChannelId)
                                        if (normId.isNotBlank()) aliases[normId] = currentChannelId
                                        val base = currentChannelId
                                            .removeSuffix(".us").removeSuffix(".uk").removeSuffix(".ca")
                                        val normBase = normAlias(base)
                                        if (normBase.isNotBlank()) aliases[normBase] = currentChannelId
                                    }
                                    inChannel = false
                                    currentChannelId = ""
                                }
                                "programme" -> {
                                    if (chId.isNotBlank() && title.isNotBlank() && total < MAX_EPG_PROGRAMS) {
                                        if (en > now - 12 * 3600_000L && st < now + 48 * 3600_000L) {
                                            map.getOrPut(chId) { IptvRepository.EpgList() }
                                                .add(EpgProgram(chId, title.trim(), "", st, en))
                                            total++
                                        }
                                    }
                                    chId = ""
                                    title = ""
                                }
                            }
                        }
                    }
                    ev = parser.next()
                }

                if (aliases.isNotEmpty()) {
                    for ((alias, id) in aliases) {
                        val list = map[id] ?: continue
                        if (!map.containsKey(alias)) map[alias] = list
                    }
                }

                if (map.isEmpty()) return null to "EPG 0 programs"
                map to "EPG updated: $total programs"
            }
        } catch (t: Throwable) {
            null to "EPG error: ${t.message ?: "failed"}"
        }
    }

    private fun parseTime(raw: String, vararg f: SimpleDateFormat): Long {
        for (fmt in f) {
            val t = runCatching { fmt.parse(raw)?.time }.getOrNull()
            if (t != null) return t
        }
        return 0L
    }
}
