package dev.ayuislands.studio.runtime

import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumeInput
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.model.RotationApplyPlan
import dev.ayuislands.studio.model.StudioRuntimeState

/** Classify merged changes so reverted edits and later edits to other fields cannot change the timing. */
internal fun rotationAcceptanceOrigin(
    previous: RotationResumeInput,
    proposed: RotationResumeInput,
    fullProfile: Boolean,
): RotationAcceptanceOrigin? =
    when {
        fullProfile -> RotationAcceptanceOrigin.PROFILE_ACTIVATION
        previous == proposed -> null
        !previous.intent.enabled && proposed.intent.enabled -> RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE
        previous.intent != proposed.intent -> RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT
        else -> RotationAcceptanceOrigin.LOCAL_APPEARANCE_EDIT
    }

/** Keep accepted rotation history attached to the same Current after an unrelated edit. */
internal fun rebindRotationOwner(
    runtime: StudioRuntimeState,
    previous: RuntimeOwner,
    current: RuntimeOwner,
): StudioRuntimeState {
    val rotation = runtime.rotation ?: return runtime
    if (rotation.owner != previous) return runtime
    val output = rotation.output?.let { if (it.owner == previous) it.copy(owner = current) else it }
    val retry =
        rotation.retry?.let {
            if (it.candidate.owner == previous) it.copy(candidate = it.candidate.copy(owner = current)) else it
        }
    return runtime.copy(rotation = rotation.copy(owner = current, output = output, retry = retry))
}

/** Carry accepted history across a non-step edit, invalidating obsolete work at the new owner. */
internal fun applyRotationResume(
    runtime: StudioRuntimeState,
    rotation: RotationApplyPlan,
    before: RotationRuntimeCheckpoint,
): StudioRuntimeState {
    val resume =
        when (val timing = rotation.resume) {
            RotationResumePlan.Preserve -> return runtime
            is RotationResumePlan.Off -> RotationResume.KeepDeadline
            is RotationResumePlan.Reconcile -> timing.resume
        }
    val updated = rebindRotationOwner(runtime.copy(rotation = before), rotation.previous, rotation.owner)
    val checkpoint = checkNotNull(updated.rotation)
    val fullProfile = rotation.origin == RotationAcceptanceOrigin.PROFILE_ACTIVATION
    val keepsRetry = rotation.origin == RotationAcceptanceOrigin.LOCAL_APPEARANCE_EDIT && rotation.intent.enabled
    return updated.copy(
        rotation =
            checkpoint.copy(
                output = checkpoint.output.takeUnless { fullProfile },
                resume = resume,
                retry = checkpoint.retry.takeIf { keepsRetry },
            ),
        effectiveContinuation = updated.effectiveContinuation.takeUnless { fullProfile },
    )
}
