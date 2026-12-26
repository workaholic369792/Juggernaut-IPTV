package com.juggernaut.iptv.data

import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import java.util.Calendar

object GuideData {

    fun normKey(s: String): String = s.lowercase()
        .replace(Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264)\\b"), "")
        .replace(Regex("\\b(east|west|central|mountain|pacific)\\b"), "")
        .replace(Regex("(?i)^[a-z]{2,3}\\s*\\|\\s*"), "")
        .replace(Regex("(?i)\\s*\\|\\s*.*$"), "")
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
        return "No information" to ""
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

            // Exact lookup
            for (id in candidates) {
                if (id.isBlank()) continue
                val list = epgMap[id]
                    ?: epgMap.entries.firstOrNull { it.key.equals(id, true) }?.value
                if (!list.isNullOrEmpty()) {
                    val overlap = list
                        .filter { it.endTimeMs > dayStartMs && it.startTimeMs < dayEndMs && it.title.isNotBlank() }
                        .map { IptvRepository.GuideProgram(item.id, it.title.trim(), it.startTimeMs, it.endTimeMs) }
                        .sortedBy { it.startMs }
                    if (overlap.isNotEmpty()) return overlap
                }
            }

            // Fuzzy lookup by normalized key
            val normCandidates = candidates.map { normKey(it) }.filter { it.length >= 3 }.distinct()
            for (nc in normCandidates) {
                val hit = epgMap.entries.firstOrNull { (k, _) ->
                    val nk = normKey(k)
                    nk == nc || nk.contains(nc) || nc.contains(nk)
                }?.value
                if (!hit.isNullOrEmpty()) {
                    val overlap = hit
                        .filter { it.endTimeMs > dayStartMs && it.startTimeMs < dayEndMs && it.title.isNotBlank() }
                        .map { IptvRepository.GuideProgram(item.id, it.title.trim(), it.startTimeMs, it.endTimeMs) }
                        .sortedBy { it.startMs }
                    if (overlap.isNotEmpty()) return overlap
                }
            }
        }
        // No EPG match — single neutral block, never fake shows
        return listOf(
            IptvRepository.GuideProgram(item.id, "No information", dayStartMs, dayEndMs)
        )
    }
}
