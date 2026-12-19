    private fun normalizeSportsText(raw: String): String = raw.lowercase()
        .replace("+", " plus ")
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun findSportsMatches(
        league: String,
        title: String,
        broadcasts: List<String>,
        limit: Int = 30
    ): List<ChannelMatch> {
        val pool = (rawLive.ifEmpty { liveItems })
            .distinctBy { "${it.name.lowercase()}|${it.category.lowercase()}|${it.streamUrl}" }

        val leagueKey = league.uppercase()

        val leagueTokens = when (leagueKey) {
            "NFL" -> listOf("nfl", "sunday ticket", "redzone", "football", "cbs", "fox", "nbc", "espn", "prime", "ppv", "event", "sport")
            "NBA" -> listOf("nba", "basketball", "espn", "tnt", "abc", "ppv", "event", "sport")
            "WNBA" -> listOf("wnba", "nba", "basketball", "espn", "prime", "ion", "ppv", "event", "sport")
            "NASCAR" -> listOf("nascar", "motorsport", "racing", "f1", "formula 1", "dirtvision", "flosports", "fox", "nbc", "ppv", "event", "sport")
            "UFC" -> listOf("ufc", "mma", "boxing", "fight", "ppv", "event", "espn", "dazn", "sport")
            "PFL" -> listOf("pfl", "mma", "fight", "ppv", "event", "espn", "dazn", "sport")
            "SOCCER" -> listOf("soccer", "football", "mls", "premier", "liga", "serie", "bundesliga", "uefa", "champions", "fanatiz", "bein", "peacock", "dazn", "event", "sport")
            "GOLF" -> listOf("golf", "pga", "lpga", "cbs", "nbc", "espn", "sport")
            "TENNIS" -> listOf("tennis", "atp", "wta", "espn", "sky", "ppv", "event", "sport")
            "BOWLING" -> listOf("bowl", "pba", "fox", "fs1", "espn", "sport")
            else -> listOf("sport", "espn", "ppv", "event")
        }

        val networkTokens = mapOf(
            "espn" to listOf("espn", "espn plus"),
            "abc" to listOf("abc", "local abc", "abc locals"),
            "cbs" to listOf("cbs", "local cbs", "cbs locals"),
            "fox" to listOf("fox", "local fox", "fox locals", "fs1", "fs2"),
            "nbc" to listOf("nbc", "local nbc", "nbc locals", "peacock"),
            "peacock" to listOf("peacock"),
            "prime" to listOf("prime", "amazon"),
            "amazon" to listOf("amazon", "prime"),
            "dazn" to listOf("dazn"),
            "sky" to listOf("sky", "sky sports"),
            "tnt" to listOf("tnt", "sports"),
            "ppv" to listOf("ppv", "live events", "events")
        )

        val stopWords = setOf(
            "vs", "at", "the", "and", "live", "cup", "series", "night",
            "main", "event", "round", "final", "championship", "game"
        )
        val titleKeys = normalizeSportsText(title)
            .split(" ")
            .filter { it.length >= 3 && it !in stopWords }
            .distinct()

        val normBroadcasts = broadcasts.map(::normalizeSportsText).filter { it.isNotEmpty() }
        val expandedBroadcastTokens = normBroadcasts.flatMap { b ->
            val mapped = networkTokens.entries
                .filter { (k, _) -> b.contains(k) }
                .flatMap { it.value }
            listOf(b) + mapped
        }.distinct()

        return pool.mapNotNull { ch ->
            val name = normalizeSportsText(ch.name)
            val cat = normalizeSportsText(ch.category)
            val combined = "$name $cat"
            var score = 0
            var reason: String? = null

            // 1. Direct team / fighter / event match in PPV, Events, or league groups
            if (titleKeys.any { name.contains(it) }) {
                score += 150
                reason = "Event match"
            }

            // 2. Active EPG match
            if (epgMap.isNotEmpty()) {
                val (nowTitle, _) = getNowAndNext(ch.id, ch.category, ch.name)
                val nowNorm = normalizeSportsText(nowTitle)
                if (titleKeys.any { nowNorm.contains(it) }) {
                    score += 125
                    reason = reason ?: "EPG live"
                }
            }

            // 3. Broadcast network / local / streaming group hits
            expandedBroadcastTokens.forEachIndexed { idx, tok ->
                when {
                    name.contains(tok) -> {
                        score += (110 - idx * 4).coerceAtLeast(45)
                        if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                    }
                    cat.contains(tok) -> {
                        score += (90 - idx * 4).coerceAtLeast(35)
                        if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                    }
                }
            }

            // 4. League / PPV / Events / Sports tokens across all 3 playlist styles
            leagueTokens.forEachIndexed { idx, tok ->
                val inCat = cat.contains(tok)
                val inName = name.contains(tok)
                if (inCat || inName) {
                    val base = if (idx == 0 && inCat) 85 else if (inCat) 60 else 45
                    score += (base - idx * 3).coerceAtLeast(15)
                    if (reason == null) reason = ch.category.ifBlank { tok.uppercase() }
                }
            }

            // 5. Slight penalty for 24/7 replay/movie/radio groups so live feeds win
            if (cat.contains("24 7") || cat.contains("replay") || cat.contains("radio") || cat.contains("movie")) {
                score -= 35
            }

            if (score > 0) ChannelMatch(ch, score, reason ?: ch.category.ifBlank { "Sports" }) else null
        }
            .sortedByDescending { it.score }
            .take(limit)
    }
