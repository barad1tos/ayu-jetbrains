package dev.ayuislands.studio.runtime

import dev.ayuislands.rotation.RotationRuntimeCommand
import dev.ayuislands.rotation.RotationRuntimeSnapshot
import dev.ayuislands.rotation.RotationStepInputs
import dev.ayuislands.rotation.RotationStepPlan
import dev.ayuislands.rotation.RotationStepPlanner
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioGlowSelection
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.PendingJournal
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.rotationEffectOwners
import dev.ayuislands.studio.session.StudioTargets

/** Reserve the frozen candidate before the caller can write any of its native effects. */
internal fun prepareRotationStep(
    store: StudioAppearanceStore,
    request: RotationRuntimeCommand.StepDue,
    current: RotationRuntimeSnapshot,
    lease: AcceptanceLease,
    attempt: RotationStepAttempt,
): RotationStepAdmission {
    if (request.source != current) return RotationStepAdmission.Stale
    val accepted =
        when (val load = store.load()) {
            is StoreLoad.Ready -> load.document
            is StoreLoad.ReadOnly -> return RotationStepAdmission.StoreUnavailable(load.issue)
            is StoreLoad.Recovering -> return RotationStepAdmission.StoreUnavailable(StoreIssue.RECOVERY_REQUIRED)
            StoreLoad.Empty -> return RotationStepAdmission.Stale
        }
    if (accepted.header.revision != lease.documentRevision || accepted.runtime.rotation != current.checkpoint) {
        return RotationStepAdmission.Stale
    }
    val checkpoint = current.checkpoint
    val variant = current.availability.takeIf { it.pauseReasons.isEmpty() }?.variant
    val inputs = RotationStepInputs(checkpoint.owner, current.intent, variant)
    return when (val step = RotationStepPlanner.planStep(checkpoint, inputs, attempt.operationId, attempt.randomHex)) {
        is RotationStepPlan.Ready -> {
            val context = RotationStepContext(checkpoint, inputs, lease, current.generation.service)
            val work = RotationStepWork(attempt.operationId, step.candidate, context)
            prepareRotationEffects(store, accepted, work)
        }
        is RotationStepPlan.RandomRequired -> RotationStepAdmission.NeedsRandom(step)
        is RotationStepPlan.Blocked -> RotationStepAdmission.Blocked(step.reason)
    }
}

private fun prepareRotationEffects(
    store: StudioAppearanceStore,
    accepted: StudioDocument,
    work: RotationStepWork,
): RotationStepAdmission {
    val header =
        accepted.header.copy(
            revision = accepted.header.revision + 1,
            transactionId = work.operationId.toString(),
        )
    val recovery =
        RecoveryPlan(
            target = work.context.checkpoint.owner.target,
            owners = rotationEffectOwners,
            rotationStep = work.candidate,
            purpose = RecoveryPurpose.RotationStep(work.operationId),
        )
    return when (val prepared = store.prepare(accepted.header.revision, accepted.copy(header = header), recovery)) {
        is PrepareResult.Prepared -> RotationStepAdmission.Prepared(RotationStepPhase.Preparing(work), prepared.journal)
        is PrepareResult.Rejected -> RotationStepAdmission.StoreUnavailable(prepared.issue, prepared.attemptedJournal)
    }
}

internal fun RotationReadbackContext.qualifiesRotation(
    captured: RotationStepContext,
    document: StudioDocument,
): Boolean {
    val owner = captured.checkpoint.owner.target
    val expected = TargetObservation(owner, captured.lease.targetGeneration, TargetPresence.ACTIVE)
    if (target != expected) return false
    if (capabilityRevision != captured.lease.capabilityRevision || serviceGeneration != captured.serviceGeneration) {
        return false
    }
    val accepted = StudioTargets.current(document, target.target) ?: return false
    val current = rotationInput(accepted.appearance, document.shared.systemAccentPolicy)
    return current.availability.pauseReasons.isEmpty() &&
        current.availability.variant == captured.inputs.eligibleVariant
}

internal fun PendingJournal.rotationEffectPlan(work: RotationStepWork): AcceptancePlan.Commit =
    AcceptancePlan.Commit(
        target = recovery.target,
        document =
            candidate.copy(
                runtime = candidate.runtime.projectRotationOutput(work.context.checkpoint, work.candidate),
            ),
        route =
            StudioEffectRoute(
                owners = recovery.owners,
                glow = StudioGlowSelection(dependencies = StudioList(listOf(GlowDependency.ACCENT))),
            ),
        limitations = recovery.limitations,
        native = StudioList(emptyList()),
        lease = work.context.lease,
        rotation = null,
        trigger = AcceptanceTrigger.ROTATION_STEP,
    )
