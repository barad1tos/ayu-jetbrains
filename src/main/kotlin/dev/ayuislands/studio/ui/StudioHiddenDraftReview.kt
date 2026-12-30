package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogIntent
import dev.ayuislands.studio.model.CatalogStage
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.session.StudioCatalogPolicy
import dev.ayuislands.studio.session.StudioDraftPolicy
import java.awt.Component
import java.util.UUID

internal class StudioReviewDialogs(
    val parent: Component,
    val chooseDraft: HiddenDraftPrompt,
    val nameProfile: StudioProfileNamePrompt,
    val chooseConflicts: PersistedConflictPrompt,
    val onDiscarded: (DraftId) -> Unit = {},
)

internal sealed interface HiddenDraftResolution {
    val work: SessionWork

    data class Edit(
        override val work: SessionWork,
    ) : HiddenDraftResolution

    data class Stage(
        override val work: SessionWork,
    ) : HiddenDraftResolution
}

internal fun resolveHiddenDraft(
    dialogs: StudioReviewDialogs,
    document: StudioDocument,
    work: SessionWork,
    reported: List<AcceptanceReview.HiddenDraft>,
): HiddenDraftResolution? {
    if (reported.isEmpty()) return null
    val ids = reported.map(AcceptanceReview.HiddenDraft::draft).toSet()
    val drafts = work.drafts.filter { it.id in ids }
    if (drafts.isEmpty()) return null
    val rows = reviewRows(document, work, drafts)
    val (draft, action) = dialogs.chooseDraft(dialogs.parent, rows) ?: return null
    val row = rows.singleOrNull { it.draft == draft } ?: return null
    if (action !in row.actions) return null
    return when (action) {
        HiddenDraftAction.EDIT -> HiddenDraftResolution.Edit(work.copy(selected = row.draft))
        HiddenDraftAction.UPDATE -> {
            val profile = row.update ?: return null
            stageProfile(document, work, CatalogCommand.Update(row.draft, profile))
        }
        HiddenDraftAction.CREATE -> {
            val name =
                dialogs.nameProfile(dialogs.parent, "Create Profile", "Save this draft as a new profile.", "")
                    ?: return null
            val profile = ProfileId(UUID.randomUUID().toString())
            stageProfile(document, work, CatalogCommand.Create(row.draft, profile, name))
        }
        HiddenDraftAction.DISCARD -> discardDraft(dialogs.parent, work, row)?.also { dialogs.onDiscarded(row.draft) }
    }
}

private fun reviewRows(
    document: StudioDocument,
    work: SessionWork,
    drafts: List<DraftRecord>,
): List<HiddenDraftRow> {
    val removed =
        work.catalog
            .filterIsInstance<CatalogIntent.Delete>()
            .map(CatalogIntent.Delete::profileId)
            .toSet()
    val editableIds =
        availableProfiles(document, work)
            .filterIsInstance<ProfileDefinition.User>()
            .map { it.id }
            .toSet()
    val names = drafts.map { it.sourceName ?: "Draft without a saved profile" }
    val counts = names.groupingBy { it }.eachCount()
    return drafts.zip(names) { draft, name ->
        val caption = if (counts.getValue(name) > 1) "$name · ${draft.id.value.take(REVIEW_ID_LENGTH)}" else name
        val update = draft.source?.id?.takeIf { it in editableIds && it !in removed }
        HiddenDraftRow(draft.id, caption, update, StudioDraftPolicy.hasReapply(draft))
    }
}

private fun stageProfile(
    document: StudioDocument,
    work: SessionWork,
    command: CatalogCommand,
): HiddenDraftResolution.Stage? {
    val staged = StudioCatalogPolicy.stage(document, work, command) as? CatalogStage.Staged ?: return null
    return staged.work.takeIf { it != work }?.let { HiddenDraftResolution.Stage(it) }
}

private fun discardDraft(
    parent: Component,
    work: SessionWork,
    row: HiddenDraftRow,
): HiddenDraftResolution.Stage? {
    val answer =
        Messages.showYesNoDialog(
            parent,
            "Discard pending changes in ‘${row.name}’?",
            "Discard Draft Changes",
            Messages.getWarningIcon(),
        )
    if (answer != Messages.YES) return null
    val drafts = work.drafts.map { draft -> if (draft.id == row.draft) StudioDraftPolicy.discard(draft) else draft }
    return HiddenDraftResolution.Stage(work.copy(drafts = StudioList(drafts)))
}

private const val REVIEW_ID_LENGTH = 8
