private fun groupNames(): List<String> {
    val selected = prefs.getSelectedGroups(ContentType.LIVE.name)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    val loaded = channels
        .map { it.category.ifBlank { "General" }.trim() }
        .distinct()

    val groupItems = if (selected.isNotEmpty()) {
        (selected + loaded.filter { l -> selected.any { it.equals(l, ignoreCase = true) } }).distinct()
    } else {
        loaded.sorted()
    }

    return buildList {
        add("Favorites")
        add("All channels")
        addAll(groupItems.filterNot {
            it.equals("Favorites", ignoreCase = true) || it.equals("All channels", ignoreCase = true)
        })
    }
}
