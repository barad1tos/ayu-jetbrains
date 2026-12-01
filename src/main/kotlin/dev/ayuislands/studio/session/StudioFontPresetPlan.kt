package dev.ayuislands.studio.session

import dev.ayuislands.font.FontApplyOrigin
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontOwnershipDecision
import dev.ayuislands.font.FontOwnershipPolicy
import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontSettings
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import java.util.UUID

internal data class StudioFontPresetPlan(
    val records: Map<StudioFontOwner, FontOwnershipRecord>,
    val targets: List<StudioFontFieldTarget>,
    val editorOverride: StudioFontModeChange?,
    val preservedManualPreferences: Boolean,
)

internal data class StudioFontBaseline(
    val preferences: FontData,
    val inherited: Boolean = false,
) {
    val snapshot: FontSnapshot
        get() = if (inherited) FontSnapshot.Inherited else FontSnapshot.Explicit(preferences)
}

internal data class StudioFontModeChange(
    val inherited: FontData,
    val target: FontSnapshot.Explicit,
)

internal fun planStudioFontPreset(
    scheme: UUID,
    settings: FontSettings,
    current: Map<FontSurface, StudioFontBaseline>,
    ownership: StudioFontOwnership,
    origin: FontApplyOrigin,
): StudioFontPresetPlan {
    val records = linkedMapOf<StudioFontOwner, FontOwnershipRecord>()
    val targets = mutableListOf<StudioFontFieldTarget>()
    var editorOverride: StudioFontModeChange? = null
    var preservedManualPreferences = false
    for ((surface, baseline) in current) {
        val owner = StudioFontOwner(scheme, surface)
        val target = FontOwnershipPolicy.targetPreferences(surface, baseline.preferences, settings, settings.fontFamily)
        val existing = ownership.read(owner)
        val decision =
            FontOwnershipPolicy.apply(existing, baseline.snapshot, FontSnapshot.Explicit(target), origin)
        when (decision) {
            FontOwnershipDecision.Unchanged -> Unit
            is FontOwnershipDecision.Retain -> {
                records[owner] = decision.record
                preservedManualPreferences = preservedManualPreferences || decision.changedManagedPreferences
            }
            is FontOwnershipDecision.Write -> {
                val applied = decision.target as FontSnapshot.Explicit
                records[owner] = decision.record.copy(applied = applied)
                if (baseline.inherited) {
                    editorOverride = StudioFontModeChange(baseline.preferences, applied)
                    continue
                }
                val fields =
                    FontPreferenceField.entries.filterTo(linkedSetOf()) {
                        !it.matches(baseline.preferences, applied.preferences)
                    }
                if (fields.isNotEmpty()) targets.add(StudioFontFieldTarget(surface, fields, applied.preferences))
            }
        }
    }
    return StudioFontPresetPlan(records.toMap(), targets.toList(), editorOverride, preservedManualPreferences)
}
