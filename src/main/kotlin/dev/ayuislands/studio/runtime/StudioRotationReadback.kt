package dev.ayuislands.studio.runtime

import com.intellij.openapi.diagnostic.logger
import dev.ayuislands.rotation.RotationResumeInput
import dev.ayuislands.rotation.RotationRuntimeSnapshot
import dev.ayuislands.rotation.RotationTimerGeneration
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioTargets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal typealias RotationContextRefresh =
    suspend (StudioDocument, RotationReadbackContext) -> RotationReadbackContext?

internal data class RotationReadbackContext(
    val target: TargetObservation,
    val capabilityRevision: Long,
    val availability: RotationAvailabilityObservation,
    val serviceGeneration: Long,
)

/** Reads one accepted checkpoint and the live context used by its timer and Apply lease. */
internal class StudioRotationReadback(
    private val store: StudioAppearanceStore,
    private val ioDispatcher: CoroutineDispatcher,
    private val readContext: suspend () -> RotationReadbackContext?,
    private val reportUnavailable: (StoreIssue) -> Unit = ::logUnavailableRotationStore,
    private val refreshContext: RotationContextRefresh = { _, context -> context },
) {
    suspend fun observe(): RotationObservation? {
        val context = readContext() ?: return null
        val loaded = withContext(ioDispatcher) { store.load() }
        val accepted =
            when (loaded) {
                is StoreLoad.Ready -> loaded.document
                is StoreLoad.ReadOnly -> {
                    reportUnavailable(loaded.issue)
                    return null
                }
                StoreLoad.Empty, is StoreLoad.Recovering -> return null
            }
        val refreshed = refreshContext(accepted, context) ?: return null
        if (readContext() != refreshed) return null
        return rotationObservation(accepted, refreshed)
    }
}

private fun logUnavailableRotationStore(issue: StoreIssue) {
    logger<StudioRotationReadback>().warn("Studio rotation store is read-only: $issue")
}

private fun rotationObservation(
    document: StudioDocument,
    context: RotationReadbackContext,
): RotationObservation? {
    val target = context.target
    val accepted = StudioTargets.current(document, target.target) ?: return null
    val checkpoint = document.runtime.rotation ?: return null
    if (checkpoint.owner != RuntimeOwner(target.target, accepted.revision)) return null

    val rotation = context.rotationInput(accepted.appearance, document.shared.systemAccentPolicy)
    return RotationObservation(
        snapshot =
            RotationRuntimeSnapshot(
                checkpoint = checkpoint,
                intent = rotation.intent,
                availability = rotation.availability,
                generation = RotationTimerGeneration(context.serviceGeneration, target.generation),
            ),
        lease = AcceptanceLease(document.header.revision, target.generation, context.capabilityRevision),
    )
}

internal fun RotationReadbackContext.rotationInput(
    appearance: AppearanceSnapshot,
    policy: SystemAccentPolicy,
): RotationResumeInput {
    val observed = availability.current
    val targetValid = observed.targetValid && target.presence == TargetPresence.ACTIVE
    return StudioAccentPolicy.rotationInput(
        appearance,
        policy,
        availability.copy(current = observed.copy(targetValid = targetValid)),
    )
}
