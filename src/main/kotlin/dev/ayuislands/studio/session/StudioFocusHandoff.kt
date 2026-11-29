package dev.ayuislands.studio.session

import dev.ayuislands.rotation.RotationHandoffKind
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumeChange
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.rotation.planRotationResume
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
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
    if (incoming.serviceGeneration != previous.serviceGeneration || target.generation <= previous.target.generation) {
        return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val current =
        StudioTargets.current(document, target.target)
            ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    val checkpoint = document.runtime.rotation ?: return AcceptancePlan.Blocked(AcceptanceBlock.ROTATION_REFRESH)
    val owner = RuntimeOwner(target.target, current.revision)
    if (owner == checkpoint.owner) return AcceptancePlan.NoChanges

    val outgoing =
        StudioTargets.current(document, previous.target.target)
            ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    if (checkpoint.owner != RuntimeOwner(previous.target.target, outgoing.revision)) {
        return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val policy = document.shared.systemAccentPolicy
    val timing =
        planRotationResume(
            checkpoint.resume,
            previous.rotationInput(outgoing.appearance, policy),
            incoming.rotationInput(current.appearance, policy),
            RotationResumeChange.Handoff(RotationHandoffKind.FOCUS),
        )
    val resume =
        when (timing) {
            is RotationResumePlan.Off -> RotationResume.KeepDeadline
            is RotationResumePlan.Reconcile -> timing.resume
            RotationResumePlan.Preserve -> checkpoint.resume
        }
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
                        rotation = checkpoint.copy(owner = owner, resume = resume, output = null, retry = null),
                        effectiveContinuation = null,
                    ),
            ),
        route = StudioEffectPolicy.allowedRoute(requested, applicableLimitations),
        limitations = StudioList(applicableLimitations),
        native = StudioList(emptyList()),
        lease = AcceptanceLease(header.revision, target.generation, incoming.capabilityRevision),
        rotation = null,
    )
}
