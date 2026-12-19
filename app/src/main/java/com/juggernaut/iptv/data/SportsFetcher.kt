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
            else -> emptyList()
        }
        list.sortedBy { it.startMs }
    }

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
            val det = comp
