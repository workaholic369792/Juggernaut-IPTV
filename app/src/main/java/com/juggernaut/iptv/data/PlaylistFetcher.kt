package com.juggernaut.iptv.data

import android.net.Uri
import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.EpgProgram
import com.juggernaut.iptv.model.MediaItemModel
import com.juggernaut.iptv.model.PortalConfig
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

internal object PlaylistFetcher {
    private const val MAX_LIVE = 15000
    private const val MAX_VOD = 8000
    private const val MAX_SERIES = 3000
    private const val MAX_EPG_CHARS = 4_000_000

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .protocols(listOf(Protocol.HTTP_1_1))
        .build()

    private fun baseReq(url: String): Request =
        Request.Builder()
            .url(url)
            .header("User-Agent", "IPTVSmarters/1.0")
            .header("Accept", "*/*")
            .header("Connection", "close")
            .build()

    fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        if (t.isBlank()) return ""
        return if (t.contains("://")) t else "http://$t"
    }

    fun resolveEpgUrl(config: PortalConfig, detected: String): String {
        val explicit = normalizeUrl(config.epgUrl)
        if (explicit.isNotBlank()) return explicit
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
            if (!u.isNullOrBlank() && !p.isNullOrBlank()) return "$base/xmltv.php?username=$u&password=$p"
        }
        return ""
    }

    fun fetchXtream(config: PortalConfig, url: String, type: ContentType): List<MediaItemModel> {
        client.newCall(baseReq(url)).execute().use { resp ->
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
                val u = when (type) {
                    ContentType.LIVE -> "${config.serverUrl}/live/${config.username}/${config.password}/${o.optString("stream_id")}.ts"
                    ContentType.VOD -> "${config.serverUrl}/movie/${config.username}/${config.password}/${o.optString("stream_id")}.${o.optString("container_extension", "mp4")}"
                    else -> "${config.serverUrl}/series/${config.username}/${config.password}/${o.optString("series_id")}.mp4"
                }
                list.add(MediaItemModel(i.toString(), name, cat, u, o.optString("stream_icon", ""), type, o.optString("epg_channel_id", "")))
            }
            return list
        }
    }

    fun fetchM3uStream(url: String): List<MediaItemModel> {
        client.newCall(baseReq(url)).execute().use { resp ->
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
                        val type = when {
                            l.contains("/movie/") || l.endsWith(".mp4") || l.endsWith(".mkv") -> ContentType.VOD
                            l.contains("/series/") -> ContentType.SERIES
                            else -> ContentType.LIVE
                        }
                        if (type == ContentType.LIVE) { if (lc >= MAX_LIVE) continue; lc++ }
                        if (type == ContentType.VOD) { if (vc >= MAX_VOD) continue; vc++ }
                        if (type == ContentType.SERIES) { if (sc >= MAX_SERIES) continue; sc++ }
                        items.add(MediaItemModel(id.toString(), name, group, t, logo, type, epgId)); id++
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

    fun loadEpg(url: String): Map<String, IptvRepository.EpgList>? {
        client.newCall(baseReq(url)).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val stream = resp.body?.byteStream() ?: return null
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    if (sb.length >= MAX_EPG_CHARS) break
                    sb.append(line.replace(Regex("&(?!amp;|lt;|gt;|quot;|apos;|#\\d+;|#x[0-9A-Fa-f]+;)")) { "&amp;" }).append('\n')
                }
            }
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(sb.toString().byteInputStream(Charsets.UTF_8), "UTF-8")
            val map = HashMap<String, IptvRepository.EpgList>()
            val f1 = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
            val f2 = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
            var ev = parser.eventType; var ch = ""; var st = 0L; var en = 0L; var title = ""
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    if (parser.name == "programme") {
                        ch = parser.getAttributeValue(null, "channel") ?: ""
                        st = parseTime(parser.getAttributeValue(null, "start") ?: "", f1, f2)
                        en = parseTime(parser.getAttributeValue(null, "stop") ?: "", f1, f2)
                        title = ""
                    } else if (parser.name == "title") title = runCatching { parser.nextText() }.getOrDefault("")
                } else if (ev == XmlPullParser.END_TAG && parser.name == "programme" && ch.isNotBlank() && title.isNotBlank()) {
                    map.getOrPut(ch) { IptvRepository.EpgList() }.add(EpgProgram(ch, title, "", st, en))
                }
                ev = parser.next()
            }
            return if (map.isNotEmpty()) map else null
        }
    }

    private fun parseTime(raw: String, vararg f: SimpleDateFormat): Long {
        for (fmt in f) { val t = runCatching { fmt.parse(raw)?.time }.getOrNull(); if (t != null) return t }
        return 0L
    }
}
