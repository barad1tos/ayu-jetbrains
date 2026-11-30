package dev.ayuislands.font

internal sealed interface FontOwnershipDecision {
    data object Unchanged : FontOwnershipDecision

    data class Retain(
        val record: FontOwnershipRecord,
        val changedManagedPreferences: Boolean,
    ) : FontOwnershipDecision

    data class Write(
        val target: FontSnapshot,
        val record: FontOwnershipRecord,
        val releaseAfterWrite: Boolean = false,
    ) : FontOwnershipDecision
}

internal sealed interface FontRestorePlan {
    data object Skip : FontRestorePlan

    data class Release(
        val decision: FontOwnershipDecision.Retain,
    ) : FontRestorePlan

    data class CheckCurrent(
        val record: FontOwnershipRecord,
    ) : FontRestorePlan {
        fun decide(current: FontSnapshot): FontOwnershipDecision =
            if (current == record.applied) {
                FontOwnershipDecision.Write(record.baseline, record, releaseAfterWrite = true)
            } else {
                retain(record, FontOwnershipStatus.RELEASED)
            }
    }
}

/** Selects what to keep or write from observed preferences and the recorded baseline. */
internal object FontOwnershipPolicy {
    fun apply(
        existing: FontOwnershipRecord?,
        current: FontSnapshot,
        target: FontSnapshot,
        origin: FontApplyOrigin,
    ): FontOwnershipDecision {
        val record =
            when (existing?.status) {
                FontOwnershipStatus.SUSPENDED -> return FontOwnershipDecision.Unchanged
                FontOwnershipStatus.OWNED -> {
                    if (current != existing.applied) return retain(existing, FontOwnershipStatus.SUSPENDED)
                    if (origin == FontApplyOrigin.ONE_SHOT) {
                        existing.copy(status = FontOwnershipStatus.ONE_SHOT)
                    } else {
                        existing
                    }
                }
                FontOwnershipStatus.ONE_SHOT ->
                    resolveOneShot(existing, current, origin) ?: return FontOwnershipDecision.Unchanged
                null, FontOwnershipStatus.RELEASED -> {
                    if (origin == FontApplyOrigin.AUTOMATIC) return FontOwnershipDecision.Unchanged
                    val status =
                        if (origin == FontApplyOrigin.ONE_SHOT) {
                            FontOwnershipStatus.ONE_SHOT
                        } else {
                            FontOwnershipStatus.OWNED
                        }
                    FontOwnershipRecord(status, current, current)
                }
            }
        return FontOwnershipDecision.Write(target, record)
    }

    fun prepareRestore(
        record: FontOwnershipRecord,
        family: String?,
    ): FontRestorePlan {
        if (!matchesRestoreRequest(record, family)) return FontRestorePlan.Skip
        return if (record.status == FontOwnershipStatus.SUSPENDED) {
            FontRestorePlan.Release(retain(record, FontOwnershipStatus.RELEASED))
        } else {
            FontRestorePlan.CheckCurrent(record)
        }
    }

    private fun matchesRestoreRequest(
        record: FontOwnershipRecord,
        family: String?,
    ): Boolean {
        if (record.status == FontOwnershipStatus.RELEASED) return false
        if (family == null) return record.status != FontOwnershipStatus.ONE_SHOT
        val snapshot = record.applied as? FontSnapshot.Explicit
        val appliedFamily =
            snapshot
                ?.preferences
                ?.families
                ?.firstOrNull()
                ?.name
        return family.equals(appliedFamily, ignoreCase = true)
    }

    fun targetPreferences(
        surface: FontSurface,
        current: FontData,
        settings: FontSettings,
        family: String,
    ): FontData =
        current.copy(
            effectiveFamilies = listOf(family),
            families = listOf(FontFamily(family, settings.fontSize)),
            templateSize = settings.fontSize,
            lineSpacing = settings.lineSpacing,
            ligatures = if (surface == FontSurface.EDITOR) settings.enableLigatures else current.ligatures,
            regularSubFamily = settings.weight.subFamily.takeIf(String::isNotEmpty),
        )

    private fun resolveOneShot(
        existing: FontOwnershipRecord,
        current: FontSnapshot,
        origin: FontApplyOrigin,
    ): FontOwnershipRecord? =
        when (origin) {
            FontApplyOrigin.AUTOMATIC -> null
            FontApplyOrigin.EXPLICIT -> FontOwnershipRecord(FontOwnershipStatus.OWNED, current, current)
            FontApplyOrigin.ONE_SHOT ->
                if (current == existing.applied) {
                    existing
                } else {
                    FontOwnershipRecord(FontOwnershipStatus.ONE_SHOT, current, current)
                }
        }
}

private fun retain(
    record: FontOwnershipRecord,
    status: FontOwnershipStatus,
): FontOwnershipDecision.Retain =
    FontOwnershipDecision.Retain(record.copy(status = status), record.status == FontOwnershipStatus.OWNED)
