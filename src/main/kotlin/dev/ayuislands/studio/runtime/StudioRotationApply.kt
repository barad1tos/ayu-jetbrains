package dev.ayuislands.studio.runtime

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.rotation.ExternalCadencePlan
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationCandidate
import dev.ayuislands.rotation.RotationCompletionPlan
import dev.ayuislands.rotation.RotationOutput
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RotationStepBlock
import dev.ayuislands.rotation.RotationStepInputs
import dev.ayuislands.rotation.RotationStepPlan
import dev.ayuislands.rotation.RotationStepPlanner
import dev.ayuislands.rotation.rotationIntervalMillis
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RotationApplyPlan
import dev.ayuislands.studio.model.StudioRuntimeState
import java.util.UUID

internal sealed interface RotationApplyPreparation {
    data class Ready(
        val plan: AcceptancePlan.Commit,
    ) : RotationApplyPreparation

    data class Blocked(
        val reason: RotationStepBlock,
    ) : RotationApplyPreparation
}

/** Freezes a user-requested step for the existing Apply, using the same planner as a scheduled step. */
internal class StudioRotationApply(
    private val wallTime: () -> Long = System::currentTimeMillis,
    private val randomColor: (AyuVariant) -> String = ContrastAwareColorGenerator::generate,
    private val resolveVariant: suspend (
        AcceptancePlan.Commit,
        AyuVariant?,
    ) -> AyuVariant? = { _, current -> current },
) {
    suspend fun prepare(
        plan: AcceptancePlan.Commit,
        operationId: UUID,
    ): RotationApplyPreparation {
        val rotation = plan.rotation ?: return RotationApplyPreparation.Ready(plan)
        if (rotation.resume == RotationResumePlan.Preserve) return RotationApplyPreparation.Ready(plan)
        val runtime = plan.document.runtime
        val step =
            (rotation.resume as? RotationResumePlan.Reconcile)?.takeIf {
                it.requestsStep(rotation.origin) && EffectOwner.ACCENT in plan.route.owners
            }
        val canStartHistory = step == null || rotation.origin == RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE
        val before =
            runtime.rotation ?: if (canStartHistory) {
                RotationRuntimeCheckpoint(rotation.previous, sequenceCursorRaw = 0, successfulStepSerial = 0)
            } else {
                null
            }
        if (before == null || before.owner != rotation.previous) {
            return RotationApplyPreparation.Blocked(RotationStepBlock.OWNER_CHANGED)
        }
        if (step == null) {
            val updated = applyRotationResume(runtime, rotation, before)
            return RotationApplyPreparation.Ready(plan.copy(document = plan.document.copy(runtime = updated)))
        }
        val variant = resolveVariant(plan, step.availability.variant)
        return prepareStep(plan, rotation, before, rotation.inputs(variant), operationId)
    }

    private fun prepareStep(
        plan: AcceptancePlan.Commit,
        rotation: RotationApplyPlan,
        before: RotationRuntimeCheckpoint,
        inputs: RotationStepInputs,
        operationId: UUID,
    ): RotationApplyPreparation {
        val runtime = plan.document.runtime
        val checkpoint = before.copy(owner = rotation.owner, retry = null)
        val proposed = RotationStepPlanner.planStep(checkpoint, inputs, operationId)
        val selected =
            if (proposed is RotationStepPlan.RandomRequired) {
                RotationStepPlanner.planStep(checkpoint, inputs, operationId, randomColor(proposed.variant))
            } else {
                proposed
            }
        return when (selected) {
            is RotationStepPlan.Ready -> {
                val frozen = selected.candidate
                val candidate = runtime.projectRotationOutput(checkpoint, frozen)
                RotationApplyPreparation.Ready(
                    plan.copy(
                        document = plan.document.copy(runtime = candidate),
                        rotation = rotation.copy(candidate = frozen),
                    ),
                )
            }
            is RotationStepPlan.Blocked -> RotationApplyPreparation.Blocked(selected.reason)
            is RotationStepPlan.RandomRequired -> error("A rotation step must use the generated color")
        }
    }

    fun complete(plan: AcceptancePlan.Commit): RotationCompletionPlan? {
        val rotation = plan.rotation ?: return null
        if (rotation.resume == RotationResumePlan.Preserve) return null
        val checkpoint = requireNotNull(plan.document.runtime.rotation)
        val candidate = rotation.candidate
        if (candidate != null) {
            val inputs = rotation.inputs(candidate.variant)
            return RotationStepPlanner.planCompletion(checkpoint, inputs, candidate, wallTime())
        }
        val timing = rotation.resume as? RotationResumePlan.Reconcile
        if (timing?.externalCadence != ExternalCadencePlan.START_AT_ACCEPTANCE) {
            return RotationCompletionPlan.Ready(checkpoint)
        }
        val interval = rotationIntervalMillis(rotation.intent.intervalHoursRaw)
        return when (val scheduled = RotationStepPlanner.planSchedule(checkpoint, interval, wallTime())) {
            is RotationCompletionPlan.Blocked -> scheduled
            is RotationCompletionPlan.Ready ->
                RotationCompletionPlan.Ready(scheduled.checkpoint.copy(resume = timing.resume))
        }
    }

    private fun RotationResumePlan.Reconcile.requestsStep(origin: RotationAcceptanceOrigin): Boolean {
        val requested =
            when (origin) {
                RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE -> RotationResume.ImmediateEnable
                RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT -> RotationResume.ImmediateConfiguration
                else -> return false
            }
        return resume == requested && pauseReasons.isEmpty()
    }

    private fun RotationApplyPlan.inputs(variant: AyuVariant?): RotationStepInputs =
        RotationStepInputs(owner, intent, variant)
}

internal fun StudioRuntimeState.projectRotationOutput(
    checkpoint: RotationRuntimeCheckpoint,
    candidate: RotationCandidate,
): StudioRuntimeState =
    copy(
        rotation = checkpoint.copy(output = RotationOutput(candidate.owner, candidate.variant, candidate.hex)),
        effectiveContinuation = effectiveContinuation?.copy(accent = null),
    )
