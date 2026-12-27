package com.juggernaut.iptv.data

import com.juggernaut.iptv.model.ContentType
import com.juggernaut.iptv.model.MediaItemModel
import java.util.Calendar

object GuideData {

    private val rxQuality = Regex("\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264)\\b")
    private val rxRegion = Regex("\\b(east|west|central|mountain|pacific)\\b")
    private val rxNoise = Regex("\\b(channel|network|television|tv|plus|the)\\b")
    private val rxPrefix = Regex("(?i)^[a-z]{2,3}\\s*\\|\\s*")
    private val rxSuffix = Regex("(?i)\\s*\\|\\s*.*$")
    private val rxNonAlnum = Regex("[^a-z0-9]")

    fun normKey(s: String): String = s.lowercase()
        .replace(rxQuality, "")
        .replace(rxRegion, "")
        .replace(rxNoise, "")
        .replace(rxPrefix, "")
        .replace(rxSuffix, "")
        .replace(rxNonAlnum, "")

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
        if (epgMap.isEmpty()) return emptyList()

        val rawName = item.name
        val short = rawName.substringAfter(":").trim()
        val cleaned = rawName
            .replace(rxPrefix, "")
            .replace(rxSuffix, "")
            .trim()

        val candidates = ArrayList<String>(16)
        if (item.epgChannelId.isNotBlank()) {
            val idLower = item.epgChannelId.lowercase()
            candidates.add(idLower)
            candidates.add(normKey(idLower))
            candidates.add(idLower.removeSuffix(".us").removeSuffix(".uk").removeSuffix(".ca"))
            candidates.add(idLower + ".us")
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

        for (id in candidates) {
            if (id.isBlank()) continue
            val list = epgMap[id]
            if (!list.isNullOrEmpty()) {
                val overlap = list
                    .filter { it.endTimeMs > dayStartMs && it.startTimeMs < dayEndMs && it.title.isNotBlank() }
                    .map { IptvRepository.GuideProgram(item.id, it.title.trim(), it.startTimeMs, it.endTimeMs) }
                    .sortedBy { it.startMs }
                if (overlap.isNotEmpty()) return overlap
            }
        }
        return emptyList()
    }
}
