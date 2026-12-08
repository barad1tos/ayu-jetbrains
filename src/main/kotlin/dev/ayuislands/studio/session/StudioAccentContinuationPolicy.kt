package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.studio.fields.StudioFieldValues
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.ApplyCandidate
import dev.ayuislands.studio.model.DraftIntent
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.SharedPreferences
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectiveContinuation
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence

/** Retain the no-project accent until the accepted intent replaces its source. */
internal object StudioAccentContinuationPolicy {
    fun retainedColor(
        document: StudioDocument,
        target: StudioTarget,
        variant: AyuVariant?,
    ): AccentHex? = AccentHex.of(retainedAccent(document, target, variant)?.hex)

    fun retainedAccent(
        document: StudioDocument,
        target: StudioTarget,
        variant: AyuVariant?,
    ): ResolvedAccent? {
        if (target != StudioTarget.Global) return null
        val held = document.runtime.effectiveContinuation?.accent ?: return null
        if (held.variant != variant) return null
        val color = AccentHex.of(held.resolved.hex) ?: return null
        return held.resolved.copy(hex = color.value)
    }

    fun afterApply(
        before: StudioDocument,
        candidate: ApplyCandidate.Ready,
        observed: TargetObservation,
    ): StudioEffectiveContinuation? {
        val continuation = candidate.document.runtime.effectiveContinuation ?: return null
        if (observed.target != StudioTarget.Global || observed.presence != TargetPresence.ACTIVE) return continuation
        if (candidate.draft.tracking.intent == DraftIntent.FULL_PROFILE) return null
        val accent = continuation.accent ?: return continuation
        val after = candidate.document
        val policy = after.shared.systemAccentPolicy
        val previous = before.currents.global.appearance
        val current = after.currents.global.appearance
        val sourceChanged =
            before.shared.systemAccentPolicy != policy ||
                (accent.variant == null && externalAccentChanged(before.shared.plugins, after.shared.plugins))
        val reapply = StudioAcceptanceMerge.reappliedFields(candidate.draft, current)
        val colorChanged = replacesAccent(previous, current, reapply, accent.variant, policy)
        val dependencyChanged =
            accent.dependencies.any { input ->
                sharedValue(before.shared, input.address) != sharedValue(after.shared, input.address)
            }
        return if (sourceChanged || colorChanged || dependencyChanged) {
            continuation.copy(accent = null)
        } else {
            continuation
        }
    }

    private fun externalAccentChanged(
        before: StudioFields,
        after: StudioFields,
    ): Boolean {
        val previous = StudioPluginsEditing.settings(before)
        val current = StudioPluginsEditing.settings(after)
        return previous.externalAccentSource != current.externalAccentSource ||
            previous.externalAccent != current.externalAccent
    }

    fun replacesAccent(
        before: AppearanceSnapshot,
        after: AppearanceSnapshot,
        reapply: List<FieldAddress>,
        variant: AyuVariant?,
        policy: SystemAccentPolicy,
    ): Boolean {
        val followsSystem = StudioAccentPolicy.followsSystem(after, policy)
        if (StudioAccentPolicy.followsSystem(before, policy) != followsSystem) return true
        if (variant == null || followsSystem) return false
        return StudioAccentEditing.reapplies(after, variant, reapply) ||
            StudioAccentEditing.stored(before, variant) != StudioAccentEditing.stored(after, variant)
    }

    private fun sharedValue(
        preferences: SharedPreferences,
        address: FieldAddress,
    ): FieldValue? =
        sequenceOf(preferences.mappings, preferences.system, preferences.plugins)
            .flatMap { it.records.asSequence() }
            .firstOrNull { it.key == address.field }
            ?.let { StudioFieldValues.value(it, address.part) }
}
