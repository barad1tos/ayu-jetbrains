package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.CaptureDifference
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogIntent
import dev.ayuislands.studio.model.CatalogReview
import dev.ayuislands.studio.model.CatalogStage
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.StudioCatalogPolicy
import dev.ayuislands.studio.session.Submission
import java.awt.Component

/** Run normal Apply checks after a staged decision. Edit returns to the chosen draft in Settings. */
internal suspend fun submitWithReview(
    dialogs: StudioReviewDialogs,
    document: StudioDocument,
    request: ApplyRequest,
    restage: (SessionWork) -> StudioSessionRecord,
    submit: suspend (ApplyRequest) -> Submission<ApplyExecution>,
): Submission<ApplyExecution> {
    val result = submit(request)
    if (result !is Submission.Review) return result
    val submitAfterReview: suspend (ApplyRequest) -> Submission<ApplyExecution> = { reviewed ->
        reviewSettingsAfter(dialogs, reviewed, submit(reviewed), submit)
    }
    resolveProfileRemovals(dialogs.parent, document, request, result, submitAfterReview)?.let { return it }
    val catalogReviews = result.items.filterIsInstance<AcceptanceReview.Catalog>()
    val captures =
        catalogReviews.mapNotNull {
            (it.item as? CatalogReview.StaleCapture)?.difference
        }
    val hidden = result.items.filterIsInstance<AcceptanceReview.HiddenDraft>()
    if (
        captures.isEmpty() ||
        captures.size != catalogReviews.size ||
        hidden.any { draft -> captures.none { it.draft == draft.draft } }
    ) {
        if (hidden.isEmpty()) return reviewSettingsAfter(dialogs, request, result, submit)
        val resolution = resolveHiddenDraft(dialogs, document, request.session.work, hidden) ?: return result
        val staged = restage(resolution.work)
        return if (resolution is HiddenDraftResolution.Stage) {
            submitAfterReview(request.copy(session = staged))
        } else {
            result
        }
    }
    val canKeep = hidden.isEmpty()
    return when (chooseCapture(dialogs.parent, captures, canKeep)) {
        0 -> {
            val refreshed = refreshCaptures(document, request.session.work, captures) ?: return result
            submitAfterReview(request.copy(session = restage(refreshed)))
        }
        1 -> {
            if (!canKeep) return result
            val catalog = request.choices.catalog
            val approvals = catalog.copy(retained = StudioList(catalog.retained + captures))
            submitAfterReview(request.copy(choices = request.choices.copy(catalog = approvals)))
        }
        else -> result
    }
}

private suspend fun reviewSettingsAfter(
    dialogs: StudioReviewDialogs,
    request: ApplyRequest,
    result: Submission<ApplyExecution>,
    submit: suspend (ApplyRequest) -> Submission<ApplyExecution>,
): Submission<ApplyExecution> {
    var pending = result
    var reviewed = request
    while (pending is Submission.Review) {
        if (pending.items.any { it is AcceptanceReview.Catalog || it is AcceptanceReview.HiddenDraft }) return pending
        val choices = resolveSettingConflicts(dialogs, pending.items, reviewed.choices) ?: return pending
        if (choices == reviewed.choices) return pending
        reviewed = reviewed.copy(choices = choices)
        pending = submit(reviewed)
    }
    return pending
}

private fun chooseCapture(
    parent: Component,
    captures: List<CaptureDifference>,
    canKeep: Boolean,
): Int {
    val options =
        if (canKeep) {
            arrayOf("Use Latest Draft", "Keep Captured Snapshot", "Return to Settings")
        } else {
            arrayOf("Use Latest Draft", "Return to Settings")
        }
    val names =
        captures.joinToString("\n") { capture ->
            when (val intent = capture.intent) {
                is CatalogIntent.Create -> intent.definition.name
                is CatalogIntent.Update -> intent.after.name
                is CatalogIntent.Rename, is CatalogIntent.Delete -> error("Only appearance captures can be reviewed")
            }
        }
    val message = "The draft changed after these profile snapshots were saved.\n\n$names"
    return Messages.showDialog(parent, message, "Review Profile Snapshots", options, options.lastIndex, null)
}

private fun refreshCaptures(
    document: StudioDocument,
    work: SessionWork,
    captures: List<CaptureDifference>,
): SessionWork? =
    captures.fold(work) { pending, capture ->
        val command = CatalogCommand.Update(capture.draft, capture.intent.profileId)
        val staged = StudioCatalogPolicy.stage(document, pending, command) as? CatalogStage.Staged ?: return null
        staged.work
    }
