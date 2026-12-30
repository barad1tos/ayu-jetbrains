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
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.SharedPreferences
import dev.ayuislands.studio.model.StudioAccentContinuation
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
        val held =
            document.runtime.effectiveContinuation
                ?.accent
                ?.takeIf { it.variant == variant } ?: return null
        val color = AccentHex.of(held.resolved.hex) ?: return null
        return held.resolved.copy(hex = color.value)
    }

    fun editsRetainedSource(
        document: StudioDocument,
        pending: List<SharedIntent>,
    ): Boolean {
        val accent = document.runtime.effectiveContinuation?.accent ?: return false
        if (pending.isEmpty()) return false
        val shared = document.shared
        val draft = shared.copy(mappings = StudioSharedDraft.project(shared.mappings, pending))
        return dependencyChanged(accent, shared, draft)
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
        val proposed = candidate.document.shared
        val policy = proposed.systemAccentPolicy
        val previous = before.currents.global.appearance
        val current = candidate.document.currents.global.appearance
        val sourceChanged =
            before.shared.systemAccentPolicy != policy ||
                (accent.variant == null && externalChoice(before.shared.plugins) != externalChoice(proposed.plugins))
        val reapply = StudioAcceptanceMerge.reappliedFields(candidate.draft, current)
        val colorChanged = replacesAccent(previous, current, reapply, accent.variant, policy)
        return if (sourceChanged || colorChanged || dependencyChanged(accent, before.shared, proposed)) {
            continuation.copy(accent = null)
        } else {
            continuation
        }
    }

    private fun dependencyChanged(
        accent: StudioAccentContinuation,
        before: SharedPreferences,
        after: SharedPreferences,
    ): Boolean =
        accent.dependencies.any { input ->
            sharedValue(before, input.address) != sharedValue(after, input.address)
        }

    private fun externalChoice(fields: StudioFields): Pair<String?, String?> =
        with(StudioPluginsEditing.settings(fields)) { externalAccentSource to externalAccent }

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
