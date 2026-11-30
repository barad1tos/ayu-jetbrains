package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.CatalogReview
import dev.ayuislands.studio.model.DeleteImpact
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.Submission
import java.awt.Component

/** Confirm the coordinator's exact dependency list and let Apply revalidate it. */
internal suspend fun resolveProfileRemovals(
    parent: Component,
    document: StudioDocument,
    request: ApplyRequest,
    review: Submission.Review,
    submit: suspend (ApplyRequest) -> Submission<ApplyExecution>,
): Submission<ApplyExecution>? {
    val removals =
        review.items.mapNotNull {
            ((it as? AcceptanceReview.Catalog)?.item as? CatalogReview.ConfirmDelete)?.impact
        }
    if (removals.isEmpty()) return null
    if (removals.size != review.items.size) {
        val message = "Resolve the other pending edits or undo individual profile changes from Profile actions."
        Messages.showDialog(parent, message, "Review Profile Removal", arrayOf("Return to Settings"), 0, null)
        return review
    }
    val options = arrayOf("Remove Profiles", "Return to Settings")
    val names = availableProfiles(document, request.session.work).groupingBy(ProfileDefinition::name).eachCount()
    val message = removalMessage(removals, names)
    val choice = Messages.showDialog(parent, message, "Review Profile Removal", options, 1, null)
    if (choice != Messages.YES) return review
    val catalog = request.choices.catalog
    val approvals = catalog.copy(deletions = StudioList(catalog.deletions + removals))
    return submit(request.copy(choices = request.choices.copy(catalog = approvals)))
}

private fun removalMessage(
    removals: List<DeleteImpact>,
    names: Map<String, Int>,
): String =
    buildString {
        appendLine("Removing a saved profile keeps its appearance snapshots and linked drafts.")
        appendLine("Apply also saves the selected draft and other staged settings.")
        for ((profile, targets, drafts) in removals) {
            appendLine()
            val label =
                if (names.getOrDefault(profile.name, 0) > 1) {
                    "${profile.name} · ${profile.id.shortLabel()}"
                } else {
                    profile.name
                }
            appendLine(label)
            for (target in targets) {
                val label =
                    when (target) {
                        StudioTarget.Global -> "Current appearance"
                        is StudioTarget.Project -> target.key.value
                    }
                appendLine("  • $label")
            }
            appendLine("Linked drafts to keep (${drafts.size})")
        }
    }.trimEnd()
