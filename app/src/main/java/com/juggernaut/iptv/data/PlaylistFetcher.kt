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
import okhttp3.Response
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.CharBuffer
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

internal object PlaylistFetcher {
    private const val MAX_LIVE = 15000
    private const val MAX_VOD = 2000
    private const val MAX_SERIES = 500
    private const val MAX_EPG_PROGRAMS = 150000

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    private fun req(url: String) = Request.Builder()
        .url(url)
        .header("User-Agent", "IPTVSmarters/1.0")
        .build()

    fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.isBlank()) return ""
        return if (t.contains("://")) t else "http://$t"
    }

    fun resolveEpgUrl(config: PortalConfig, detected: String): String {
        val explicit = normalizeUrl(config.epgUrl)
        val looksM3u = explicit.contains("get.php", true) ||
            explicit.contains("type=m3u", true) ||
            explicit.endsWith(".m3u", true)
        if (explicit.isNotBlank() && !looksM3u) return explicit
        if (detected.isNotBlank()) return detected
        if (config.mode == "XTREAM") {
            val s = normalizeUrl(config.serverUrl)
            if (s.isNotBlank() && config.username.isNotBlank())
                return "$s/xmltv.php?username=${config.username}&password=${config.password}"
        }
        val m3u = normalizeUrl(config.m3uUrl)
        if (m3u.startsWith("http", true)) {
            val uri = Uri.parse(m3u)
            val u = uri.getQueryParameter("username")
            val p = uri.getQueryParameter("password")
            val base = "${uri.scheme}://${uri.host}${if (uri.port != -1) ":${uri.port}" else ""}"
            if (!u.isNullOrBlank() && !p.isNullOrBlank())
                return "$base/xmltv.php?username=$u&password=$p"
        }
        return ""
    }

    fun fetchXtreamLive(config: PortalConfig, url: String): List<MediaItemModel> {
        client.newCall(req(url)).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            if (!body.trimStart().startsWith("[")) return emptyList()
            val arr = JSONArray(body)
            val count = minOf(arr.length(), MAX_LIVE)
            val list = ArrayList<MediaItemModel>(count)
            for (i in 0 until count) {
                val o = arr.getJSONObject(i)
                val u = "${config.serverUrl}/live/${config.username}/${config.password}/${o.optString("stream_id")}.ts"
                list.add(MediaItemModel(
                    i.toString(),
                    o.optString("name", "Unknown"),
                    o.optString("category_name", "General"),
                    u,
                    o.optString("stream_icon", ""),
                    ContentType.LIVE,
                    o.optString("epg_channel_id", "")
                ))
            }
            return list
        }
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
                            val u = "${config.serverUrl}/movie/${config.username}/${config.password}/$sid.$ext"
                            list.add(MediaItemModel(i.toString(), name, cat, u, logo, ContentType.VOD, ""))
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
        client.newCall(req(url)).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val stream = resp.body?.byteStream() ?: return emptyList()
            val items = mutableListOf<MediaItemModel>()
            var lc = 0; var vc = 0; var sc = 0; var id = 0
            var name = "Channel"; var group = "General"; var logo = ""; var epgId = ""
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    if (lc >= MAX_LIVE && vc >= MAX_VOD && sc >= MAX_SERIES) break
                    val t = line.trim()
                    if (t.startsWith("#EXTM3U")) {
                        val tvg = attr(t, "x-tvg-url").ifBlank { attr(t, "url-tvg") }
                        if (tvg.isNotBlank()) IptvRepository.detectedEpgUrl = normalizeUrl(tvg)
                    } else if (t.startsWith("#EXTINF:")) {
                        name = t.substringAfterLast(",").trim().ifBlank { "Channel" }
                        group = attr(t, "group-title").ifBlank { "General" }
                        logo = attr(t, "tvg-logo")
                        epgId = attr(t, "tvg-id")
                    } else if (t.startsWith("http", true)) {
                        val l = t.lowercase()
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
                        items.add(MediaItemModel(id.toString(), name, group, t, logo, type, epgId))
                        id++
                    }
                }
            }
            return items
        }
    }

    private fun attr(line: String, key: String): String {
        val k = "$key=\""
        val s = line.indexOf(k, 0, true)
        if (s == -1) return ""
        val vs = s + k.length
        val e = line.indexOf("\"", vs)
        return if (e == -1) "" else line.substring(vs, e)
    }

    private fun openStream(url: String, response: Response): InputStream {
        val raw = response.body?.byteStream() ?: return "".byteInputStream()
        val enc = response.header("Content-Encoding")?.lowercase()
        val isGzip = url.endsWith(".gz", true) || enc == "gzip"
        return if (isGzip) runCatching { GZIPInputStream(raw) }.getOrDefault(raw) else raw
    }

    private fun normAlias(s: String): String = s.lowercase()
        .replace(Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264)\\b"), "")
        .replace(Regex("\\b(east|west|central|mountain|pacific)\\b"), "")
        .replace(Regex("(?i)^[a-z]{2,3}\\s*\\|\\s*"), "")
        .replace(Regex("(?i)\\s*\\|\\s*.*$"), "")
        .replace(Regex("[^a-z0-9]"), "")

    fun loadEpg(url: String): Pair<Map<String, IptvRepository.EpgList>?, String> {
        return try {
            client.newCall(req(url)).execute().use { resp ->
                if (!resp.isSuccessful) return null to "EPG error: HTTP ${resp.code}"
                val stream = openStream(url, resp)
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(SanitizingReader(InputStreamReader(stream, Charsets.UTF_8)))

                val map = HashMap<String, IptvRepository.EpgList>()
                val aliases = HashMap<String, String>()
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
                var displayName = ""

                while (ev != XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        XmlPullParser.START_TAG -> {
                            when (parser.name) {
                                "channel" -> {
                                    inChannel = true
                                    currentChannelId = parser.getAttributeValue(null, "id")?.lowercase() ?: ""
                                    displayName = ""
                                }
                                "display-name" -> if (inChannel) {
                                    displayName = runCatching { parser.nextText() }.getOrDefault("")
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
                                    if (inChannel && currentChannelId.isNotBlank() && displayName.isNotBlank()) {
                                        val norm = normAlias(displayName)
                                        if (norm.isNotBlank()) aliases[norm] = currentChannelId
                                    }
                                    inChannel = false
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

private class SanitizingReader(private val delegate: Reader) : Reader() {
    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        val n = delegate.read(cbuf, off, len)
        if (n <= 0) return n
        for (i in off until off + n) {
            val c = cbuf[i]
            if (c == '\u0000' || c == '\u000B' || c == '\u000C' ||
                (c < ' ' && c != '\n' && c != '\r' && c != '\t')
            ) {
                cbuf[i] = ' '
            }
        }
        return n
    }

    override fun read(cb: CharBuffer): Int {
        val arr = CharArray(cb.remaining())
        val n = read(arr, 0, arr.size)
        if (n > 0) cb.put(arr, 0, n)
        return n
    }

    override fun close() = delegate.close()
}
