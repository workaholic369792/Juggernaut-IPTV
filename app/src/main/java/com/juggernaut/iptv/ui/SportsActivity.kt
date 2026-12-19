    private fun pickChannel(ev: SportsEvent) {
        val matches = IptvRepository.findSportsMatches(
            league = ev.league,
            title = ev.title,
            broadcasts = ev.broadcasts
        )
        val groupsHint = matches.map { it.item.category.ifBlank { "General" } }.distinct().take(4)
        val broadcastLine = if (ev.broadcasts.isNotEmpty()) {
            "Airs on: ${ev.broadcasts.joinToString(", ")}"
        } else {
            "Look for: ${ev.league} / ESPN / CBS / PPV / Events"
        }
        val groupLine = if (groupsHint.isNotEmpty()) {
            "Playlist groups: ${groupsHint.joinToString(" • ")}"
        } else {
            "Playlist groups: none matched in loaded live list"
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(ev.title)
            .setMessage("$broadcastLine\n$groupLine")

        if (matches.isNotEmpty()) {
            val labels = matches.map { m ->
                val cat = m.item.category.ifBlank { "General" }
                "${m.item.name}  [$cat • ${m.reason}]"
            }.toTypedArray()

            builder.setItems(labels) { _, which ->
                val ch = matches[which].item
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("STREAM_URL", ch.streamUrl)
                    putExtra("TITLE", "${ev.title} — ${ch.name}")
                })
            }
        }
        builder.setNegativeButton("Close", null).show()
    }
