    data class ChannelMatch(
        val item: MediaItemModel,
        val score: Int,
        val reason: String
    )

    fun findSportsMatches(
        league: String,
        title: String,
        broadcasts: List<String>,
        limit: Int = 25
    ): List<ChannelMatch> {
        val pool = (rawLive.ifEmpty { liveItems })
            .distinctBy { "${it.name.lowercase()}|${it.category.lowercase()}|${it.streamUrl}" }

        val leagueKeys = when (league.uppercase()) {
            "NFL" -> listOf("nfl", "redzone", "cbs", "fox", "nbc", "espn", "prime", "sunday ticket", "event", "sports")
            "NBA" -> listOf("nba", "espn", "tnt", "abc", "nba tv", "league pass", "event", "sports")
            "WNBA" -> listOf("wnba", "nba tv", "espn", "ion", "prime", "event", "sports")
            "NASCAR" -> listOf("nascar", "fs1", "fs2", "fox sports", "usa", "nbc", "motorsport", "racing", "event")
            "UFC" -> listOf("ufc", "ppv", "fight", "event", "espn", "espn+", "tnt sports", "mma")
            "PFL" -> listOf("pfl", "ppv", "fight", "event", "mma", "espn", "dazn")
            "SOCCER" -> listOf("soccer", "football", "espn", "bein", "sky", "tnt", "usa", "peacock", "paramount", "event", "sports")
            "GOLF" -> listOf("golf", "pga", "cbs", "nbc", "espn", "sports")
            "TENNIS" -> listOf("tennis", "atp", "wta", "espn", "tennis channel", "sports")
            "BOWLING" -> listOf("bowl", "pba", "fox", "fs1", "espn", "sports")
            else -> listOf("sport", "espn", "ppv", "event")
        }

        val stopWords = setOf("vs", "at", "the", "and", "live", "cup", "series", "night", "main", "event", "round", "final", "championship")
        val titleKeys = title.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .split(" ")
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()

        val broadcastKeys = broadcasts.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

        return pool.mapNotNull { ch ->
            val name = ch.name.lowercase()
            val cat = ch.category.lowercase()
            val combined = "$name $cat"
            var score = 0
            var reason: String? = null

            if (titleKeys.any { name.contains(it) }) {
                score += 120
                reason = "Event match"
            }
            if (epgMap.isNotEmpty()) {
                val (nowTitle, _) = getNowAndNext(ch.id, ch.category, ch.name)
                if (titleKeys.any { nowTitle.lowercase().contains(it) }) {
                    score += 110
                    reason = reason ?: "EPG live"
                }
            }
            broadcastKeys.forEachIndexed { idx, b ->
                when {
                    name.contains(b) -> {
                        score += 100 - (idx * 5).coerceAtMost(30)
                        if (reason == null) reason = b.uppercase()
                    }
                    cat.contains(b) -> {
                        score += 65 - (idx * 5).coerceAtMost(20)
                        if (reason == null) reason = "${b.uppercase()} group"
                    }
                }
            }
            leagueKeys.forEachIndexed { idx, k ->
                if (combined.contains(k)) {
                    score += (if (name.contains(k)) 40 else 25) - (idx * 2).coerceAtMost(15)
                    if (reason == null) reason = k.uppercase()
                }
            }
            if (score > 0) ChannelMatch(ch, score, reason ?: "Sports") else null
        }.sortedByDescending { it.score }.take(limit)
    }
