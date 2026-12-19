    private fun resolvePflId(): String {
        val root = fetchJson("https://www.thesportsdb.com/api/v1/json/$KEY/search_all_leagues.php?s=Fighting") ?: return ""
        val arr = root.optJSONArray("leagues") ?: return ""
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sport = o.optString("strSport", "")
            val name = o.optString("strLeague", "")
            val isMma = sport.contains("MMA", true) || sport.contains("Fight", true)
            if (isMma && (name.equals("PFL", true) || name.contains("Professional Fighters", true))) {
                return o.optString("idLeague", "")
            }
        }
        return ""
    }

    private fun fetchMma(id: String, league: String): List<SportsEvent> {
        if (id.isBlank()) return emptyList()
        val root = fetchJson("https://www.thesportsdb.com/api/v1/json/$KEY/eventsnextleague.php?id=$id") ?: return emptyList()
        val arr = root.optJSONArray("events") ?: return emptyList()
        val out = mutableListOf<SportsEvent>()
        val dayFmt = SimpleDateFormat("EEEE MM/dd/yyyy", Locale.US)
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
        val dFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val tFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        for (i in 0 until arr.length()) {
            val ev = arr.optJSONObject(i) ?: continue
            val sport = ev.optString("strSport", "")
            val leagueName = ev.optString("strLeague", "")
            if (sport.isNotBlank() && !sport.contains("MMA", true) && !sport.contains("Fight", true)) continue
            if (league == "PFL" && leagueName.isNotBlank() &&
                !leagueName.contains("PFL", true) && !leagueName.contains("Professional Fighters", true)
            ) continue

            val title = ev.optString("strEvent", "MMA Event")
            val startMs = parseDate(ev.optString("dateEvent", ""), ev.optString("strTime", ""), dFmt, tFmt)
            out.add(
                SportsEvent(
                    league, title, fighterCode(title, 0), fighterCode(title, 1),
                    if (startMs > 0) dayFmt.format(Date(startMs)) else "Upcoming",
                    if (startMs > 0) timeFmt.format(Date(startMs)) else "", "VS", startMs,
                    listOf("PPV", "Events", "ESPN")
                )
            )
        }
        return out
    }
