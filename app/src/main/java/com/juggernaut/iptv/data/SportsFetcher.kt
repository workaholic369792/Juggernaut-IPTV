package com.juggernaut.iptv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class SportsEvent(
    val league: String,
    val title: String,
    val leftCode: String,
    val rightCode: String,
    val dateHeader: String,
    val timeText: String,
    val scoreOrVs: String,
    val startMs: Long
)

object SportsFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val KEY = "123"
    private const val UFC_ID = "4443"

    data class WeekRange(val header: String, val espnParam: String)

    private fun todayStart(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

        fun getWeekRange(weekOffset: Int): WeekRange {
        val off = if (weekOffset < 0) 0 else weekOffset
        val f = SimpleDateFormat("MM/dd/yyyy", Locale.US)
        val p = SimpleDateFormat("yyyyMMdd", Locale.US)

        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (off > 0) {
                add(Calendar.WEEK_OF_YEAR, off)
                val dow = get(Calendar.DAY_OF_WEEK)
                val diffToMon = if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow
                add(Calendar.DAY_OF_YEAR, diffToMon)
            }
        }
        val end = (start.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, 6)
        }
        val h = f.format(start.time) + " - " + f.format(end.time)
        val param = p.format(start.time) + "-" + p.format(end.time)
        return WeekRange(h, param)
    }

        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, off * 7)
        val dow = c.get(Calendar.DAY_OF_WEEK)
        c.add(Calendar.DAY_OF_YEAR, if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow)
        val mon = c.clone() as Calendar
        val sun = c.clone() as Calendar
        sun.add(Calendar.DAY_OF_YEAR, 6)
        val h = f.format(mon.time) + " - " + f.format(sun.time)
        val param = p.format(mon.time) + "-" + p.format(sun.time)
        return WeekRange(h, param)
    }

    suspend fun fetch(league: String, weekOffset: Int): List<SportsEvent> = withContext(Dispatchers.IO) {
        val off = if (weekOffset < 0) 0 else weekOffset
        val range = getWeekRange(off)
        val key = league.uppercase()
        val list = when (key) {
            "NFL" -> espnWeek("football/nfl", range.espnParam, "NFL")
            "NBA" -> espnWeek("basketball/nba", range.espnParam, "NBA")
            "WNBA" -> espnWeek("basketball/wnba", range.espnParam, "WNBA")
            "NASCAR" -> espnWeek("racing/nascar", range.espnParam, "NASCAR")
            "UFC" -> mmaTsdb(UFC_ID, "UFC")
            "PFL" -> espnMmaWeek("mma/pfl", range.espnParam, "PFL")
            "SOCCER" -> espnMulti(listOf("eng.1", "esp.1", "ger.1", "ita.1", "fra.1", "usa.1"), "soccer", "SOCCER", range.espnParam)
            "GOLF" -> espnMulti(listOf("pga", "lpga", "eur"), "golf", "GOLF", range.espnParam)
            "TENNIS" -> tennisWeek(range.espnParam)
            "BOWLING" -> fallback("BOWLING", listOf("PBA World Championship", "PBA Players Championship"))
            else -> emptyList()
        }
        val today = todayStart()
        list.filter { it.startMs >= today || it.timeText.startsWith("LIVE", true) }
            .distinctBy { it.title + it.startMs }
            .sortedBy { it.startMs }
    }

    private fun espnMulti(ids: List<String>, base: String, league: String, range: String): List<SportsEvent> {
        val out = mutableListOf<SportsEvent>()
        for (id in ids) out.addAll(espnWeek(base + "/" + id, range, league))
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    private fun espnWeek(path: String, range: String, league: String): List<SportsEvent> {
        val parts = range.split("-")
        if (parts.size != 2) return emptyList()
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        val st = Calendar.getInstance()
        val en = Calendar.getInstance()
        st.time = df.parse(parts[0]) ?: return emptyList()
        en.time = df.parse(parts[1]) ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        while (!st.after(en)) {
            out.addAll(espnDay(path, df.format(st.time), league))
            st.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }
    }

    private fun espnDay(path: String, date: String, league: String): List<SportsEvent> {
        val root = fetchJson("https://site.web.api.espn.com/apis/site/v2/sports/" + path + "/scoreboard?dates=" + date) ?: return emptyList()
        val arr = root.optJSONArray("events") ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val iso1 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val iso2 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        for (i in 0 until arr.length()) {
            val ev = arr.optJSONObject(i) ?: continue
            val name = ev.optString("name", "Event")
            val startMs = parseIso(ev.optString("date", ""), iso1, iso2)
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0)
            val cs = comp?.optJSONArray("competitors")
            var lc = "AW"
            var rc = "HM"
            var score = "VS"
            val st = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: "pre"
            val det = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("shortDetail") ?: ""
            if (league == "NASCAR") {
                lc = "NSC"
                rc = "CAR"
                score = if (st == "in") "LIVE" else if (st == "post") "FINAL" else "RACE"
            } else if (cs != null && cs.length() >= 2) {
                val c0 = cs.optJSONObject(0)
                val c1 = cs.optJSONObject(1)
                lc = (c0?.optJSONObject("team")?.optString("abbreviation") ?: "AW").take(3).uppercase()
                rc = (c1?.optJSONObject("team")?.optString("abbreviation") ?: "HM").take(3).uppercase()
                val s0 = c0?.optString("score") ?: ""
                val s1 = c1?.optString("score") ?: ""
                if (s0.isNotBlank() && s1.isNotBlank() && st != "pre") score = s0 + " : " + s1
            }
            val dh = if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming"
            val tt = if (st == "in") "LIVE" else if (st == "post") "FINAL" else if (startMs > 0) timeFmt.format(Date(startMs)) else ""
            out.add(SportsEvent(league, name, lc, rc, dh, tt, score, startMs))
        }
        return out
    }

    private fun espnMmaWeek(path: String, range: String, league: String): List<SportsEvent> {
        val parts = range.split("-")
        if (parts.size != 2) return emptyList()
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        val st = Calendar.getInstance()
        val en = Calendar.getInstance()
        st.time = df.parse(parts[0]) ?: return emptyList()
        en.time = df.parse(parts[1]) ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        while (!st.after(en)) {
            out.addAll(espnMmaDay(path, df.format(st.time), league))
            st.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }
    }

    private fun espnMmaDay(path: String, date: String, league: String): List<SportsEvent> {
        val url = "https://site.web.api.espn.com/apis/site/v2/sports/" + path + "/scoreboard?dates=" + date
        val root = fetchJson(url) ?: return emptyList()
        val arr = root.optJSONArray("events") ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val iso1 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val iso2 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        for (i in 0 until arr.length()) {
            val ev = arr.optJSONObject(i) ?: continue
            val evName = ev.optString("name", "MMA Event")
            val evDate = parseIso(ev.optString("date", ""), iso1, iso2)
            val comps = ev.optJSONArray("competitions")
            if (comps == null || comps.length() == 0) {
                val dh = if (evDate > 0) dayFmt.format(Date(evDate)) else "Upcoming"
                val tt = if (evDate > 0) timeFmt.format(Date(evDate)) else ""
                out.add(SportsEvent(league, evName, league.take(2), "VS", dh, tt, "VS", evDate))
            } else {
                for (j in 0 until comps.length()) {
                    val c = comps.optJSONObject(j) ?: continue
                    val startMs = parseIso(c.optString("date", ev.optString("date", "")), iso1, iso2)
                    val ath = c.optJSONArray("competitors")
                    var lc = league.take(2)
                    var rc = "VS"
                    var title = evName
                    if (ath != null && ath.length() >= 2) {
                        val n0 = ath.optJSONObject(0)?.optJSONObject("athlete")?.optString("displayName", "Fighter 1") ?: "Fighter 1"
                        val n1 = ath.optJSONObject(1)?.optJSONObject("athlete")?.optString("displayName", "Fighter 2") ?: "Fighter 2"
                        lc = initials(n0)
                        rc = initials(n1)
                        title = n0 + " vs " + n1
                    }
                    val st = c.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: "pre"
                    val dh = if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming"
                    val tt = if (st == "in") "LIVE" else if (st == "post") "FINAL" else if (startMs > 0) timeFmt.format(Date(startMs)) else ""
                    out.add(SportsEvent(league, title, lc, rc, dh, tt, "VS", startMs))
                }
            }
        }
        return out
    }

    private fun mmaTsdb(id: String, league: String): List<SportsEvent> {
        val root = fetchJson("https://www.thesportsdb.com/api/v1/json/" + KEY + "/eventsnextleague.php?id=" + id) ?: return emptyList()
        val arr = root.optJSONArray("events") ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val dFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        for (i in 0 until arr.length()) {
            val ev = arr.optJSONObject(i) ?: continue
            val title = ev.optString("strEvent", "MMA Event")
            val d = ev.optString("dateEvent", "")
            var ms = 0L
            if (d.isNotBlank()) {
                val dt = runCatching { dFmt.parse(d)?.time }.getOrNull()
                if (dt != null) ms = dt
            }
            val dh = if (ms > 0) dayFmt.format(Date(ms)) else "Upcoming"
            val tt = if (ms > 0) timeFmt.format(Date(ms)) else ""
            out.add(SportsEvent(league, title, "UFC", "VS", dh, tt, "VS", ms))
        }
        return out
    }

    private fun tennisWeek(range: String): List<SportsEvent> {
        val parts = range.split("-")
        if (parts.size != 2) return emptyList()
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        val st = Calendar.getInstance()
        val en = Calendar.getInstance()
        st.time = df.parse(parts[0]) ?: return emptyList()
        en.time = df.parse(parts[1]) ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val iso1 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val iso2 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        while (!st.after(en)) {
            val url = "https://site.web.api.espn.com/apis/site/v2/sports/tennis/all/scoreboard?dates=" + df.format(st.time)
            val root = fetchJson(url)
            val arr = root?.optJSONArray("events")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val ev = arr.optJSONObject(i) ?: continue
                    val ms = parseIso(ev.optString("date", ""), iso1, iso2)
                    val dh = if (ms > 0) dayFmt.format(Date(ms)) else "Upcoming"
                    val tt = if (ms > 0) timeFmt.format(Date(ms)) else ""
                    out.add(SportsEvent("TENNIS", ev.optString("name", "Tennis Match"), "ATP", "WTA", dh, tt, "VS", ms))
                }
            }
            st.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    private fun fallback(league: String, titles: List<String>): List<SportsEvent> {
        val out = mutableListOf<SportsEvent>()
        val cal = Calendar.getInstance()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        for (i in titles.indices) {
            cal.add(Calendar.DAY_OF_YEAR, if (i == 0) 3 else 7)
            cal.set(Calendar.HOUR_OF_DAY, 19)
            cal.set(Calendar.MINUTE, 0)
            val ms = cal.timeInMillis
            out.add(SportsEvent(league, titles[i], league.take(3), "VS", dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "VS", ms))
        }
        return out
    }

    private fun initials(name: String): String {
        val parts = name.trim().split(" ")
        val sb = StringBuilder()
        for (p in parts) if (p.isNotBlank()) sb.append(p[0])
        val s = sb.toString().uppercase()
        return if (s.isBlank()) "MMA" else s.take(3)
    }

    private fun fetchJson(url: String): JSONObject? {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                .build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                val b = r.body?.string() ?: return null
                if (!b.trimStart().startsWith("{")) return null
                return JSONObject(b)
            }
        } catch (e: Throwable) {
            return null
        }
    }

    private fun parseIso(raw: String, vararg fmts: SimpleDateFormat): Long {
        if (raw.isBlank()) return 0L
        val cut = if (raw.length > 19) raw.substring(0, 19) else raw
        for (f in fmts) {
            val t = runCatching { f.parse(cut)?.time }.getOrNull()
            if (t != null) return t
        }
        return 0L
    }
}
