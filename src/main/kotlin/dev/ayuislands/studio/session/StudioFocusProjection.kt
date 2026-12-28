package dev.ayuislands.studio.session

import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.RotationHandoffKind
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumeChange
import dev.ayuislands.rotation.RotationResumeInput
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.rotation.planRotationResume
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.AcceptedAppearance
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.runtime.RotationReadbackContext
import dev.ayuislands.studio.runtime.rotationInput
import java.util.UUID

internal data class StudioFocusProjection(
    val reapplyAccepted: Boolean = false,
    val limitations: StudioList<EffectLimitation> = StudioList(emptyList()),
    val syncAppearance: Boolean = false,
    val observedThemes: StudioList<String> = StudioList(emptyList()),
)

internal fun awaitsAppearance(
    reapply: Boolean,
    previous: StudioTarget?,
    target: StudioTarget,
    entitlement: LicenseEntitlement?,
): Boolean {
    if (!reapply) return false
    if (entitlement == null) return target is StudioTarget.Project && target != previous
    return previous == null && entitlement == LicenseEntitlement.UNKNOWN
}

internal fun Submission<ApplyExecution>.canRetryAppearanceRefresh(): Boolean =
    when (this) {
        is Submission.Blocked ->
            reason == AcceptanceBlock.TARGET_UNAVAILABLE || reason == AcceptanceBlock.TARGET_REPLACED
        is Submission.StoreUnavailable -> issue == StoreIssue.IO
        is Submission.Admitted -> {
            val failure = result.failure
            val lostDuringEffects = (failure as? ApplyFailure.Effects)?.result == OwnerApply.LeaseLost
            result.settlement == ApplySettlement.NotAccepted && (failure == ApplyFailure.LeaseLost || lostDuringEffects)
        }
        else -> false
    }

internal fun Submission<ApplyExecution>.appearanceRefreshProblem(): String? =
    when (this) {
        Submission.NoChanges -> null
        is Submission.Blocked -> reason.name
        is Submission.StoreUnavailable -> issue.name
        is Submission.Admitted -> {
            if (result.settlement is ApplySettlement.Accepted) {
                null
            } else {
                result.failure?.javaClass?.simpleName ?: result.settlement.javaClass.simpleName
            }
        }
        else -> javaClass.simpleName
    }

/** Project the latest accepted appearance and transfer rotation ownership when focus changes. */
internal fun planFocusHandoff(
    document: StudioDocument,
    previous: RotationReadbackContext,
    incoming: RotationReadbackContext,
    operation: UUID,
    projection: StudioFocusProjection = StudioFocusProjection(),
): AcceptancePlan {
    if (incoming.target.presence != TargetPresence.ACTIVE) {
        return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    }
    val destination = incoming.target.target
    // A project keeps its lifetime generation when focus returns to it.
    if (incoming.serviceGeneration != previous.serviceGeneration) {
        return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val selection =
        StudioTargets.current(document, destination)
            ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    val checkpoint = document.runtime.rotation
    val owner = incoming.rotationOwner(selection)
    val sameOwner = owner == checkpoint?.owner || (checkpoint == null && previous.target.target == destination)
    val system = document.shared.system
    val syncAppearance = projection.syncAppearance && StudioThemeEditing.followsAppearance(system)
    if (sameOwner && !projection.reapplyAccepted && !syncAppearance) return AcceptancePlan.NoChanges
    val runtime =
        if (sameOwner) {
            document.runtime
        } else {
            val previousSelection =
                StudioTargets.current(document, previous.target.target)
                    ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            if (checkpoint != null && checkpoint.owner != previous.rotationOwner(previousSelection)) {
                return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
            }
            val policy = document.shared.systemAccentPolicy
            val rotation =
                checkpoint?.handoff(
                    owner,
                    previous.rotationInput(previousSelection.appearance, policy),
                    incoming.rotationInput(selection.appearance, policy),
                )
            document.runtime.copy(rotation = rotation, effectiveContinuation = null)
        }
    val header = document.header
    val preservedSystem = StudioThemeEditing.rememberNativeSelections(system, projection.observedThemes)
    val requested = StudioEffectPolicy.focusRoute(selection.appearance, syncAppearance)
    val applicableLimitations = projection.limitations.filter { it.owner in requested.owners }
    return AcceptancePlan.Commit(
        target = destination,
        document =
            document.copy(
                header = header.copy(revision = header.revision + 1, transactionId = operation.toString()),
                shared = document.shared.copy(system = preservedSystem),
                runtime = runtime,
            ),
        route = StudioApplyPreflight.allowedRoute(requested, applicableLimitations),
        limitations = StudioList(applicableLimitations),
        native = StudioList(emptyList()),
        lease = AcceptanceLease(header.revision, incoming.target.generation, incoming.capabilityRevision),
        rotation = null,
        trigger = AcceptanceTrigger.FOCUS_HANDOFF,
    )
}

private fun RotationReadbackContext.rotationOwner(selection: AcceptedAppearance) =
    RuntimeOwner(target.target, selection.revision)

internal fun RotationReadbackContext.matchesFocusLease(other: RotationReadbackContext): Boolean =
    target == other.target &&
        serviceGeneration == other.serviceGeneration &&
        capabilityRevision == other.capabilityRevision

internal fun qualifyFocus(
    document: StudioDocument,
    expected: RotationReadbackContext,
    observe: () -> RotationReadbackContext?,
): () -> Boolean {
    val appearance = requireNotNull(StudioTargets.current(document, expected.target.target)).appearance
    val policy = document.shared.systemAccentPolicy
    val availability = expected.rotationInput(appearance, policy).availability
    return {
        val latest = observe()
        latest != null &&
            latest.matchesFocusLease(expected) &&
            latest.rotationInput(appearance, policy).availability == availability
    }
}

private fun RotationRuntimeCheckpoint.handoff(
    owner: RuntimeOwner,
    previous: RotationResumeInput,
    incoming: RotationResumeInput,
): RotationRuntimeCheckpoint {
    val handoff = RotationResumeChange.Handoff(RotationHandoffKind.FOCUS)
    val next =
        when (val timing = planRotationResume(resume, previous, incoming, handoff)) {
            is RotationResumePlan.Off -> RotationResume.KeepDeadline
            is RotationResumePlan.Reconcile -> timing.resume
            RotationResumePlan.Preserve -> resume
        }
    return copy(owner = owner, resume = next, output = null, retry = null)
}
