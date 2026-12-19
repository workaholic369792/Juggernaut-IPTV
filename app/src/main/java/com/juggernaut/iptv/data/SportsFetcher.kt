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

    private const val TSDB_KEY = "123"
    private const val TSDB_UFC_ID = "4443"
    // PFL is listed on TheSportsDB as "Professional Fighters League"
    // We query by league name to resolve the numeric ID at runtime.
    private const val TSDB_PFL_NAME = "Professional Fighters League"

    data class WeekRange(val header: String, val espnParam: String)

    fun getWeekRange(weekOffset: Int): WeekRange {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, weekOffset * 7)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val diffToMon = if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow
        cal.add(Calendar.DAY_OF_YEAR, diffToMon)

        val mon = cal.clone() as Calendar
        val sun = cal.clone() as Calendar
        sun.add(Calendar.DAY_OF_YEAR, 6)

        val fShort = SimpleDateFormat("d MMM", Locale.US)
        val fYear = SimpleDateFormat("yyyy", Locale.US)
        val fParam = SimpleDateFormat("yyyyMMdd", Locale.US)
        val header = "${fShort.format(mon.time)} – ${fShort.format(sun.time)} ${fYear.format(sun.time)}"
        val param = "${fParam.format(mon.time)}-${fParam.format(sun.time)}"
        return WeekRange(header, param)
    }

    suspend fun fetch(league: String, weekOffset: Int): List<SportsEvent> = withContext(Dispatchers.IO) {
        val range = getWeekRange(weekOffset)
        val list = when (league.uppercase()) {
            "NFL" -> fetchEspn("football/nfl", range.espnParam, "NFL")
            "UFC" -> fetchMmaTsdb(TSDB_UFC_ID, "UFC", weekOffset)
            "PFL" -> fetchMmaTsdb(resolvePflLeagueId(), "PFL", weekOffset)
            else -> emptyList()
        }
        list.sortedBy { it.startMs }
    }

    private fun resolvePflLeagueId(): String {
        val url = "https://www.thesportsdb.com/api/v1/json/$TSDB_KEY/search_all_leagues.php?s=Fighting"
        val root = fetchJson(url) ?: return ""
        val arr = root.optJSONArray("leagues") ?: return ""
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("strLeague", "")
            if (name.equals(TSDB_PFL_NAME, ignoreCase = true)) {
                return o.optString("idLeague", "")
            }
        }
        return ""
    }

    private fun fetchMmaTsdb(leagueId: String, league: String, weekOffset: Int): List<SportsEvent> {
        if (leagueId.isBlank()) return emptyList()
        val url = "https://www.thesportsdb.com/api/v1/json/$TSDB_KEY/eventsnextleague.php?id=$leagueId"
        val root = fetchJson(url) ?: return emptyList()
        val events = root.optJSONArray("events") ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val dayFmt = SimpleDateFormat("EEEE dd/MM/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val inputFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val timeInputFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val title = ev.optString("strEvent", "MMA Event")
            val dateRaw = ev.optString("dateEvent", "")
            val timeRaw = ev.optString("strTime", "")
            val startMs = parseDate(dateRaw, timeRaw, inputFmt, timeInputFmt)
            val leftCode = extractFighterCode(title, 0)
            val rightCode = extractFighterCode(title, 1)
            val dateHeader = if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming"
            val timeText = if (startMs > 0) timeFmt.format(Date(startMs)) else ""
            out.add(
                SportsEvent(
                    league = league,
                    title = title,
                    leftCode = leftCode,
                    rightCode = rightCode,
                    dateHeader = dateHeader,
                    timeText = timeText,
                    scoreOrVs = "VS",
                    startMs = startMs
                )
            )
        }
        return out
    }

    private fun parseDate(dateStr: String, timeStr: String, dateFmt: SimpleDateFormat, timeFmt: SimpleDateFormat): Long {
        if (dateStr.isBlank()) return 0L
        return try {
            val d = dateFmt.parse(dateStr) ?: return 0L
            val t = if (timeStr.isNotBlank()) timeFmt.parse(timeStr) else null
            if (t != null) {
                val cal = Calendar.getInstance().apply {
                    time = d
                    set(Calendar.HOUR_OF_DAY, t.hours)
                    set(Calendar.MINUTE, t.minutes)
                }
                cal.timeInMillis
            } else {
                d.time
            }
        } catch (_: Throwable) {
            0L
        }
    }

    private fun extractFighterCode(title: String, index: Int): String {
        val parts = title.split("vs", "VS", ignoreCase = true)
        if (parts.size > index) {
            val name = parts[index].trim()
            val words = name.split(" ").filter { it.isNotBlank() }
            return words.takeLast(2).joinToString("") { it.take(1) }.uppercase().ifBlank { "MMA" }
        }
        return "MMA"
    }

    // --- ESPN NFL fetcher (unchanged) ---
    private fun fetchJson(url: String): JSONObject? {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", "Juggernaut/3.0").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                if (!body.trimStart().startsWith("{")) return null
                JSONObject(body)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchEspn(sportPath: String, dates: String, league: String): List<SportsEvent> {
        val url = "https://site.api.espn.com/apis/site/v2/sports/$sportPath/scoreboard" +
                if (dates.isNotBlank()) "?dates=$dates" else ""
        val root = fetchJson(url) ?: return emptyList()
        val events = root.optJSONArray("events") ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val isoFmtSec = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val dayFmt = SimpleDateFormat("EEEE dd/MM/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)

        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val name = ev.optString("name", "Game")
            val dateRaw = ev.optString("date", "")
            val startMs = parseIso(dateRaw, isoFmt, isoFmtSec)
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0)
            val competitors = comp?.optJSONArray("competitors")
            var leftCode = "AW"; var rightCode = "HM"; var scoreText = "VS"
            val state = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: "pre"
            val detail = comp?.optJSONObject("status")?.optJSONObject("type")?.optString("shortDetail") ?: ""
            if (competitors != null && competitors.length() >= 2) {
                val c0 = competitors.optJSONObject(0); val c1 = competitors.optJSONObject(1)
                leftCode = c0?.optJSONObject("team")?.optString("abbreviation", "AW").take(3).uppercase()
                rightCode = c1?.optJSONObject("team")?.optString("abbreviation", "HM").take(3).uppercase()
                val s0 = c0?.optString("score", "") ?: ""; val s1 = c1?.optString("score", "") ?: ""
                scoreText = if (s0.isNotBlank() && s1.isNotBlank() && state != "pre") "$s0 : $s1" else "VS"
            }
            val dateHeader = if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming"
            val timeText = when {
                state == "in" && detail.isNotBlank() -> "LIVE • $detail"
                state == "post" && detail.isNotBlank() -> "FINAL • $detail"
                startMs > 0 -> timeFmt.format(Date(startMs))
                else -> ""
            }
            out.add(SportsEvent(league, name, leftCode, rightCode, dateHeader, timeText, scoreText, startMs))
        }
        return out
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
