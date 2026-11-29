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
    val observation: StudioLastProjectObservation,
    val baseline: StudioDocument,
    val accent: StudioAccentContinuation?,
)

/** The retired project and incoming no-project context from the same lifecycle observation. */
internal data class StudioLastProjectObservation(
    val outgoing: TargetObservation,
    val global: TargetObservation,
)

internal fun planLastProjectClose(
    document: StudioDocument,
    request: StudioLastProjectClose,
    operation: UUID,
): ProjectMetadataPlan {
    val source = request.owner
    val (outgoingObservation, globalObservation) = request.observation
    if (source.target !is StudioTarget.Project || outgoingObservation.target != source.target) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    }
    if (outgoingObservation.presence != TargetPresence.UNAVAILABLE ||
        globalObservation.target != StudioTarget.Global ||
        globalObservation.presence != TargetPresence.ACTIVE
    ) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    }

    val runtime = document.runtime
    if (runtime.effectiveContinuation?.source == source) return ProjectMetadataPlan.Unchanged
    if (runtime.rotation != null && runtime.rotation.owner != source) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val outgoing = StudioTargets.current(document, source.target)
    if (outgoing?.revision != source.appearanceRevision || !document.matchesCloseBaseline(request.baseline)) {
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

private fun StudioDocument.matchesCloseBaseline(baseline: StudioDocument): Boolean =
    copy(
        header = header.copy(revision = baseline.header.revision, transactionId = baseline.header.transactionId),
        auxiliary = auxiliary.copy(ui = baseline.auxiliary.ui),
    ) == baseline
