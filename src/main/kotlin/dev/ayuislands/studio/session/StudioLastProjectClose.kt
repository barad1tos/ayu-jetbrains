package dev.ayuislands.studio.session

import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.migration.StudioFieldMapping
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptedAppearance
import dev.ayuislands.studio.model.StudioAccentContinuation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectiveContinuation
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.runtime.rebindRotationOwner
import java.util.UUID

/** An accepted appearance and its observed effective accent, captured when the last project closes. */
internal data class StudioLastProjectClose(
    val owner: RuntimeOwner,
    val global: TargetObservation,
    val documentRevision: Long,
    val accent: StudioAccentContinuation?,
)

internal fun planLastProjectClose(
    document: StudioDocument,
    request: StudioLastProjectClose,
    operation: UUID,
): ProjectMetadataPlan {
    val source = request.owner
    if (source.target !is StudioTarget.Project ||
        request.global.target != StudioTarget.Global ||
        request.global.presence != TargetPresence.ACTIVE
    ) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    }

    val runtime = document.runtime
    if (runtime.effectiveContinuation?.source == source) return ProjectMetadataPlan.Unchanged
    if (runtime.rotation != null && runtime.rotation.owner != source) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val outgoing = StudioTargets.current(document, source.target)
    if (document.header.revision != request.documentRevision || outgoing?.revision != source.appearanceRevision) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }

    val requested = StudioFieldMapping.copyAppearance(outgoing.appearance)
    val global = StudioTarget.Global
    val current = AcceptedAppearance(requested, document.currents.global.revision + 1, source = null)
    val continuation = StudioEffectiveContinuation(source, requested, request.accent)
    val rotationOwner = RuntimeOwner(global, current.revision)
    val nextRuntime = rebindRotationOwner(runtime, source, rotationOwner).copy(effectiveContinuation = continuation)
    val header = document.header.copy(revision = document.header.revision + 1, transactionId = operation.toString())
    return ProjectMetadataPlan.Commit(
        global,
        StudioTargets.replace(document, global, current).copy(header = header, runtime = nextRuntime),
    )
}
