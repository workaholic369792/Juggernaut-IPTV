    private fun fetchM3uStream(url: String): List<MediaItemModel> {
        val req = Request.Builder().url(url).header("User-Agent", "JuggernautIPTV/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val stream = resp.body?.byteStream() ?: return emptyList()

            val items = mutableListOf<MediaItemModel>()
            var currentName = "Channel"
            var currentGroup = "General"
            var currentLogo = ""
            var currentEpg = ""

            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                for (line in lines) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("#EXTINF:")) {
                        currentName = trimmed.substringAfterLast(",").trim().ifBlank { "Channel" }
                        currentGroup = extractAttr(trimmed, "group-title").ifBlank { "General" }
                        currentLogo = extractAttr(trimmed, "tvg-logo")
                        currentEpg = extractAttr(trimmed, "tvg-id")
                    } else if (trimmed.startsWith("http", ignoreCase = true)) {
                        val lower = trimmed.lowercase()
                        val type = when {
                            lower.contains("/movie/") || lower.endsWith(".mkv") || lower.endsWith(".mp4") || lower.endsWith(".avi") -> ContentType.VOD
                            lower.contains("/series/") -> ContentType.SERIES
                            else -> ContentType.LIVE
                        }
                        items.add(
                            MediaItemModel(
                                    var epgMap: Map<String, EpgList> = emptyMap()
                                name = currentName,
                                category = currentGroup,
                                streamUrl = trimmed,
                                logoUrl = currentLogo,
                                type = type,
                                epgChannelId = currentEpg
                            )
                        )
                    }
                }
            }
            return mergeFailoverVariants(items)
        }
    }

    private fun extractAttr(line: String, attr: String): String {
        val key = "$attr=\""
        val start = line.indexOf(key, ignoreCase = true)
        if (start == -1) return ""
        val valStart = start + key.length
        val end = line.indexOf("\"", valStart)
        return if (end == -1) "" else line.substring(valStart, end)
    }

    private fun mergeFailoverVariants(list: List<MediaItemModel>): List<MediaItemModel> {
        val grouped = LinkedHashMap<String, MutableList<MediaItemModel>>()
        val tagRegex = Regex("""\b(4K|UHD|FHD|HD|SD|HEVC|H265|BACKUP)\b""", RegexOption.IGNORE_CASE)
        val cleanRegex = Regex("""[^A-Za-z0-9]""")

        for (item in list) {
            if (item.type != ContentType.LIVE) {
                grouped[item.id] = mutableListOf(item)
                continue
            }
            val cleanKey = item.name
                .replace(tagRegex, "")
                .replace(cleanRegex, "")
                .lowercase()
            grouped.getOrPut(cleanKey.ifBlank { item.name }) { mutableListOf() }.add(item)
        }
        return grouped.values.map { variants ->
            val primary = variants.first()
            if (variants.size > 1) {
                primary.copy(fallbackUrls = variants.drop(1).map { it.streamUrl })
            } else {
                primary
            }
        }
    }

       class EpgList : ArrayList<EpgProgram>()

    private fun loadEpgStream(url: String) {
        val req = Request.Builder().url(url).header("User-Agent", "JuggernautIPTV/1.0").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val stream = resp.body?.byteStream() ?: return

            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(stream, "UTF-8")

            val tempMap = HashMap<String, EpgList>()
            val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)

            var eventType = parser.eventType
            var channelId = ""
            var startMs = 0L
            var endMs = 0L
            var title = ""
            var desc = ""

            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "programme" -> {
                            channelId = parser.getAttributeValue(null, "channel") ?: ""
                            startMs = runCatching { fmt.parse(parser.getAttributeValue(null, "start") ?: "")?.time ?: 0L }.getOrDefault(0L)
                            endMs = runCatching { fmt.parse(parser.getAttributeValue(null, "stop") ?: "")?.time ?: 0L }.getOrDefault(0L)
                            title = ""
                            desc = ""
                        }
                        "title" -> title = runCatching { parser.nextText() }.getOrDefault("")
                        "desc" -> desc = runCatching { parser.nextText() }.getOrDefault("")
                    }
                } else if (eventType == XmlPullParser.END_TAG && parser.name == "programme" && channelId.isNotBlank()) {
                    tempMap.getOrPut(channelId) { EpgList() }
                        .add(EpgProgram(channelId, title, desc, startMs, endMs))
                }
                eventType = parser.next()
            }
            epgMap = tempMap
        }
    }

    fun getNowAndNext(channelId: String): Pair<String, String> {
        if (channelId.isBlank()) return "Live Broadcast" to ""
        val programs = epgMap[channelId] ?: return "Live Broadcast" to ""
        val now = System.currentTimeMillis()
        val currentIdx = programs.indexOfFirst { now in it.startTimeMs..it.endTimeMs }
        if (currentIdx == -1) return "Live Broadcast" to ""
        val current = programs[currentIdx].title
        val next = programs.getOrNull(currentIdx + 1)?.title?.let { "Next: $it" } ?: ""
        return current to next
    }
}

                            channelId = parser.getAttributeValue(null, "channel") ?: ""
                            startMs = runCatching { fmt.parse(parser.getAttributeValue(null, "start") ?: "")?.time ?: 0L }.getOrDefault(0L)
                            endMs = runCatching { fmt.parse(parser.getAttributeValue(null, "stop") ?: "")?.time ?: 0L }.getOrDefault(0L)
                            title = ""
                            desc = ""
                        }
                        "title" -> title = runCatching { parser.nextText() }.getOrDefault("")
                        "desc" -> desc = runCatching { parser.nextText() }.getOrDefault("")
                    }
                } else if (eventType == XmlPullParser.END_TAG && parser.name == "programme" && channelId.isNotBlank()) {
                    tempMap.getOrPut(channelId) { mutableListOf() }
                        .add(EpgProgram(channelId, title, desc, startMs, endMs))
                }
                eventType = parser.next()
            }
            epgMap = tempMap
        }
    }

    fun getNowAndNext(channelId: String): Pair<String, String> {
        if (channelId.isBlank()) return "Live Broadcast" to ""
        val programs = epgMap[channelId] ?: return "Live Broadcast" to ""
        val now = System.currentTimeMillis()
        val currentIdx = programs.indexOfFirst { now in it.startTimeMs..it.endTimeMs }
        if (currentIdx == -1) return "Live Broadcast" to ""
        val current = programs[currentIdx].title
        val next = programs.getOrNull(currentIdx + 1)?.title?.let { "Next: $it" } ?: ""
        return current to next
    }
}
