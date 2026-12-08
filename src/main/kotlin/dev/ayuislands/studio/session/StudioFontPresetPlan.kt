package dev.ayuislands.studio.session

import dev.ayuislands.font.FontApplyOrigin
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontOwnershipDecision
import dev.ayuislands.font.FontOwnershipPolicy
import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontRestorePlan
import dev.ayuislands.font.FontSettings
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import java.util.UUID

internal data class StudioFontPresetPlan(
    val records: Map<StudioFontOwner, FontOwnershipRecord?>,
    val targets: List<StudioFontFieldTarget>,
    val editorOverride: StudioFontModeChange?,
    val restoredConsole: FontSnapshot?,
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

internal data class StudioFontObservations(
    val editor: StudioFontBaseline,
    val console: FontSnapshot?,
)

internal fun planStudioFontPreset(
    scheme: UUID,
    settings: FontSettings,
    observations: StudioFontObservations,
    ownership: StudioFontOwnership,
    origin: FontApplyOrigin,
): StudioFontPresetPlan {
    val current =
        buildMap {
            put(FontSurface.EDITOR, observations.editor)
            val console = observations.console as? FontSnapshot.Explicit
            if (settings.applyToConsole && console != null) {
                put(FontSurface.CONSOLE, StudioFontBaseline(console.preferences))
            }
        }
    val records = linkedMapOf<StudioFontOwner, FontOwnershipRecord?>()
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
                fontTarget(surface, baseline.preferences, applied.preferences)?.let(targets::add)
            }
        }
    }
    val consoleOwner = StudioFontOwner(scheme, FontSurface.CONSOLE)
    val release =
        if (settings.applyToConsole) {
            null
        } else {
            planStudioFontRelease(FontSurface.CONSOLE, ownership.read(consoleOwner), observations.console)
        }
    if (release != null) {
        records[consoleOwner] = release.record
        release.fields?.let(targets::add)
        preservedManualPreferences = preservedManualPreferences || release.preservedManualPreferences
    }
    return StudioFontPresetPlan(
        records.toMap(),
        targets.toList(),
        editorOverride,
        release?.restored,
        preservedManualPreferences,
    )
}

internal data class StudioFontReleasePlan(
    val record: FontOwnershipRecord?,
    val restored: FontSnapshot? = null,
    val fields: StudioFontFieldTarget? = null,
    val inheritedEditorBefore: FontSnapshot.Explicit? = null,
    val preservedManualPreferences: Boolean = false,
)

internal fun planStudioFontRelease(
    surface: FontSurface,
    record: FontOwnershipRecord?,
    current: FontSnapshot?,
    family: String? = null,
): StudioFontReleasePlan? {
    if (record == null || current == null) return null
    val decision =
        when (val plan = FontOwnershipPolicy.prepareRestore(record, family)) {
            FontRestorePlan.Skip -> return null
            is FontRestorePlan.Release -> plan.decision
            is FontRestorePlan.CheckCurrent -> plan.decide(current)
        }
    return when (decision) {
        FontOwnershipDecision.Unchanged -> null
        is FontOwnershipDecision.Retain ->
            StudioFontReleasePlan(decision.record, preservedManualPreferences = decision.changedManagedPreferences)
        is FontOwnershipDecision.Write -> planBaselineRestore(surface, current, decision.target)
    }
}

private fun planBaselineRestore(
    surface: FontSurface,
    current: FontSnapshot,
    baseline: FontSnapshot,
): StudioFontReleasePlan? {
    if (current == baseline) return StudioFontReleasePlan(null, restored = baseline)
    if (surface == FontSurface.EDITOR && current is FontSnapshot.Explicit && baseline == FontSnapshot.Inherited) {
        return StudioFontReleasePlan(null, restored = baseline, inheritedEditorBefore = current)
    }
    if (current !is FontSnapshot.Explicit || baseline !is FontSnapshot.Explicit) return null
    val fields = fontTarget(surface, current.preferences, baseline.preferences)
    return StudioFontReleasePlan(null, baseline, fields)
}

private fun fontTarget(
    surface: FontSurface,
    before: FontData,
    target: FontData,
): StudioFontFieldTarget? {
    val fields = FontPreferenceField.entries.filterTo(linkedSetOf()) { !it.matches(before, target) }
    return if (fields.isEmpty()) null else StudioFontFieldTarget(surface, fields, target)
}
