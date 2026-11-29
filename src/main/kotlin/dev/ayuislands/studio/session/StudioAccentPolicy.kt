package dev.ayuislands.studio.session

import dev.ayuislands.accent.LanguageDetectionRules
import dev.ayuislands.rotation.RotationIntent
import dev.ayuislands.rotation.RotationResumeInput
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.settings.mappings.toStoredDouble
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.SystemAccentPolicy

/** Global compatibility policy gates the profile choice without replacing it. */
internal object StudioAccentPolicy {
    data class RotationPreferences(
        val intent: RotationIntent,
        val followsSystem: Boolean,
    )

    fun followsSystem(
        appearance: AppearanceSnapshot,
        policy: SystemAccentPolicy,
    ): Boolean =
        when (policy) {
            SystemAccentPolicy.FORCE_ON -> true
            SystemAccentPolicy.FORCE_OFF -> false
            SystemAccentPolicy.BY_PROFILE -> appearance.accentValue("followSystemAccent") == RawValue.BooleanValue(true)
        }

    fun rotationInput(
        appearance: AppearanceSnapshot,
        policy: SystemAccentPolicy,
        observed: RotationAvailabilityObservation,
    ): RotationResumeInput {
        val preferences = rotationPreferences(appearance, policy)
        val availability = observed.current
        val confirmed = availability.copy(entitlement = observed.lastConfirmedEntitlement)
        val effective = availability.retainDefinitiveEntitlement(confirmed)
        return RotationResumeInput(
            preferences.intent,
            effective.copy(effectiveFollowSystem = preferences.followsSystem),
        )
    }

    fun rotationPreferences(
        appearance: AppearanceSnapshot,
        policy: SystemAccentPolicy,
    ): RotationPreferences {
        val interval = appearance.accentValue("accentRotationIntervalHours") as RawValue.Integer
        return RotationPreferences(
            intent =
                RotationIntent(
                    enabled = (appearance.accentValue("accentRotationEnabled") as RawValue.BooleanValue).value,
                    modeRaw = (appearance.accentValue("accentRotationMode") as? RawValue.Text)?.value,
                    intervalHoursRaw = interval.value,
                ),
            followsSystem = followsSystem(appearance, policy),
        )
    }

    /** A manual swatch replaces the generated accent for the same variant only. */
    fun clearSupersededRotationOutput(
        checkpoint: RotationRuntimeCheckpoint,
        before: AppearanceSnapshot,
        after: AppearanceSnapshot,
        reapply: List<FieldAddress>,
    ): RotationRuntimeCheckpoint {
        val output = checkpoint.output ?: return checkpoint
        if (output.owner != checkpoint.owner) return checkpoint
        val previous = StudioAccentEditing.stored(before, output.variant)
        val selected = StudioAccentEditing.stored(after, output.variant)
        val replacesOutput = previous != selected || StudioAccentEditing.reapplies(after, output.variant, reapply)
        return if (replacesOutput) checkpoint.copy(output = null) else checkpoint
    }

    /** Existing language weights need reclassification only when the mapping keys or effective rules change. */
    fun reclassifiesLanguage(
        before: StudioFields,
        after: StudioFields,
    ): Boolean {
        if (before.records == after.records) return false
        val previous = before.records.associate { it.key.name to it.value }
        val proposed = after.records.associate { it.key.name to it.value }
        return languageKeys(previous) != languageKeys(proposed) || rules(previous) != rules(proposed)
    }

    private fun languageKeys(values: Map<String, RawValue>): Set<String> =
        (values.getValue("languageAccents") as RawValue.OrderedMap).entries.map { it.key }.toSet()

    private fun rules(values: Map<String, RawValue>): LanguageDetectionRules.ResolutionPolicy =
        LanguageDetectionRules.ResolutionPolicy.fromStored(
            number(values.getValue("dominanceThreshold")),
            number(values.getValue("dominanceMarginRatio")),
            number(values.getValue("dominanceFloor")),
            number(values.getValue("tiebreakMinShare")),
        )

    private fun number(value: RawValue): Double = Float.fromBits((value as RawValue.FloatBits).bits).toStoredDouble()

    private fun AppearanceSnapshot.accentValue(name: String): RawValue =
        accent.records.single { it.key.name == name }.value
}
