package dev.ayuislands.studio.session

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
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.runtime.RotationReadbackContext
import dev.ayuislands.studio.runtime.rotationInput
import java.util.UUID

/** The outgoing context belongs to the last accepted owner, even if more focus events arrived. */
internal fun planFocusHandoff(
    document: StudioDocument,
    previous: RotationReadbackContext,
    incoming: RotationReadbackContext,
    operation: UUID,
    limitations: StudioList<EffectLimitation>,
): AcceptancePlan {
    val target = incoming.target
    if (target.presence != TargetPresence.ACTIVE) return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    // A project keeps its lifetime generation when focus returns to it.
    if (incoming.serviceGeneration != previous.serviceGeneration) {
        return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val current =
        StudioTargets.current(document, target.target)
            ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    val checkpoint = document.runtime.rotation
    val owner = RuntimeOwner(target.target, current.revision)
    if (owner == checkpoint?.owner || (checkpoint == null && previous.target.target == target.target)) {
        return AcceptancePlan.NoChanges
    }

    val outgoing =
        StudioTargets.current(document, previous.target.target)
            ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    if (checkpoint != null && checkpoint.owner != RuntimeOwner(previous.target.target, outgoing.revision)) {
        return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val policy = document.shared.systemAccentPolicy
    val rotation =
        checkpoint?.handoff(
            owner,
            previous.rotationInput(outgoing.appearance, policy),
            incoming.rotationInput(current.appearance, policy),
        )
    val header = document.header
    val requested = StudioEffectPolicy.focusRoute(current.appearance)
    val applicableLimitations = limitations.filter { it.owner in requested.owners }
    return AcceptancePlan.Commit(
        target = target.target,
        document =
            document.copy(
                header = header.copy(revision = header.revision + 1, transactionId = operation.toString()),
                runtime =
                    document.runtime.copy(
                        rotation = rotation,
                        effectiveContinuation = null,
                    ),
            ),
        route = StudioApplyPreflight.allowedRoute(requested, applicableLimitations),
        limitations = StudioList(applicableLimitations),
        native = StudioList(emptyList()),
        lease = AcceptanceLease(header.revision, target.generation, incoming.capabilityRevision),
        rotation = null,
        trigger = AcceptanceTrigger.FOCUS_HANDOFF,
    )
}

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
    val timing = planRotationResume(resume, previous, incoming, RotationResumeChange.Handoff(RotationHandoffKind.FOCUS))
    val next =
        when (timing) {
            is RotationResumePlan.Off -> RotationResume.KeepDeadline
            is RotationResumePlan.Reconcile -> timing.resume
            RotationResumePlan.Preserve -> resume
        }
    return copy(owner = owner, resume = next, output = null, retry = null)
}
