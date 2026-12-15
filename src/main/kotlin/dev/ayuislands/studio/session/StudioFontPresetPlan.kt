package dev.ayuislands.studio.session

import dev.ayuislands.font.FontApplyOrigin
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontOwnershipDecision
import dev.ayuislands.font.FontOwnershipPolicy
import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontOwnershipStatus
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontRestorePlan
import dev.ayuislands.font.FontSettings
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import dev.ayuislands.studio.model.ConflictChoice
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.NativeSurfaceChange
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
) {
    fun selectedBaselines(settings: FontSettings): Map<FontSurface, StudioFontBaseline> =
        buildMap {
            put(FontSurface.EDITOR, editor)
            val explicitConsole = console as? FontSnapshot.Explicit
            if (settings.applyToConsole && explicitConsole != null) {
                put(FontSurface.CONSOLE, StudioFontBaseline(explicitConsole.preferences))
            }
        }
}

internal fun studioFontConflicts(
    scheme: UUID,
    settings: FontSettings,
    observations: StudioFontObservations,
    ownership: StudioFontOwnership,
): List<NativeSurfaceChange> =
    observations.selectedBaselines(settings).mapNotNull { (surface, baseline) ->
        val owner = StudioFontOwner(scheme, surface)
        val record = ownership.read(owner) ?: return@mapNotNull null
        val actual = baseline.snapshot
        val requested = baseline.requested(surface, settings)
        val needsReview =
            when (record.status) {
                FontOwnershipStatus.OWNED, FontOwnershipStatus.ONE_SHOT -> actual != record.applied
                FontOwnershipStatus.SUSPENDED -> true
                FontOwnershipStatus.RELEASED -> false
            }
        if (!needsReview || actual == requested) return@mapNotNull null
        NativeSurfaceChange(
            owner = EffectOwner.FONT,
            identity = owner.key,
            before = FieldValue.Present(StudioFontOwnershipCodec.snapshotValue(record.applied)),
            actual = FieldValue.Present(StudioFontOwnershipCodec.snapshotValue(actual)),
            requested = FieldValue.Present(StudioFontOwnershipCodec.snapshotValue(requested)),
            label = if (surface == FontSurface.EDITOR) "Editor font" else "Console font",
        )
    }

private fun StudioFontBaseline.requested(
    surface: FontSurface,
    settings: FontSettings,
): FontSnapshot.Explicit =
    FontSnapshot.Explicit(FontOwnershipPolicy.targetPreferences(surface, preferences, settings, settings.fontFamily))

internal fun StudioFontOwnership.planFontPreset(
    scheme: UUID,
    settings: FontSettings,
    observations: StudioFontObservations,
    origin: FontApplyOrigin,
    choices: Map<String, ConflictChoice>,
): StudioFontPresetPlan {
    val records = linkedMapOf<StudioFontOwner, FontOwnershipRecord?>()
    val targets = mutableListOf<StudioFontFieldTarget>()
    var editorOverride: StudioFontModeChange? = null
    var preservedManualPreferences = false
    for ((surface, baseline) in observations.selectedBaselines(settings)) {
        val owner = StudioFontOwner(scheme, surface)
        val target = baseline.requested(surface, settings)
        when (val decision = planFontWrite(read(owner), baseline.snapshot, target, origin, choices[owner.key])) {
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
    val consoleRecord = read(consoleOwner)
    val release =
        if (settings.applyToConsole) {
            suspendInheritedConsole(consoleRecord, observations.console)?.let { records[consoleOwner] = it }
            null
        } else {
            planStudioFontRelease(FontSurface.CONSOLE, consoleRecord, observations.console)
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

private fun planFontWrite(
    existing: FontOwnershipRecord?,
    actual: FontSnapshot,
    target: FontSnapshot.Explicit,
    origin: FontApplyOrigin,
    choice: ConflictChoice?,
): FontOwnershipDecision =
    when (choice) {
        ConflictChoice.KEEP_LATEST -> {
            val reviewed = checkNotNull(existing)
            FontOwnershipDecision.Retain(
                reviewed.copy(status = FontOwnershipStatus.SUSPENDED),
                changedManagedPreferences = reviewed.status == FontOwnershipStatus.OWNED,
            )
        }
        ConflictChoice.USE_MINE -> FontOwnershipPolicy.apply(null, actual, target, origin)
        null -> FontOwnershipPolicy.apply(existing, actual, target, origin)
    }

private fun suspendInheritedConsole(
    record: FontOwnershipRecord?,
    snapshot: FontSnapshot?,
): FontOwnershipRecord? {
    if (record == null || snapshot != FontSnapshot.Inherited) return null
    return when (record.status) {
        FontOwnershipStatus.OWNED, FontOwnershipStatus.ONE_SHOT -> record.copy(status = FontOwnershipStatus.SUSPENDED)
        FontOwnershipStatus.SUSPENDED, FontOwnershipStatus.RELEASED -> null
    }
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
