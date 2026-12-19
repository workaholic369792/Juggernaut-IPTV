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

    fun getWeekRange(weekOffset: Int): WeekRange {
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, weekOffset * 7)
            val dow = get(Calendar.DAY_OF_WEEK)
            add(Calendar.DAY_OF_YEAR, if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow)
        }
        val mon = cal.clone() as Calendar; val sun = cal.clone() as Calendar
        sun.add(Calendar.DAY_OF_YEAR, 6)
        val f = SimpleDateFormat("MM/dd/yyyy", Locale.US)
        val p = SimpleDateFormat("yyyyMMdd", Locale.US)
        return WeekRange("${f.format(mon.time)} – ${f.format(sun.time)}", "${p.format(mon.time)}-${p.format(sun.time)}")
    }

    suspend fun fetch(league: String, weekOffset: Int): List<SportsEvent> = withContext(Dispatchers.IO) {
        val range = getWeekRange(weekOffset)
        val list = when (league.uppercase()) {
            "NFL" -> fetchEspnWeek("football/nfl", range.espnParam, "NFL")
            "UFC" -> fetchMma(UFC_ID, "UFC").ifEmpty { fallbackMma("UFC") }
            "PFL" -> fetchMma(PFL_ID, "PFL").ifEmpty { fetchMma(resolvePflId(), "PFL") }.ifEmpty { fallbackMma("PFL") }
            "SOCCER" -> fetchSoccerWeek(range.espnParam)
            "GOLF" -> fetchGolfWeek(range.espnParam)
            "TENNIS" -> fetchTennisWeek(range.espnParam)
            "BOWLING" -> fallbackBowling()
            else -> emptyList()
        }
        list.sortedBy { it.startMs }
    }

    // --- ESPN NFL / Soccer / Golf / Tennis (day-by-day because ranges are rejected) ---
    private fun fetchEspnWeek(path: String, range: String, league: String): List<SportsEvent> {
        val days = range.split("-"); if (days.size != 2) return emptyList()
        val start = Calendar.getInstance().apply { time = SimpleDateFormat("yyyyMMdd", Locale.US).parse(days[0]) ?: return emptyList() }
        val end = Calendar.getInstance().apply { time = SimpleDateFormat("yyyyMMdd", Locale.US).parse(days[1]) ?: return emptyList() }
        val out = mutableListOf<SportsEvent>(); val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        while (!start.after(end)) { out.addAll(fetchEspnDay(path, df.format(start.time), league)); start.add(Calendar.DAY_OF_YEAR, 1) }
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
            val name = ev.optString("name", "Game")
            val startMs = parseIso(ev.optString("date", ""), iso1, iso2)
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0)
            val cs = comp?.optJSONArray("competitors")
            var lc = "AW"; var rc = "HM"; var score = "VS"
            val st = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: "pre"
            val det = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("shortDetail") ?: ""
            if (cs != null && cs.length() >= 2) {
                val c0 = cs.optJSONObject(0); val c1 = cs.optJSONObject(1)
                lc = (c0?.optJSONObject("team")?.optString("abbreviation") ?: "").ifBlank { "AW" }.take(3).uppercase()
                rc = (c1?.optJSONObject("team")?.optString("abbreviation") ?: "").ifBlank { "HM" }.take(3).uppercase()
                val s0 = c0?.optString("score") ?: ""; val s1 = c1?.optString("score") ?: ""
                score = if (s0.isNotBlank() && s1.isNotBlank() && st != "pre") "$s0 : $s1" else "VS"
            }
            out.add(SportsEvent(league, name, lc, rc, if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                when { st == "in" && det.isNotBlank() -> "LIVE • $det"; st == "post" && det.isNotBlank() -> "FINAL • $det"; startMs > 0 -> timeFmt.format(Date(startMs)); else -> "" },
                score, startMs))
        }
        return out
    }

    // --- Soccer (multiple major leagues merged) ---
    private fun fetchSoccerWeek(range: String): List<SportsEvent> {
        val leagues = listOf("eng.1", "esp.1", "ger.1", "ita.1", "fra.1", "uefa.champions", "uefa.europa", "usa.1")
        val out = mutableListOf<SportsEvent>()
        leagues.forEach { out.addAll(fetchEspnWeek("soccer/$it", range, "SOCCER")) }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    // --- Golf (PGA + LPGA + European Tour) ---
    private fun fetchGolfWeek(range: String): List<SportsEvent> {
        val tours = listOf("pga", "lpga", "eur")
        val out = mutableListOf<SportsEvent>()
        tours.forEach { out.addAll(fetchEspnWeek("golf/$it", range, "GOLF")) }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    // --- Tennis (ATP & WTA all) ---
    private fun fetchTennisWeek(range: String): List<SportsEvent> {
        // ESPN tennis uses tennis/all scoreboard; date ranges are not supported, so fetch day-by-day
        val days = range.split("-"); if (days.size != 2) return emptyList()
        val start = Calendar.getInstance().apply { time = SimpleDateFormat("yyyyMMdd", Locale.US).parse(days[0]) ?: return emptyList() }
        val end = Calendar.getInstance().apply { time = SimpleDateFormat("yyyyMMdd", Locale.US).parse(days[1]) ?: return emptyList() }
        val out = mutableListOf<SportsEvent>(); val df = SimpleDateFormat("yyyyMMdd", Locale.US)
        while (!start.after(end)) {
            val d = df.format(start.time)
            val root = fetchJson("https://site.web.api.espn.com/apis/site/v2/sports/tennis/all/scoreboard?dates=$d") ?: continue
            val arr = root.optJSONArray("events") ?: continue
            val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US); val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
            for (i in 0 until arr.length()) {
                val ev = arr.optJSONObject(i) ?: continue
                val title = ev.optString("name", "Tennis Match")
                val dateRaw = ev.optString("date", "")
                val startMs = parseIso(dateRaw, SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }, SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") })
                out.add(SportsEvent("TENNIS", title, "ATP", "WTA",
                    if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                    if (startMs > 0) timeFmt.format(Date(startMs)) else "", "VS", startMs))
            }
            start.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out.distinctBy { it.title + it.startMs }.sortedBy { it.startMs }
    }

    // --- Bowling fallback (ESPN has no public bowling endpoint) ---
    private fun fallbackBowling(): List<SportsEvent> {
        val titles = listOf("PBA Tour: World Championship", "PBA Players Championship", "PWBA Tour: Major", "World Bowling Championships")
        val out = mutableListOf<SportsEvent>(); val cal = Calendar.getInstance()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US); val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        titles.forEachIndexed { i, t ->
            cal.add(Calendar.DAY_OF_YEAR, if (i == 0) 5 else 10); cal.set(Calendar.HOUR_OF_DAY, 19); cal.set(Calendar.MINUTE, 0)
            val ms = cal.timeInMillis
            out.add(SportsEvent("BOWLING", t, "PBA", "BOWL", dayFmt.format(Date(ms)), timeFmt.format(Date(ms)), "VS", ms))
        }
        return out
    }

    // --- Helpers ---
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

    private fun parseIso(raw: String, vararg fmts: SimpleDateFormat): Long {
        if (raw.isBlank()) return 0L
        for (f in fmts) { val t = runCatching { f.parse(raw.take(19))?.time }.getOrNull(); if (t != null) return t }
        return 0L
    }

    // ... keep fetchMma, resolvePflId, parseDate, fighterCode from previous version ...
}
