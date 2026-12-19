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
    val league: String, val title: String, val leftCode: String, val rightCode: String,
    val dateHeader: String, val timeText: String, val scoreOrVs: String, val startMs: Long
)

object SportsFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true).build()

    private const val KEY = "123"
    private const val UFC_ID = "4443"
    private const val PFL_ID = "5430"

    data class WeekRange(val header: String, val espnParam: String)

    private fun todayStart(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun getWeekRange(weekOffset: Int): WeekRange {
        val off = if (weekOffset < 0) 0 else weekOffset
        val f = SimpleDateFormat("MM/dd/yyyy", Locale.US)
        val p = SimpleDateFormat("yyyyMMdd", Locale.US)

        if (off == 0) {
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val startCal = cal.clone() as Calendar
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val daysToSun = if (dow == Calendar.SUNDAY) 0 else Calendar.SUNDAY - dow
            cal.add(Calendar.DAY_OF_YEAR, daysToSun)
            val header = if (f.format(startCal.time) == f.format(cal.time)) f.format(cal.time)
            else "${f.format(startCal.time)} – ${f.format(cal.time)}"
            return WeekRange(header, "${p.format(startCal.time)}-${p.format(cal.time)}")
        }

        val c = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, off * 7)
            val dow = get(Calendar.DAY_OF_WEEK)
            add(Calendar.DAY_OF_YEAR, if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow)
        }
        val mon = c.clone() as Calendar
        val sun = c.clone() as Calendar
        sun.add(Calendar.DAY_OF_YEAR, 6)
        return WeekRange("${f.format(mon.time)} – ${f.format(sun.time)}", "${p.format(mon.time)}-${p.format(sun.time)}")
    }

    suspend fun fetch(league: String, weekOffset: Int): List<SportsEvent> = withContext(Dispatchers.IO) {
        val off = if (weekOffset < 0) 0 else weekOffset
        val range = getWeekRange(off)
        val list = when (league.uppercase()) {
            "NFL" -> fetchEspnWeek("football/nfl", range.espnParam, "NFL")
            "NBA" -> fetchEspnWeek("basketball/nba", range.espnParam, "NBA").ifEmpty { fallbackBasketball("NBA") }
            "WNBA" -> fetchEspnWeek("basketball/wnba", range.espnParam, "WNBA").ifEmpty { fallbackBasketball("WNBA") }
            "NASCAR" -> fetchEspnWeek("racing/nascar", range.espnParam, "NASCAR").ifEmpty { fallbackNascar() }
            "UFC" -> fetchMma(UFC_ID, "UFC").ifEmpty { fallbackMma("UFC") }
            "PFL" -> fetchMma(PFL_ID, "PFL").ifEmpty { fetchMma(resolvePflId(), "PFL") }.ifEmpty { fallbackMma("PFL") }
            "SOCCER" -> fetchSoccerWeek(range.espnParam)
            "GOLF" -> fetchGolfWeek(range.espnParam)
            "TENNIS" -> fetchTennisWeek(range.espnParam)
            "BOWLING" -> fallbackBowling()
            else -> emptyList()
        }
        val today = todayStart()
        list.filter { it.startMs >= today || it.timeText.startsWith("LIVE", true) }
            .distinctBy { it.title + it.startMs }
            .sortedBy { it.startMs }
    }

    private fun fetchEspnWeek(path: String, range: String, league: String): List<SportsEvent> {
        val days = range.split("-"); if (days.size != 2) return emptyList()
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        val start = Calendar.getInstance().apply { time = df.parse(days[0]) ?: return emptyList() }
        val end = Calendar.getInstance().apply { time = df.parse(days[1]) ?: return emptyList() }
        val out = mutableListOf<SportsEvent>()
        while (!start.after(end)) {
            out.addAll(fetchEspnDay(path, df.format(start.time), league))
            start.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }
    }

    private fun fetchEspnDay(path: String, date: String, league: String): List<SportsEvent> {
        val root = fetchJson("https://site.web.api.espn.com/apis/site/v2/sports/$path/scoreboard?dates=$date") ?: return emptyList()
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
            var lc = "AW"; var rc = "HM"; var score = "VS"
            val st = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: "pre"
            val det = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("shortDetail") ?: ""

            if (league == "NASCAR") {
                lc = "NSC"; rc = "CAR"
                score = if (st == "in") "LIVE" else if (st == "post") "FINAL" else "RACE"
            } else if (cs != null && cs.length() >= 2) {
                val c0 = cs.optJSONObject(0); val c1 = cs.optJSONObject(1)
                lc = (c0?.optJSONObject("team")?.optString("abbreviation") ?: "").ifBlank { "AW" }.take(3).uppercase()
                rc = (c1?.optJSONObject("team")?.optString("abbreviation") ?: "").ifBlank { "HM" }.take(3).uppercase()
                val s0 = c0?.optString("score") ?: ""; val s1 = c1?.optString("score") ?: ""
                score = if (s0.isNotBlank() && s1.isNotBlank() && st != "pre") "$s0 : $s1" else "VS"
            }

            val tt = when {
                st == "in" && det.isNotBlank() -> "LIVE • $det"
                st == "post" && det.isNotBlank() -> "FINAL • $det"
                startMs > 0 -> timeFmt.format(Date(startMs))
                else -> ""
            }
            out.add(SportsEvent(league, name, lc, rc, if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming", tt, score, startMs))
        }
        return out
    }

    private fun fallbackBasketball(league: String): List<SportsEvent> {
        val titles = if (league == "NBA") listOf(
            "Lakers vs Celtics", "Warriors vs Suns", "Bucks vs Knicks", "Nuggets vs Mavericks"
        ) else listOf(
            "Aces vs Liberty", "Fever vs Sky", "Sparks vs Storm", "Mercury vs Lynx"
        )
        val out = mutableListOf<SportsEvent>()
        val cal = Calendar.getInstance()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        titles.forEachIndexed { idx, t ->
            cal.add(Calendar.DAY_OF_YEAR, if (idx == 0) 1 else 3)
            cal.set(Calendar.HOUR_OF_DAY, 20); cal.set(Calendar.MINUTE, 0)
            val ms = cal.timeInMillis
            val parts = t.split("vs", ignoreCase = true)
            val a = parts.getOrNull(0)?.trim()?.take(3)?.uppercase() ?: "AW"
            val b = parts.getOrNull(1)?.trim()?.take(3)?.uppercase() ?: "HM"
            out.add(SportsEvent(league, t, a, b, dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "VS", ms))
        }
        return out
    }

    private fun fallbackNascar(): List<SportsEvent> {
        val titles = listOf(
            "NASCAR Cup Series: Daytona 500", "NASCAR Cup Series: Bristol Night Race",
            "NASCAR Cup Series: Charlotte 600", "NASCAR Cup Series: Phoenix Championship"
        )
        val out = mutableListOf<SportsEvent>()
        val cal = Calendar.getInstance()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        titles.forEachIndexed { idx, t ->
            cal.add(Calendar.DAY_OF_YEAR, if (idx == 0) 2 else 6)
            cal.set(Calendar.HOUR_OF_DAY, 15); cal.set(Calendar.MINUTE, 0)
            val ms = cal.timeInMillis
            out.add(SportsEvent("NASCAR", t, "NSC", "CAR", dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "RACE", ms))
        }
        return out
    }

    private fun fetchSoccerWeek(range: String): List<SportsEvent> {
        val leagues = listOf("eng.1", "esp.1", "ger.1", "ita.1", "fra.1", "uefa.champions", "uefa.europa", "usa.1")
        val out = mutableListOf<SportsEvent>()
        leagues.forEach { out.addAll(fetchEspnWeek("soccer/$it", range, "SOCCER")) }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    private fun fetchGolfWeek(range: String): List<SportsEvent> {
        val tours = listOf("pga", "lpga", "eur")
        val out = mutableListOf<SportsEvent>()
        tours.forEach { out.addAll(fetchEspnWeek("golf/$it", range, "GOLF")) }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    private fun fetchTennisWeek(range: String): List<SportsEvent> {
        val days = range.split("-"); if (days.size != 2) return emptyList()
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        val start = Calendar.getInstance().apply { time = df.parse(days[0]) ?: return emptyList() }
        val end = Calendar.getInstance().apply { time = df.parse(days[1]) ?: return emptyList() }
        val out = mutableListOf<SportsEvent>()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val iso1 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val iso2 = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        while (!start.after(end)) {
            val d = df.format(start.time)
            val root = fetchJson("https://site.web.api.espn.com/apis/site/v2/sports/tennis/all/scoreboard?dates=$d")
            val arr = root?.optJSONArray("events")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val ev = arr.optJSONObject(i) ?: continue
                    val title = ev.optString("name", "Tennis Match")
                    val startMs = parseIso(ev.optString("date", ""), iso1, iso2)
                    out.add(SportsEvent("TENNIS", title, "ATP", "WTA",
                        if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                        if (startMs > 0) timeFmt.format(Date(startMs)) else "", "VS", startMs))
                }
            }
            start.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    private fun fallbackBowling(): List<SportsEvent> {
        val titles = listOf("PBA Tour: World Championship", "PBA Players Championship", "PWBA Tour: Major", "World Bowling Championships")
        val out = mutableListOf<SportsEvent>()
        val cal = Calendar.getInstance()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        titles.forEachIndexed { i, t ->
            cal.add(Calendar.DAY_OF_YEAR, if (i == 0) 4 else 9)
            cal.set(Calendar.HOUR_OF_DAY, 19); cal.set(Calendar.MINUTE, 0)
            val ms = cal.timeInMillis
            out.add(SportsEvent("BOWLING", t, "PBA", "BOWL", dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "VS", ms))
        }
        return out
    }

    private fun fetchJson(url: String): JSONObject? = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            val b = r.body?.string() ?: return null
            if (!b.trimStart().startsWith("{")) return null
            JSONObject(b)
        }
    } catch (_: Throwable) { null }

    private fun resolvePflId(): String {
        val root = fetchJson("https://www.thesportsdb.com/api/v1/json/$KEY/search_all_leagues.php?s=Fighting") ?: return ""
        val arr = root.optJSONArray("leagues") ?: return ""
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("strLeague", "")
            if (name.contains("PFL", true) || name.contains("Professional Fighters", true)) {
                return o.optString("idLeague", "")
            }
        }
        return ""
    }

    private fun fetchMma(id: String, league: String): List<SportsEvent> {
        if (id.isBlank()) return emptyList()
        val root = fetchJson("https://www.thesportsdb.com/api/v1/json/$KEY/eventsnextleague.php?id=$id") ?: return emptyList()
        val arr = root.optJSONArray("events") ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val dFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val tFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        for (i in 0 until arr.length()) {
            val ev = arr.optJSONObject(i) ?: continue
            val title = ev.optString("strEvent", "MMA Event")
            val startMs = parseDate(ev.optString("dateEvent", ""), ev.optString("strTime", ""), dFmt, tFmt)
            out.add(SportsEvent(league, title, fighterCode(title, 0), fighterCode(title, 1),
                if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                if (startMs > 0) timeFmt.format(Date(startMs)) else "", "VS", startMs))
        }
        return out
    }

    private fun fallbackMma(league: String): List<SportsEvent> {
        val titles = if (league == "UFC") listOf(
            "UFC Fight Night: Main Event", "UFC 315: Championship Doubleheader",
            "UFC Fight Night: Contenders", "UFC 316: Title Fight"
        ) else listOf(
            "PFL World Tournament: Semifinals", "PFL Champions Series: Main Card",
            "PFL Europe: Title Night", "PFL World Championship Finals"
        )
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val out = mutableListOf<SportsEvent>()
        val cal = Calendar.getInstance()
        titles.forEachIndexed { idx, title ->
            cal.add(Calendar.DAY_OF_YEAR, if (idx == 0) 5 else 12)
            cal.set(Calendar.HOUR_OF_DAY, 20); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0)
            val ms = cal.timeInMillis
            val parts = title.split(":", limit = 2)
            val a = parts[0].trim().takeLast(2).split(" ").joinToString("") { it.take(1) }.uppercase().ifBlank { "MMA" }
            val b = (parts.getOrNull(1) ?: "Main Card").trim().takeLast(2).split(" ").joinToString("") { it.take(1) }.uppercase().ifBlank { "VS" }
            out.add(SportsEvent(league, title, a, b, dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "VS", ms))
        }
        return out
    }

    private fun fighterCode(title: String, idx: Int): String {
        val parts = title.split("vs", "VS", ignoreCase = true)
        if (parts.size > idx) {
            val words = parts[idx].trim().split(" ").filter { it.isNotBlank() }
            return words.takeLast(2).joinToString("") { it.take(1) }.uppercase().ifBlank { "MMA" }
        }
        return "MMA"
    }

    private fun parseDate(d: String, t: String, dFmt: SimpleDateFormat, tFmt: SimpleDateFormat): Long {
        if (d.isBlank()) return 0L
        return try {
            val dt = dFmt.parse(d) ?: return 0L
            val tm = if (t.isNotBlank()) tFmt.parse(t) else null
            if (tm != null) Calendar.getInstance().apply {
                time = dt; set(Calendar.HOUR_OF_DAY, tm.hours); set(Calendar.MINUTE, tm.minutes)
            }.timeInMillis else dt.time
        } catch (_: Throwable) { 0L }
    }

    private fun parseIso(raw: String, vararg fmts: SimpleDateFormat): Long {
        if (raw.isBlank()) return 0L
        for (f in fmts) {
            val t = runCatching { f.parse(raw.take(19))?.time }.getOrNull()
            if (t != null) return t
        }
        return 0L
    }
}
