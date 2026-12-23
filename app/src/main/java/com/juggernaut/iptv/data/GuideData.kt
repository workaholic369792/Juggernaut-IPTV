package com.juggernaut.iptv.data

import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import java.util.Calendar

object GuideData {

    fun normKey(s: String): String = s.lowercase()
        .replace(Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264)\\b"), "")
        .replace(Regex("\\b(east|west|central|mountain|pacific)\\b"), "")
        .replace(Regex("[^a-z0-9]"), "")

    fun getDayBounds(dayOffset: Int): Pair<Long, Long> {
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, dayOffset)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        return start to start + 24 * 60 * 60 * 1000L
    }

    fun getNowAndNext(
        channelId: String, category: String, channelName: String,
        epgMap: Map<String, IptvRepository.EpgList>
    ): Pair<String, String> {
        val now = System.currentTimeMillis()
        val (dayStart, dayEnd) = getDayBounds(0)
        val fake = MediaItemModel("", channelName, category, "", "", ContentType.LIVE, channelId)
        val programs = getPrograms(fake, dayStart, dayEnd, epgMap)
        val idx = programs.indexOfFirst { now in it.startMs..it.endMs }
        if (idx != -1) {
            val current = programs[idx].title
            val next = programs.getOrNull(idx + 1)?.title?.let { "Next: $it" } ?: ""
            return current to next
        }
        return "Live Broadcast" to ""
    }

    fun getPrograms(
        item: MediaItemModel, dayStartMs: Long, dayEndMs: Long,
        epgMap: Map<String, IptvRepository.EpgList>
    ): List<IptvRepository.GuideProgram> {
        if (epgMap.isNotEmpty()) {
            val rawName = item.name
            val short = rawName.substringAfter(":").trim()
            val cleaned = rawName
                .replace(Regex("(?i)^[a-z]{2,3}\\s*\\|\\s*"), "")
                .replace(Regex("(?i)\\s*\\|\\s*.*$"), "")
                .trim()

            val candidates = mutableListOf<String>()
            if (item.epgChannelId.isNotBlank()) {
                candidates.add(item.epgChannelId.lowercase())
                candidates.add(normKey(item.epgChannelId))
                // EPGTalk often uses "name.us" IDs
                candidates.add(item.epgChannelId.lowercase() + ".us")
            }
            if (rawName.isNotBlank()) {
                candidates.add(rawName.lowercase())
                candidates.add(normKey(rawName))
            }
            if (short.isNotBlank()) {
                candidates.add(short.lowercase())
                candidates.add(normKey(short))
                candidates.add(short.lowercase() + ".us")
            }
            if (cleaned.isNotBlank() && cleaned != rawName) {
                candidates.add(cleaned.lowercase())
                candidates.add(normKey(cleaned))
                candidates.add(cleaned.lowercase() + ".us")
            }

            // Exact lookup loop
            for (id in candidates) {
                if (id.isBlank()) continue
                val list = epgMap[id]
                    ?: epgMap.entries.firstOrNull { it.key.equals(id, true) }?.value
                if (!list.isNullOrEmpty()) {
                    val overlap = list
                        .filter {
                            it.endTimeMs > dayStartMs &&
                            it.startTimeMs < dayEndMs &&
                            it.title.isNotBlank()
                        }
                        .map { IptvRepository.GuideProgram(item.id, it.title.trim(), it.startTimeMs, it.endTimeMs) }
                        .sortedBy { it.startMs }
                    if (overlap.isNotEmpty()) return overlap
                }
            }

            // Fuzzy: if candidate normKey is contained within any epgMap key
            val normCandidates = candidates.map { normKey(it) }.filter { it.length >= 3 }.distinct()
            for (nc in normCandidates) {
                val hit = epgMap.entries.firstOrNull { (k, _) ->
                    val nk = normKey(k)
                    nk == nc || nk.contains(nc) || nc.contains(nk)
                }?.value
                if (!hit.isNullOrEmpty()) {
                    val overlap = hit
                        .filter {
                            it.endTimeMs > dayStartMs &&
                            it.startTimeMs < dayEndMs &&
                            it.title.isNotBlank()
                        }
                        .map { IptvRepository.GuideProgram(item.id, it.title.trim(), it.startTimeMs, it.endTimeMs) }
                        .sortedBy { it.startMs }
                    if (overlap.isNotEmpty()) return overlap
                }
            }
        }
        return buildHardcoded(item, dayStartMs, dayEndMs)
    }

    private fun buildHardcoded(item: MediaItemModel, start: Long, end: Long): List<IptvRepository.GuideProgram> {
        val titles = showPool(item.category, item.name)
        val durations = when {
            titles.any { it.contains("Movie", true) || it.contains("Film", true) } -> intArrayOf(120, 135, 110, 150)
            titles.any { it.contains("News", true) || it.contains("Weather", true) } -> intArrayOf(30, 60, 45, 60)
            else -> intArrayOf(60, 90, 60, 30, 120)
        }
        val seed = kotlin.math.abs(item.name.hashCode())
        val out = mutableListOf<IptvRepository.GuideProgram>()
        val cal = Calendar.getInstance().apply {
            timeInMillis = start
            set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        var cursor = cal.timeInMillis + ((seed % 2) * 30 * 60_000L)
        if (cursor > start) out.add(IptvRepository.GuideProgram(item.id, titles[0], start, cursor))
        var i = 1
        while (cursor < end) {
            val dur = durations[(seed + i) % durations.size]
            val nextEnd = minOf(cursor + dur * 60_000L, end)
            out.add(IptvRepository.GuideProgram(item.id, titles[(seed + i) % titles.size], cursor, nextEnd))
            cursor = nextEnd
            i++
        }
        return out
    }

    private fun showPool(cat: String, name: String): List<String> {
        val k = "$cat $name".lowercase()
        return when {
            k.contains("adult swim") -> listOf("Family Guy", "American Dad", "Rick and Morty", "Robot Chicken", "Aqua Teen Hunger Force")
            k.contains("akc") -> listOf("AKC National Championship", "Breed Spotlight", "Dog Show Classics", "AKC Meet the Breeds")
            k.contains("all reality") -> listOf("Reality Marathon", "Reality Stars", "Catch Up", "Best of Reality", "Reality Special")
            k.contains("xmas") || k.contains("christmas") || k.contains("holiday") ->
                listOf("NORAD Tracks Santa", "Christmas Movie Marathon", "Holiday Classics", "Festive Music Special")
            k.contains("a&e") -> listOf("Live PD", "The First 48", "Intervention", "Court Cam", "Neighborhood Wars")
            k.contains("20/20") || k.contains("abc") -> listOf("20/20", "Good Morning America", "World News Tonight", "PrimeTime")
            k.contains("accn") || k.contains("sec network") -> listOf("SEC Now", "College Football Live", "SEC Rewind", "Finebaum")
            k.contains("accu") -> listOf("AccuWeather Ahead", "Storm Watch Live", "National Forecast", "Severe Weather Update")
            k.contains("amc+") || k.contains("amc plus") -> listOf("The Walking Dead", "Better Call Saul", "Dark Winds")
            k.contains("amc") -> listOf("Uncle Buck", "The Wizard of Oz", "The Walking Dead", "Better Call Saul")
            k.contains("ahc") || k.contains("american heroes") -> listOf("I (Almost Got Away)", "American Heroes", "Combat Rescue")
            k.contains("animal") -> listOf("Treehouse Masters", "The Zoo", "Pit Bulls & Parolees", "Wild Planet")
            k.contains("hbo") -> listOf("House of the Dragon", "The Last of Us", "Succession", "True Detective")
            k.contains("cinemax") -> listOf("Warrior", "Banshee", "Strike Back", "Cinemax Action Movie")
            k.contains("showtime") -> listOf("Yellowjackets", "Dexter", "Billions", "Homeland")
            k.contains("starz") -> listOf("Outlander", "Power Book II: Ghost", "BMF", "P-Valley")
            k.contains("espn") || k.contains("sport") || k.contains("nfl") || k.contains("nba") ->
                listOf("SportsCenter", "NFL Live", "NBA Today", "Get Up", "First Take")
            k.contains("news") || k.contains("cnn") || k.contains("msnbc") || k.contains("fox news") ->
                listOf("World News Now", "Breaking Headlines", "Top Stories Live", "Evening News Desk")
            k.contains("disney") || k.contains("nick") || k.contains("kids") || k.contains("cartoon") ->
                listOf("Kids Cartoon Block", "Animated Adventures", "Family Fun Show", "Story Time")
            k.contains("movie") || k.contains("cinema") || k.contains("premium") || k.contains("ppv") ->
                listOf("Feature Film", "Prime Time Movie", "Action Thriller", "Classic Cinema")
            else -> listOf("Special Presentation", "Feature Presentation", "Local Programming", "Evening Show", "Late Night")
        }
    }
}
