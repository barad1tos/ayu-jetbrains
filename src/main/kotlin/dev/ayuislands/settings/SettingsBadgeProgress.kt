package dev.ayuislands.settings

import java.util.Collections

internal const val SETTINGS_BADGE_LIFETIME_MS = 45L * 24 * 60 * 60 * 1000

/** Badge metadata shared by the legacy settings adapter and the Studio metadata writer. */
internal data class SettingsBadgeProgress(
    val acknowledged: Set<String>,
    val deadlines: Map<String, String>,
    val legacyExpiryMs: Long,
)

internal enum class StartupVersionChange {
    FIRST_INSTALL,
    UNCHANGED,
    UPDATED,
    ;

    companion object {
        fun compare(
            previous: String?,
            installed: String,
        ): StartupVersionChange =
            when (previous) {
                null -> FIRST_INSTALL
                installed -> UNCHANGED
                else -> UPDATED
            }
    }
}

/** Edits a private copy. Callers publish only the resulting snapshot. */
internal class BadgeProgressEdit(
    progress: SettingsBadgeProgress,
) {
    private val acknowledged = progress.acknowledged.toMutableSet()
    private val deadlines = progress.deadlines.toMutableMap()
    private var legacyExpiryMs = progress.legacyExpiryMs

    fun acknowledge(id: String) {
        acknowledged.add(id)
        deadlines.remove(id)
    }

    fun prune(anchors: List<String>) {
        val known = anchors.toSet()
        acknowledged.retainAll(known)
        deadlines.keys.retainAll(known)
    }

    fun arm(
        anchors: List<String>,
        nowMs: Long,
    ) {
        migrateLegacyExpiry(anchors)
        for (id in anchors) {
            if (id in acknowledged) {
                deadlines.remove(id)
            } else {
                deadlines[id] = (deadline(id) ?: (nowMs + SETTINGS_BADGE_LIFETIME_MS)).toString()
            }
        }
    }

    fun expire(
        anchors: List<String>,
        nowMs: Long,
    ) {
        migrateLegacyExpiry(anchors)
        val latestMs = nowMs + SETTINGS_BADGE_LIFETIME_MS
        for (id in anchors) {
            val expiresAt = deadline(id)
            when {
                id in acknowledged -> deadlines.remove(id)
                expiresAt == null -> Unit
                expiresAt !in (nowMs + 1)..latestMs -> acknowledge(id)
                else -> deadlines[id] = expiresAt.toString()
            }
        }
    }

    fun result(): SettingsBadgeProgress =
        SettingsBadgeProgress(
            Collections.unmodifiableSet(LinkedHashSet(acknowledged)),
            Collections.unmodifiableMap(LinkedHashMap(deadlines)),
            legacyExpiryMs,
        )

    private fun migrateLegacyExpiry(anchors: List<String>) {
        if (legacyExpiryMs == 0L) return
        val legacyDeadline = legacyExpiryMs.toString()
        for (id in anchors) {
            if (id !in acknowledged) deadlines.putIfAbsent(id, legacyDeadline)
        }
        legacyExpiryMs = 0L
    }

    private fun deadline(id: String): Long? = deadlines[id]?.let { it.toLongOrNull() ?: 0L }
}
