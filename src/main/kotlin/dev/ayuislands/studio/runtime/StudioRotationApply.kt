package dev.ayuislands.studio.runtime

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationCompletionPlan
import dev.ayuislands.rotation.RotationOutput
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RotationStepBlock
import dev.ayuislands.rotation.RotationStepInputs
import dev.ayuislands.rotation.RotationStepPlan
import dev.ayuislands.rotation.RotationStepPlanner
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RotationApplyPlan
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
) {
    fun prepare(
        plan: AcceptancePlan.Commit,
        operationId: UUID,
    ): RotationApplyPreparation {
        val rotation = plan.rotation ?: return RotationApplyPreparation.Ready(plan)
        val timing = rotation.resume as? RotationResumePlan.Reconcile ?: return RotationApplyPreparation.Ready(plan)
        if (!timing.requestsStep(rotation.origin) || EffectOwner.ACCENT !in plan.route.owners) {
            return RotationApplyPreparation.Ready(plan)
        }
        val runtime = plan.document.runtime
        val before =
            runtime.rotation ?: if (rotation.origin == RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE) {
                RotationRuntimeCheckpoint(rotation.previous, sequenceCursorRaw = 0, successfulStepSerial = 0)
            } else {
                null
            }
        if (before == null || before.owner != rotation.previous) {
            return RotationApplyPreparation.Blocked(RotationStepBlock.OWNER_CHANGED)
        }
        val checkpoint = before.copy(owner = rotation.owner, retry = null)
        val inputs = rotation.inputs(timing.availability.variant)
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
                val candidate =
                    runtime.copy(
                        rotation = checkpoint.copy(output = RotationOutput(frozen.owner, frozen.variant, frozen.hex)),
                        effectiveContinuation = runtime.effectiveContinuation?.copy(accent = null),
                    )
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
        val candidate = rotation.candidate ?: return null
        val checkpoint = requireNotNull(plan.document.runtime.rotation)
        return RotationStepPlanner.planCompletion(checkpoint, rotation.inputs(candidate.variant), candidate, wallTime())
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
