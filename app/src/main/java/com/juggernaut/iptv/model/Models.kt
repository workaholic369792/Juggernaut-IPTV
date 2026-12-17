package com.juggernaut.iptv.model

enum class ContentType {
    LIVE, VOD, SERIES
}

data class PortalConfig(
    val mode: String, // "XTREAM" or "M3U"
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val m3uUrl: String = "",
    val epgUrl: String = ""
)

data class MediaItemModel(
    val id: String,
    val name: String,
    val category: String,
    val streamUrl: String,
    val logoUrl: String = "",
    val type: ContentType = ContentType.LIVE,
    val epgChannelId: String = "",
    val fallbackUrls: List<String> = emptyList()
)

data class EpgProgram(
    val channelId: String,
    val title: String,
    val description: String,
    val startTimeMs: Long,
    val endTimeMs: Long
)
