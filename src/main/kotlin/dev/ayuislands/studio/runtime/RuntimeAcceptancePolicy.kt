package dev.ayuislands.studio.runtime

import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.model.StudioRuntimeState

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
