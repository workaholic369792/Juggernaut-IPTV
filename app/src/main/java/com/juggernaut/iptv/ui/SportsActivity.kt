    private fun pickChannel(ev: SportsEvent) {
        val matches = IptvRepository.findSportsMatches(
            league = ev.league,
            title = ev.title,
            broadcasts = ev.broadcasts,
            limit = 80
        )

        val groups = matches
            .map { it.item.category.ifBlank { "General" } }
            .distinct()

        val broadcastLine = if (ev.broadcasts.isNotEmpty()) {
            "Airs on: ${ev.broadcasts.joinToString(", ")}"
        } else {
            "Look for: ${ev.league} / ESPN / CBS / PPV / Events"
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(ev.title)

        if (groups.isNotEmpty()) {
            val groupLabels = groups.map { grp ->
                val count = matches.count { (it.item.category.ifBlank { "General" }) == grp }
                "▶ $grp  ($count channels)"
            }.toTypedArray()

            builder.setMessage("$broadcastLine\nSelect a playlist group to open channels:")
                .setItems(groupLabels) { _, which ->
                    val chosenGroup = groups[which]
                    val groupChannels = matches
                        .filter { (it.item.category.ifBlank { "General" }) == chosenGroup }
                        .distinctBy { "${it.item.name.lowercase()}|${it.item.streamUrl}" }

                    val chLabels = groupChannels.map { m ->
                        val reason = m.reason.ifBlank { chosenGroup }
                        "▶ ${m.item.name}  [$reason]"
                    }.toTypedArray()

                    AlertDialog.Builder(this)
                        .setTitle("$ev.title — $chosenGroup")
                        .setItems(chLabels) { _, chIdx ->
                            val ch = groupChannels[chIdx].item
                            startActivity(Intent(this, PlayerActivity::class.java).apply {
                                putExtra("STREAM_URL", ch.streamUrl)
                                putExtra("TITLE", "${ev.title} — ${ch.name}")
                            })
                        }
                        .setNegativeButton("Back", null)
                        .show()
                }
        } else {
            builder.setMessage("$broadcastLine\nPlaylist groups: none matched in loaded live list")
                .setPositiveButton("Browse Live TV") { _, _ ->
                    startActivity(Intent(this, BrowserActivity::class.java))
                }
        }

        builder.setNegativeButton("Close", null).show()
    }
