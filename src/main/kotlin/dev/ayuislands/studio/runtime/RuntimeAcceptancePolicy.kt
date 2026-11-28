package dev.ayuislands.studio.runtime

import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationResumeChange
import dev.ayuislands.rotation.RotationResumeInput
import dev.ayuislands.rotation.RotationResumePlan
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.rotation.planRotationResume
import dev.ayuislands.studio.model.StudioRuntimeState

/** Classify merged changes so reverted edits and later edits to other fields cannot change the timing. */
internal fun planAcceptedRotation(
    previous: RotationResumeInput,
    proposed: RotationResumeInput,
    saved: RotationResume,
    fullProfile: Boolean,
): RotationResumePlan? {
    val origin =
        when {
            fullProfile -> RotationAcceptanceOrigin.PROFILE_ACTIVATION
            previous == proposed -> return null
            !previous.intent.enabled && proposed.intent.enabled -> RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE
            previous.intent != proposed.intent -> RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT
            else -> RotationAcceptanceOrigin.LOCAL_APPEARANCE_EDIT
        }
    return planRotationResume(saved, previous, proposed, RotationResumeChange.Accepted(origin))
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
