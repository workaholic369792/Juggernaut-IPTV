private var expandedPortalId: String? = prefs.getActivePortalId()

private fun buildGroupsForPortal(portal: PrefsManager.SavedPortal): List<String> {
    val isActive = portal.id == prefs.getActivePortalId()
    val selected = prefs.getSelectedGroups(ContentType.LIVE.name) // swap to per-portal key if you store one
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    val loaded = if (isActive) {
        channels.map { it.category.ifBlank { "General" }.trim() }.distinct()
    } else {
        emptyList()
    }

    val merged = if (selected.isNotEmpty()) selected else loaded.sorted()
    return buildList {
        add("Favorites")
        add("All channels")
        addAll(merged.filterNot {
            it.equals("Favorites", ignoreCase = true) || it.equals("All channels", ignoreCase = true)
        })
    }
}

private fun rebuildGroupsPanel() {
    val portals = prefs.getSavedPortals()
    val activeId = prefs.getActivePortalId()
    val currentExpanded = expandedPortalId ?: activeId
    val groupsMap = portals.associate { it.id to buildGroupsForPortal(it) }

    val newPanel = TvGuidePanels.buildGroupsPanel(
        act = this,
        portals = portals,
        expandedPortalId = currentExpanded,
        groupsByPortalId = groupsMap,
        selectedGroup = selectedGroup,
        onPortalClick = { portal ->
            if (expandedPortalId == portal.id) {
                expandedPortalId = null
                rebuildGroupsPanel()
            } else {
                expandedPortalId = portal.id
                if (portal.id != activeId) {
                    loadPortal(portal) // sets activePortalId, loads content, refreshes guide
                } else {
                    rebuildGroupsPanel()
                }
            }
        },
        onGroupClick = { portal, group ->
            selectedGroup = group
            if (portal.id != activeId) {
                loadPortal(portal) { refreshChannels() }
            } else {
                refreshChannels()
            }
            rebuildGroupsPanel()
        },
        onFocusIn = { /* keep rail/panel visible */ },
        onEditGroups = { portal ->
            prefs.setActivePortalId(portal.id)
            prefs.savePortal(portal.toConfig())
            startActivity(Intent(this, GroupPickerActivity::class.java))
        }
    )
    // Replace the existing groups ScrollView inside your horizontal guide container
}
