package dev.ayuislands.font

/** Finds additional curated families in catalog order while honoring prior removals. */
internal fun discoverInstalledFontFamilies(
    available: Set<String>,
    installed: Set<String>,
    removed: Set<String>,
): List<String> =
    FontCatalog.entries.mapNotNull { entry ->
        entry.familyName.takeIf { it in available && it !in installed && it !in removed }
    }
