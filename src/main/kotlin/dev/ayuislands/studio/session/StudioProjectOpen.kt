package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.migration.StudioFieldMapping
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceChoices
import dev.ayuislands.studio.model.AcceptedAppearance
import dev.ayuislands.studio.model.SharedPreferences
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import java.util.UUID

internal data class StudioProjectOpen(
    val target: TargetObservation,
    val displayName: String,
    val source: StudioTarget? = null,
    val iconAccent: AccentHex? = null,
)

internal sealed interface ProjectMetadataPlan {
    data object Unchanged : ProjectMetadataPlan

    data class Commit(
        val target: StudioTarget,
        val document: StudioDocument,
    ) : ProjectMetadataPlan

    data class Blocked(
        val reason: AcceptanceBlock,
    ) : ProjectMetadataPlan
}

/** Capture accepted intent for an absent project. Existing records never inherit a later source edit. */
internal fun planProjectOpen(
    document: StudioDocument,
    request: StudioProjectOpen,
    operation: UUID,
): ProjectMetadataPlan {
    val target = request.target.target as? StudioTarget.Project
    if (target == null || target.key.value.isBlank() || request.target.presence == TargetPresence.UNAVAILABLE) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    }
    val shared = projectIconPreferences(document, target.key, request)
    if (StudioTargets.current(document, target) != null) {
        return if (shared == document.shared) {
            ProjectMetadataPlan.Unchanged
        } else {
            projectOpenCommit(document.copy(shared = shared), target, operation)
        }
    }
    if (document.sessions.any { it.target == target } ||
        document.runtime.effectiveContinuation
            ?.source
            ?.target == target
    ) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    }
    val active = document.runtime.rotation?.owner
    val source = request.source ?: active?.target ?: StudioTarget.Global
    val current =
        StudioTargets.current(document, source)
            ?: return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    if (active != null && active != RuntimeOwner(source, current.revision)) {
        return ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
    }
    val appearance = StudioFieldMapping.copyAppearance(current.appearance)
    val project = StudioProjectRecord(target.key, request.displayName, AcceptedAppearance(appearance, 0, null))
    val currents = document.currents.copy(projects = StudioList(document.currents.projects + project))
    return projectOpenCommit(document.copy(currents = currents, shared = shared), target, operation)
}

internal fun canPinStudioProjectIcon(
    document: StudioDocument,
    project: StudioProjectKey,
): Boolean =
    StudioThemeEditing.project(document.shared.system, StudioList(emptyList())).projectIconAccent &&
        StudioMappingsSnapshot(document.shared.mappings, emptyList()).projectAccent(project.value) == null

internal fun didPinProjectIcon(
    document: StudioDocument,
    request: StudioProjectOpen,
    operation: UUID,
): Boolean {
    val color = request.iconAccent ?: return false
    val project = request.target.target as? StudioTarget.Project ?: return false
    return document.header.transactionId == operation.toString() &&
        StudioMappingsSnapshot(document.shared.mappings, emptyList()).projectAccent(project.key.value) == color.value
}

private fun projectIconPreferences(
    document: StudioDocument,
    project: StudioProjectKey,
    request: StudioProjectOpen,
): SharedPreferences {
    val color = request.iconAccent ?: return document.shared
    if (!canPinStudioProjectIcon(document, project)) return document.shared
    val name = request.displayName.ifBlank { project.value.substringAfterLast('/').substringAfterLast('\\') }
    val edit = StudioOverrideEdit.PutProject(project.value, name, color)
    val intents = StudioOverrideEdits.edit(document.shared.mappings, StudioList(emptyList()), edit)
    return StudioSharedMerge.merge(document.shared, intents, AcceptanceChoices(), mutableListOf())
}

private fun projectOpenCommit(
    document: StudioDocument,
    target: StudioTarget.Project,
    operation: UUID,
): ProjectMetadataPlan.Commit {
    val header = document.header.copy(revision = document.header.revision + 1, transactionId = operation.toString())
    return ProjectMetadataPlan.Commit(target, document.copy(header = header))
}
