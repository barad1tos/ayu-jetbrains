package dev.ayuislands.studio.model

import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.RotationAvailability

internal enum class FontAvailability {
    AVAILABLE,
    MISSING_CURATED,
    MISSING_CUSTOM,
    CORRUPTED,
    RESTART_REQUIRED,
    UNCONFIRMED,
}

internal data class FontObservation(
    val requested: StudioFields,
    val availability: FontAvailability,
)

internal data class RotationAvailabilityObservation(
    val current: RotationAvailability,
    val lastConfirmedEntitlement: LicenseEntitlement,
)

internal data class EffectObservation(
    val capabilityRevision: Long,
    val font: FontObservation? = null,
    val limitations: StudioList<EffectLimitation> = StudioList(emptyList()),
    val native: StudioList<NativeSurfaceChange> = StudioList(emptyList()),
    val rotationAvailability: RotationAvailabilityObservation? = null,
)

internal data class NativeSurfaceChange(
    val owner: EffectOwner,
    val identity: String,
    val before: FieldValue,
    val actual: FieldValue,
    val requested: FieldValue,
    val label: String = identity,
)

internal data class NativeResolution(
    val change: NativeSurfaceChange,
    val choice: ConflictChoice,
)

internal data class GlowAvailability(
    val entitlement: LicenseEntitlement,
    val isExternalTheme: Boolean,
)

/** Rechecked before preparing the durable operation and throughout native execution until commit. */
internal data class AcceptanceLease(
    val documentRevision: Long,
    val targetGeneration: Long,
    val capabilityRevision: Long,
    val glowAvailability: GlowAvailability? = null,
)

internal sealed interface ApplyPreflight {
    data class Blocked(
        val reason: AcceptanceBlock,
    ) : ApplyPreflight

    data class Review(
        val items: StudioList<AcceptanceReview>,
    ) : ApplyPreflight

    data class Ready(
        val candidate: ApplyCandidate.Ready,
        val route: StudioEffectRoute,
        val limitations: StudioList<EffectLimitation>,
        val native: StudioList<NativeResolution>,
        val lease: AcceptanceLease,
        val rotationAvailability: RotationAvailabilityObservation?,
    ) : ApplyPreflight
}
