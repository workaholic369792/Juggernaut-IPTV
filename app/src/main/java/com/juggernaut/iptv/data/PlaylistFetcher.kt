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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

internal object PlaylistFetcher {
    private const val MAX_LIVE = 15000
    private const val MAX_VOD = 2000
    private const val MAX_SERIES = 500
    private const val MAX_EPG_PROGRAMS = 150000
    private const val MAX_PER_CHANNEL = 400

    private val premiumKeywords = listOf(
        "hbo", "cinemax", "showtime", "starz", "epix", "tmc", "the movie channel",
        "movie channel", "premium", "ppv", "24/7", "cinema", "sundance", "mgm+",
        "paramount", "peacock", "amc+", "ifc", "tcm", "turner classic", "syfy",
        "usa network", "fx movie", "freeform", "hallmark movies"
    )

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

    // Ignores M3U playlist URLs pasted into EPG field and resolves real xmltv.php
    fun resolveEpgUrl(config: PortalConfig, detected: String): String {
        val explicit = normalizeUrl(config.epgUrl)
        val looksLikeM3u = explicit.contains("get.php", true) ||
                explicit.contains("type=m3u", true) ||
                explicit.contains("output=ts", true) ||
                explicit.endsWith(".m3u", true) ||
                explicit.endsWith(".m3u8", true)
        if (explicit.isNotBlank() && !looksLikeM3u) return explicit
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
                val name = o.optString("name", "Unknown")
                val cat = o.optString("category_name", "General")
                val u = "${config.serverUrl}/live/${config.username}/${config.password}/${o.optString("stream_id")}.ts"
                list.add(MediaItemModel(i.toString(), name, cat, u, o.optString("stream_icon", ""), ContentType.LIVE, o.optString("epg_channel_id", "")))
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
                        var name = "Unknown"; var cat = "Movies"; var logo = ""
                        var streamId = ""; var ext = "mp4"
                        while (jr.hasNext()) {
                            when (jr.nextName()) {
                                "name" -> name = readStr(jr)
                                "category_name" -> cat = readStr(jr)
                                "stream_icon" -> logo = readStr(jr)
                                "stream_id" -> streamId = readStr(jr)
                                "container_extension" -> ext = readStr(jr).ifBlank { "mp4" }
                                else -> jr.skipValue()
                            }
                        }
                        jr.endObject()
                        if (streamId.isNotBlank()) {
                            val u = "${config.serverUrl}/movie/${config.username}/${config.password}/$streamId.$ext"
                            list.add(MediaItemModel(i.toString(), name, cat, u, logo, ContentType.VOD, ""))
                            i++
                        }
                    }
                    jr.endArray()
                }
                list
            }
        } catch (_: Throwable) {
            emptyList()
        }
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
                        val n = name.lowercase()
                        val combined = "$g $n"
                        val isPremiumLive = premiumKeywords.any { combined.contains(it) }
                        val type = when {
                            l.contains("/series/") -> ContentType.SERIES
                            isPremiumLive -> ContentType.LIVE
                            l.contains("/live/") || l.endsWith(".ts") || l.contains(".m3u8") -> ContentType.LIVE
                            l.contains("/movie/") || l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".avi") -> ContentType.VOD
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

    fun loadEpg(url: String): Pair<Map<String, IptvRepository.EpgList>?, String> {
        return try {
            client.newCall(req(url)).execute().use { resp ->
                if (!resp.isSuccessful) return null to "EPG error: HTTP ${resp.code}"
                val stream = resp.body?.byteStream() ?: return null to "EPG empty stream"
                val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                val peek = reader.readLine() ?: return null to "EPG empty"
                if (peek.trimStart().startsWith("#EXTM3U", ignoreCase = true)) {
                    return null to "EPG URL returns M3U playlist — built-in guide active"
                }
                val parser = XmlPullParserFactory.newInstance().newPullParser()
                parser.setInput(SanitizingReader(SequenceReader(peek, reader)))
                val map = HashMap<String, IptvRepository.EpgList>()
                val aliases = HashMap<String, MutableList<String>>()
                val f1 = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
                val f2 = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
                val f3 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                val now = System.currentTimeMillis()
                val minTime = now - 36 * 3600_000L
                val maxTime = now + 60 * 3600_000L
                var ev = parser.eventType
                var curChId = ""; var curProgCh = ""; var st = 0L; var en = 0L
                var title = ""; var inChannel = false; var total = 0
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) {
                        when (parser.name) {
                            "channel" -> {
                                curChId = parser.getAttributeValue(null, "id")?.lowercase() ?: ""
                                inChannel = true
                            }
                            "display-name" -> if (inChannel && curChId.isNotBlank()) {
                                val dn = runCatching { parser.nextText() }.getOrDefault("")
                                val norm = normKey(dn)
                                if (norm.isNotBlank()) aliases.getOrPut(curChId) { mutableListOf() }.add(norm)
                            }
                            "programme" -> {
                                curProgCh = parser.getAttributeValue(null, "channel")?.lowercase() ?: ""
                                st = parseTime(parser.getAttributeValue(null, "start") ?: "", f1, f2, f3)
                                en = parseTime(parser.getAttributeValue(null, "stop") ?: "", f1, f2, f3)
                                title = ""
                            }
                            "title" -> title = runCatching { parser.nextText() }.getOrDefault("")
                        }
                    } else if (ev == XmlPullParser.END_TAG) {
                        if (parser.name == "channel") {
                            inChannel = false
                        } else if (parser.name == "programme") {
                            if (curProgCh.isNotBlank() && title.isNotBlank() && total < MAX_EPG_PROGRAMS) {
                                val inWindow = (st == 0L || en == 0L) || (en > minTime && st < maxTime)
                                if (inWindow) {
                                    val list = map.getOrPut(curProgCh) { IptvRepository.EpgList() }
                                    if (list.size < MAX_PER_CHANNEL) {
                                        list.add(EpgProgram(curProgCh, title.trim(), "", st, en))
                                        total++
                                    }
                                }
                            }
                            curProgCh = ""; title = ""
                        }
                    }
                    ev = parser.next()
                }
                if (map.isEmpty()) return null to "EPG 0 programs"
                for ((id, list) in aliases) {
                    val progList = map[id] ?: continue
                    for (al in list) {
                        if (!map.containsKey(al)) map[al] = progList
                    }
                }
                map to "EPG updated: $total programs"
            }
        } catch (t: Throwable) {
            null to "EPG error: ${t.message ?: "failed"}"
        }
    }

    private fun normKey(s: String): String = s.lowercase()
        .replace(Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264)\\b"), "")
        .replace(Regex("[^a-z0-9]"), "")

    private fun parseTime(raw: String, vararg f: SimpleDateFormat): Long {
        for (fmt in f) { val t = runCatching { fmt.parse(raw)?.time }.getOrNull(); if (t != null) return t }
        return 0L
    }

    private class SequenceReader(private val firstLine: String, private val reader: BufferedReader) : java.io.Reader() {
        private var pos = 0
        private var firstConsumed = false
        override fun read(cbuf: CharArray, off: Int, len: Int): Int {
            if (!firstConsumed) {
                val s = firstLine + "\n"
                val toCopy = minOf(len, s.length - pos)
                s.toCharArray(pos, pos + toCopy).copyInto(cbuf, off)
                pos += toCopy
                if (pos >= s.length) firstConsumed = true
                return toCopy
            }
            return reader.read(cbuf, off, len)
        }
        override fun close() { reader.close() }
    }
}
