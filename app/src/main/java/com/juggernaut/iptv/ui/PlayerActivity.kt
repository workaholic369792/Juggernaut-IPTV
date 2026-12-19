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

        if (groups.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(ev.title)
                .setMessage("$broadcastLine\nNo matching live channels found in loaded playlist.")
                .setPositiveButton("Browse Live TV") { _, _ ->
                    startActivity(Intent(this, BrowserActivity::class.java))
                }
                .setNegativeButton("Close", null)
                .show()
            return
        }

        val groupLabels = groups.map { grp ->
            val count = matches.count { (it.item.category.ifBlank { "General" }) == grp }
            "▶  $grp  ($count)"
        }

        showClickableListDialog(
            title = ev.title,
            subtitle = "$broadcastLine  •  Tap a group to open channels",
            rows = groupLabels,
            backLabel = "Close"
        ) { which, groupDialog ->
            groupDialog.dismiss()
            val chosenGroup = groups[which]
            val groupChannels = matches
                .filter { (it.item.category.ifBlank { "General" }) == chosenGroup }
                .distinctBy { "${it.item.name.lowercase()}|${it.item.streamUrl}" }

            val chLabels = groupChannels.map { m ->
                val tag = m.reason.ifBlank { chosenGroup }
                "▶  ${m.item.name}  •  $tag"
            }

            showClickableListDialog(
                title = chosenGroup,
                subtitle = ev.title,
                rows = chLabels,
                backLabel = "← Groups"
            ) { chIdx, chDialog ->
                chDialog.dismiss()
                val ch = groupChannels[chIdx].item
                if (ch.streamUrl.isBlank()) {
                    Toast.makeText(this, "No stream URL for ${ch.name}", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(this, PlayerActivity::class.java).apply {
                        putExtra("STREAM_URL", ch.streamUrl)
                        putExtra("TITLE", "${ev.title} — ${ch.name}")
                    })
                }
            }.show()
        }.show()
    }
