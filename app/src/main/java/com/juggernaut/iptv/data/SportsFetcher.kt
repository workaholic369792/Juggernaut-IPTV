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
    val startMs: Long,
    val broadcasts: List<String> = emptyList()
)

object SportsFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val KEY = "123"
    private const val UFC_ID = "4443"
    private const val PFL_ID = "5430"

    data class WeekRange(val header: String, val espnParam: String)

    private fun todayStart(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun getWeekRange(weekOffset: Int): WeekRange {
        val off = if (weekOffset < 0) 0 else weekOffset
        val f = SimpleDateFormat("MM/dd/yyyy", Locale.US)
        val p = SimpleDateFormat("yyyyMMdd", Locale.US)

        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (off > 0) {
                add(Calendar.DAY_OF_YEAR, off * 7)
                val dow = get(Calendar.DAY_OF_WEEK)
                add(Calendar.DAY_OF_YEAR, if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow)
            }
        }
        val endCal = (startCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, 6)
        }
        return WeekRange(
            "${f.format(startCal.time)} – ${f.format(endCal.time)}",
            "${p.format(startCal.time)}-${p.format(endCal.time)}"
        )
    }

    suspend fun fetch(league: String, weekOffset: Int): List<SportsEvent> = withContext(Dispatchers.IO) {
        val off = if (weekOffset < 0) 0 else weekOffset
        val range = getWeekRange(off)
        val key = league.uppercase()

        val raw = when (key) {
            "NFL" -> fetchEspnWeek("football/nfl", range.espnParam, "NFL")
                .ifEmpty { fetchEspnCurrent("football/nfl", "NFL") }
                .ifEmpty { fallbackGeneric("NFL", listOf("NFL Sunday Slate", "NFL Primetime Matchup", "NFL Divisional Showcase"), listOf("CBS", "FOX", "NBC", "ESPN")) }
            "NBA" -> fetchEspnWeek("basketball/nba", range.espnParam, "NBA")
                .ifEmpty { fetchEspnCurrent("basketball/nba", "NBA") }
                .ifEmpty { fallbackBasketball("NBA") }
            "WNBA" -> fetchEspnWeek("basketball/wnba", range.espnParam, "WNBA")
                .ifEmpty { fetchEspnCurrent("basketball/wnba", "WNBA") }
                .ifEmpty { fallbackBasketball("WNBA") }
            "NASCAR" -> fetchEspnWeek("racing/nascar", range.espnParam, "NASCAR")
                .ifEmpty { fetchEspnCurrent("racing/nascar", "NASCAR") }
                .ifEmpty { fallbackNascar() }
            "UFC" -> fetchMma(UFC_ID, "UFC").ifEmpty { fallbackMma("UFC") }
            "PFL" -> fetchMma(PFL_ID, "PFL")
                .ifEmpty { fetchMma(resolvePflId(), "PFL") }
                .ifEmpty { fallbackMma("PFL") }
            "SOCCER" -> fetchSoccerWeek(range.espnParam)
                .ifEmpty { fetchEspnCurrent("soccer/eng.1", "SOCCER") }
                .ifEmpty { fallbackGeneric("SOCCER", listOf("Premier League Matchday", "La Liga Showcase", "Champions League Fixture"), listOf("ESPN", "USA", "PPV")) }
            "GOLF" -> fetchGolfWeek(range.espnParam)
                .ifEmpty { fetchEspnCurrent("golf/pga", "GOLF") }
                .ifEmpty { fallbackGeneric("GOLF", listOf("PGA Tour: Round 3", "PGA Tour: Final Round", "DP World Tour Event"), listOf("CBS", "NBC", "ESPN")) }
            "TENNIS" -> fetchTennisWeek(range.espnParam)
                .ifEmpty { fetchEspnCurrent("tennis/atp", "TENNIS") }
                .ifEmpty { fallbackGeneric("TENNIS", listOf("ATP Tour Match", "WTA Tour Match", "Grand Slam Exhibition"), listOf("ESPN", "Tennis Channel")) }
            "BOWLING" -> fallbackBowling()
            else -> emptyList()
        }

        val cutoff = todayStart() - TimeUnit.HOURS.toMillis(12)
        raw.filter { it.startMs == 0L || it.startMs >= cutoff || it.timeText.startsWith("LIVE", true) }
            .distinctBy { it.title + it.startMs }
            .sortedBy { it.startMs }
    }

    private fun fetchEspnCurrent(path: String, league: String): List<SportsEvent> {
        val root = fetchJson("https://site.web.api.espn.com/apis/site/v2/sports/$path/scoreboard") ?: return emptyList()
        return parseEspnEvents(root, league)
    }

    private fun fetchEspnWeek(path: String, range: String, league: String): List<SportsEvent> {
        val days = range.split("-")
        if (days.size != 2) return emptyList()
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        val start = Calendar.getInstance().apply { time = df.parse(days[0]) ?: return emptyList() }
        val end = Calendar.getInstance().apply { time = df.parse(days[1]) ?: return emptyList() }
        if (start.after(end)) return emptyList()

        val out = mutableListOf<SportsEvent>()
        while (!start.after(end)) {
            out.addAll(fetchEspnDay(path, df.format(start.time), league))
            start.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }
    }

    private fun fetchEspnDay(path: String, date: String, league: String): List<SportsEvent> {
        val root = fetchJson("https://site.web.api.espn.com/apis/site/v2/sports/$path/scoreboard?dates=$date") ?: return emptyList()
        return parseEspnEvents(root, league)
    }

    private fun parseEspnEvents(root: JSONObject, league: String): List<SportsEvent> {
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

            val broadcasts = buildList {
                val bArr = comp?.optJSONArray("broadcasts")
                if (bArr != null) {
                    for (bi in 0 until bArr.length()) {
                        val names = bArr.optJSONObject(bi)?.optJSONArray("names") ?: continue
                        for (ni in 0 until names.length()) {
                            val n = names.optString(ni).trim()
                            if (n.isNotEmpty()) add(n)
                        }
                    }
                }
            }.distinct()

            if (league == "NASCAR") {
                lc = "NSC"; rc = "CAR"
                score = when (st) {
                    "in" -> "LIVE"
                    "post" -> "FINAL"
                    else -> "RACE"
                }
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
            out.add(
                SportsEvent(
                    league = league,
                    title = name,
                    leftCode = lc,
                    rightCode = rc,
                    dateHeader = if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                    timeText = tt,
                    scoreOrVs = score,
                    startMs = startMs,
                    broadcasts = broadcasts
                )
            )
        }
        return out
    }

    private fun fallbackGeneric(league: String, titles: List<String>, broadcasts: List<String>): List<SportsEvent> {
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val base = todayStart()
        return titles.mapIndexed { idx, t ->
            val ms = base + TimeUnit.DAYS.toMillis(idx.toLong()) + TimeUnit.HOURS.toMillis(15)
            SportsEvent(league, t, league.take(3), "LIVE", dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "VS", ms, broadcasts)
        }
    }

    private fun fallbackBasketball(league: String): List<SportsEvent> {
        val titles = if (league == "NBA") listOf(
            "Lakers vs Celtics", "Warriors vs Suns", "Bucks vs Knicks", "Nuggets vs Mavericks"
        ) else listOf(
            "Aces vs Liberty", "Fever vs Sky", "Sparks vs Storm", "Mercury vs Lynx"
        )
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val base = todayStart()
        val broadcasts = if (league == "NBA") listOf("ESPN", "TNT", "ABC") else listOf("ESPN", "NBA TV")
        return titles.mapIndexed { idx, t ->
            val ms = base + TimeUnit.DAYS.toMillis((idx + 1).toLong()) + TimeUnit.HOURS.toMillis(20)
            val parts = t.split("vs", ignoreCase = true)
            val a = parts.getOrNull(0)?.trim()?.take(3)?.uppercase() ?: "AW"
            val b = parts.getOrNull(1)?.trim()?.take(3)?.uppercase() ?: "HM"
            SportsEvent(league, t, a, b, dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "VS", ms, broadcasts)
        }
    }

    private fun fallbackNascar(): List<SportsEvent> {
        val titles = listOf(
            "NASCAR Cup Series: Daytona 500", "NASCAR Cup Series: Bristol Night Race",
            "NASCAR Cup Series: Charlotte 600", "NASCAR Cup Series: Phoenix Championship"
        )
        return fallbackGeneric("NASCAR", titles, listOf("FOX", "FS1", "NBC"))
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
        val days = range.split("-")
        if (days.size != 2) return emptyList()
        val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        val start = Calendar.getInstance().apply { time = df.parse(days[0]) ?: return emptyList() }
        val end = Calendar.getInstance().apply { time = df.parse(days[1]) ?: return emptyList() }
        if (start.after(end)) return emptyList()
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
                    out.add(
                        SportsEvent(
                            "TENNIS", title, "ATP", "WTA",
                            if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                            if (startMs > 0) timeFmt.format(Date(startMs)) else "", "VS", startMs,
                            listOf("ESPN", "Tennis Channel")
                        )
                    )
                }
            }
            start.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    private fun fallbackBowling(): List<SportsEvent> {
        val titles = listOf("PBA Tour: World Championship", "PBA Players Championship", "PWBA Tour: Major", "World Bowling Championships")
        return fallbackGeneric("BOWLING", titles, listOf("FOX", "FS1", "ESPN"))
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
            out.add(
                SportsEvent(
                    league, title, fighterCode(title, 0), fighterCode(title, 1),
                    if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                    if (startMs > 0) timeFmt.format(Date(startMs)) else "", "VS", startMs,
                    listOf("PPV", "Events", "ESPN")
                )
            )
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
        return fallbackGeneric(league, titles, listOf("PPV", "Events", "ESPN"))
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
