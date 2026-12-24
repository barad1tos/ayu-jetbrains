package dev.ayuislands.studio.ui

import dev.ayuislands.studio.model.CatalogIntent
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftIntent
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProfileChange
import dev.ayuislands.studio.model.StudioProfileChoice
import dev.ayuislands.studio.model.StudioProfileKind
import dev.ayuislands.studio.model.StudioProfileLabel
import dev.ayuislands.studio.model.StudioProfileRow
import dev.ayuislands.studio.model.StudioProfileView
import dev.ayuislands.studio.session.StudioApplyCandidate

private const val SHORT_ID_LENGTH = 8

internal fun ProfileId.shortLabel(): String = value.substringAfter(':').take(SHORT_ID_LENGTH)

internal fun availableProfiles(
    document: StudioDocument,
    work: SessionWork,
): List<ProfileDefinition> =
    document.catalog + work.catalog.filterIsInstance<CatalogIntent.Create>().map { it.definition }

internal class StudioProfilePresentation(
    private val document: StudioDocument,
    private val work: SessionWork,
    private val currentDraft: DraftId,
    private val restoredDrafts: Set<DraftId>,
    private val activeProfile: ProfileId?,
) {
    fun view(
        preview: PreviewMode,
        isEditable: Boolean,
        isBusy: Boolean,
    ): StudioProfileView {
        val intents = work.catalog.groupBy(CatalogIntent::profileId)
        val profiles =
            availableProfiles(document, work).map { definition ->
                ProfileRowData(definition, intents[definition.id].orEmpty())
            }
        val active = profiles.singleOrNull { it.definition.id == activeProfile }
        val currentName = active?.definition?.name ?: "Current appearance"
        val names = profiles.groupingBy { it.displayName }.eachCount()
        val detached = work.drafts.filter { it.isDetached() }
        val pendingNames = profiles.associate { it.definition.id to it.pendingName }
        val detachedNames = detached.groupingBy { with(it) { pendingNames[source?.id] ?: sourceName } }.eachCount()
        val rows =
            buildList {
                add(
                    StudioProfileRow(
                        StudioProfileChoice.Draft(currentDraft),
                        StudioProfileLabel(currentName, active?.pendingName, active?.let { "Working copy" }),
                        StudioProfileKind.DETACHED,
                        StudioList(emptyList()),
                        isCurrent = true,
                        isEnabled = isEditable,
                    ),
                )
                profiles.mapTo(this) {
                    it.row(names.getValue(it.displayName) > 1, it.definition.id == activeProfile, isEditable)
                }
                detached.mapTo(this) { draft ->
                    val pendingName = pendingNames[draft.source?.id]
                    val duplicateName = detachedNames.getValue(pendingName ?: draft.sourceName) > 1
                    StudioProfileRow(
                        StudioProfileChoice.Draft(draft.id),
                        draft.detachedLabel(pendingName, duplicateName),
                        StudioProfileKind.DETACHED,
                        StudioList(emptyList()),
                        isCurrent = false,
                        isEnabled = isEditable,
                    )
                }
            }
        val (id, source) = work.drafts.single { it.id == work.selected }
        val choice =
            if (id == currentDraft || source == null || detached.any { it.id == id }) {
                StudioProfileChoice.Draft(id)
            } else {
                StudioProfileChoice.Profile(source.id)
            }
        return StudioProfileView(
            StudioList(rows),
            choice,
            currentName,
            preview,
            !isBusy,
            StudioApplyCandidate.hasPending(work),
        )
    }

    private fun DraftRecord.isDetached(): Boolean {
        val restoredEdits = id in restoredDrafts && tracking.intent != DraftIntent.FULL_PROFILE
        return id != currentDraft && (source == null || restoredEdits)
    }

    private fun DraftRecord.detachedLabel(
        pendingName: String?,
        duplicate: Boolean,
    ): StudioProfileLabel =
        StudioProfileLabel(
            sourceName ?: "Draft without a saved profile",
            pendingName,
            qualifier = if (duplicate) id.value.take(SHORT_ID_LENGTH) else null,
        )
}

private class ProfileRowData(
    val definition: ProfileDefinition,
    private val intents: List<CatalogIntent>,
) {
    val pendingName = intents.filterIsInstance<CatalogIntent.Rename>().singleOrNull()?.name
    val displayName = pendingName ?: definition.name

    fun row(
        duplicate: Boolean,
        current: Boolean,
        enabled: Boolean,
    ): StudioProfileRow {
        val factory = definition is ProfileDefinition.Factory
        val kind = if (factory) StudioProfileKind.FACTORY else StudioProfileKind.USER
        val qualifier =
            if (duplicate) {
                val label = if (factory) "Factory" else "User"
                "$label · ${definition.id.shortLabel()}"
            } else {
                null
            }
        val changes =
            intents.map {
                when (it) {
                    is CatalogIntent.Create -> StudioProfileChange.CREATE
                    is CatalogIntent.Update -> StudioProfileChange.UPDATE
                    is CatalogIntent.Rename -> StudioProfileChange.RENAME
                    is CatalogIntent.Delete -> StudioProfileChange.DELETE
                }
            }
        return StudioProfileRow(
            StudioProfileChoice.Profile(definition.id),
            StudioProfileLabel(definition.name, pendingName, qualifier),
            kind,
            StudioList(changes),
            isCurrent = current,
            isEnabled = enabled && StudioProfileChange.DELETE !in changes,
        )
    }
}
