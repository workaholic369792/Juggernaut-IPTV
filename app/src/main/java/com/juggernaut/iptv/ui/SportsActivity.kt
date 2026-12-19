private fun pickChannel(ev: SportsEvent) {
    val pool = (IptvRepository.liveItems.ifEmpty { IptvRepository.rawLive })
        .distinctBy { "${it.name.lowercase()}|${it.category.lowercase()}|${it.streamUrl}" }

    val leagueKeys = when (ev.league.uppercase()) {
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

    val broadcastKeys = ev.broadcasts.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    // Also pull meaningful words from the event title (e.g., "Lakers", "Celtics", "UFC 315")
    val stopWords = setOf("vs", "at", "the", "and", "live", "cup", "series", "night", "main", "event", "round", "final", "championship")
    val titleKeys = ev.title.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .split(" ")
        .filter { it.length >= 3 && it !in stopWords }
        .distinct()

    fun scoreChannel(name: String, category: String): Pair<Int, String?> {
        val n = name.lowercase()
        val c = category.lowercase()
        val combined = "$n $c"
        var score = 0
        var reason: String? = null

        // Highest priority: exact team/event name inside a PPV/Event channel
        titleKeys.forEach { t ->
            if (n.contains(t)) {
                score += 120
                if (reason == null) reason = "Event match"
            }
        }

        // High priority: actual broadcast network from schedule (e.g., CBS, ESPN, FOX)
        broadcastKeys.forEachIndexed { idx, b ->
            if (n.contains(b)) {
                score += 100 - (idx * 5).coerceAtMost(30)
                if (reason == null) reason = b.uppercase()
            } else if (c.contains(b)) {
                score += 60 - (idx * 5).coerceAtMost(20)
                if (reason == null) reason = b.uppercase()
            }
        }

        // Medium priority: league / PPV / Events / sports networks in name or category
        leagueKeys.forEachIndexed { idx, k ->
            if (combined.contains(k)) {
                score += (if (n.contains(k)) 40 else 25) - (idx * 2).coerceAtMost(15)
                if (reason == null) reason = k.uppercase()
            }
        }

        return score to reason
    }

    val matches = pool
        .mapNotNull { ch ->
            val (s, reason) = scoreChannel(ch.name, ch.category)
            if (s > 0) Triple(ch, s, reason) else null
        }
        .sortedByDescending { it.second }
        .take(25)

    val broadcastLine = if (ev.broadcasts.isNotEmpty()) {
        "Airs on: ${ev.broadcasts.joinToString(", ")}"
    } else {
        "Look for: ${ev.league} / ESPN / CBS / PPV / Events"
    }

    val builder = AlertDialog.Builder(this)
        .setTitle(ev.title)
        .setMessage(
            if (matches.isEmpty()) {
                "$broadcastLine\n\nNo matching channels found in your currently loaded playlist."
            } else {
                "$broadcastLine\nTap a channel below to watch:"
            }
        )

    if (matches.isNotEmpty()) {
        val labels = matches.map { (ch, _, reason) ->
            val cat = ch.category.ifBlank { "Live" }
            val tag = if (!reason.isNullOrBlank()) " ($reason)" else ""
            "${ch.name}  [$cat]$tag"
        }.toTypedArray()

        builder.setItems(labels) { _, which ->
            val ch = matches[which].first
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", ch.streamUrl)
                putExtra("TITLE", "${ev.title} — ${ch.name}")
            })
        }
    }

    builder.setNegativeButton("Close", null).show()
}
