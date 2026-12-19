package com.juggernaut.iptv.data

import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import java.util.Calendar

object GuideData {

    fun normKey(s: String): String = s.lowercase()
        .replace(Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264)\\b"), "")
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
            val candidates = mutableListOf<String>()
            if (item.epgChannelId.isNotBlank()) {
                candidates.add(item.epgChannelId.lowercase())
                candidates.add(normKey(item.epgChannelId))
            }
            if (item.name.isNotBlank()) {
                candidates.add(item.name.lowercase())
                val short = item.name.substringAfter(":").trim()
                if (short.isNotBlank()) {
                    candidates.add(short.lowercase())
                    candidates.add(normKey(short))
                }
                candidates.add(normKey(item.name))
            }
            for (id in candidates) {
                if (id.isBlank()) continue
                val list = epgMap[id]
                    ?: epgMap.entries.firstOrNull { it.key.equals(id, true) }?.value
                if (!list.isNullOrEmpty()) {
                    val overlap = list
                        .filter { it.endTimeMs > dayStartMs && it.startTimeMs < dayEndMs }
                        .map { IptvRepository.GuideProgram(item.id, it.title.ifBlank { "Program" }, it.startTimeMs, it.endTimeMs) }
                        .sortedBy { it.startMs }
                    if (overlap.isNotEmpty()) return overlap
                }
            }
        }
        return buildHardcoded(item, dayStartMs, dayEndMs)
    }

    private fun buildHardcoded(item: MediaItemModel, start: Long, end: Long): List<IptvRepository.GuideProgram> {
        val titles = showPool(item.category, item.name)
        val durations = intArrayOf(120, 180, 90, 150)
        val seed = kotlin.math.abs(item.name.hashCode())
        val out = mutableListOf<IptvRepository.GuideProgram>()
        var cursor = start + ((seed % 30) + 5) * 60_000L
        if (cursor > start) out.add(IptvRepository.GuideProgram(item.id, titles[0], start, cursor))
        var i = 1
        while (cursor < end) {
            val dur = durations[(seed + i) % durations.size]
            val nextEnd = minOf(cursor + dur * 60_000L, end)
            out.add(IptvRepository.GuideProgram(item.id, titles[(seed + i) % titles.size], cursor, nextEnd))
            cursor = nextEnd; i++
        }
        return out
    }

    private fun showPool(cat: String, name: String): List<String> {
        val k = "$cat $name".lowercase()
        return when {
            k.contains("a&e") -> listOf("Live PD", "The First 48", "Intervention", "Court Cam")
            k.contains("abc") || k.contains("20/20") -> listOf("20/20", "Good Morning America", "World News Tonight", "PrimeTime")
            k.contains("accu") -> listOf("AccuWeather Ahead", "Storm Watch Live", "National Forecast")
            k.contains("amc") -> listOf("Uncle Buck", "The Wizard of Oz", "The Walking Dead", "Better Call Saul")
            k.contains("ahc") || k.contains("heroes") -> listOf("I (Almost Got Away)", "American Heroes", "Combat Rescue")
            k.contains("animal") -> listOf("Treehouse Masters", "The Zoo", "Wild Planet")
            k.contains("adult swim") -> listOf("Rick and Morty", "Family Guy", "American Dad")
            k.contains("sport") || k.contains("espn") || k.contains("ufc") ->
                listOf("Live Sports Center", "Game Day Live", "Championship Replay")
            k.contains("news") || k.contains("cnn") || k.contains("msnbc") ->
                listOf("World News Now", "Breaking Headlines", "Top Stories Live")
            k.contains("movie") || k.contains("hbo") || k.contains("tnt") ->
                listOf("Feature Film", "Prime Time Movie", "Action Thriller")
            k.contains("kids") || k.contains("disney") || k.contains("nick") ->
                listOf("Kids Cartoon Block", "Animated Adventures", "Family Fun Show")
            else -> listOf("Live Broadcast", "Prime Time Show", "Daily Highlights", "Evening Special")
        }
    }
}
