package dev.ayuislands.studio.model

import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationCandidate
import dev.ayuislands.rotation.RotationIntent
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RuntimeOwner

internal enum class AcceptanceTrigger {
    USER_APPLY,
    FOCUS_HANDOFF,
    ENTITLEMENT_CHANGE,
    ROTATION_STEP,
    FONT_REMOVAL,
    FONT_SELECTION,
}

internal sealed interface AcceptancePlan {
    data object NoChanges : AcceptancePlan

    data class Blocked(
        val reason: AcceptanceBlock,
    ) : AcceptancePlan

    data class Review(
        val items: StudioList<AcceptanceReview>,
    ) : AcceptancePlan

    /** Complete proposed state; the accepted baseline advances only if this operation commits. */
    data class Commit(
        val target: StudioTarget,
        val document: StudioDocument,
        val route: StudioEffectRoute,
        val limitations: StudioList<EffectLimitation>,
        val native: StudioList<NativeResolution>,
        val lease: AcceptanceLease,
        val rotation: RotationApplyPlan?,
        val trigger: AcceptanceTrigger,
        val requiresActiveTarget: Boolean = route.owners.isNotEmpty(),
    ) : AcceptancePlan
}

internal data class RotationApplyPlan(
    val previous: RuntimeOwner,
    val owner: RuntimeOwner,
    val intent: RotationIntent,
    val origin: RotationAcceptanceOrigin,
    val resume: RotationResumePlan,
    val candidate: RotationCandidate? = null,
)
