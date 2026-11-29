package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

/** One popup's accepted baseline and captured target for immediate appearance commands. */
internal class StudioQuickSwitcherSession(
    document: StudioDocument,
    private val target: TargetObservation,
    private val coordinator: StudioApplyCoordinator,
    private val readAccent: (StudioDocument, TargetObservation, AccentContext) -> AccentResolutionChain?,
) {
    private val current =
        StudioTargets.current(document, target.target).takeUnless {
            target.presence ==
                TargetPresence.UNAVAILABLE
        }
    private var accepted = document

    val hasTarget = current != null
    val hasProject = hasTarget && target.target is StudioTarget.Project
    val profiles = if (current == null) StudioList(emptyList()) else document.catalog
    val currentProfile = current?.source?.id

    /** The host reads confirmed runtime state for this accepted revision and captured target without blocking. */
    fun confirmedAccent(context: AccentContext): AccentResolutionChain? =
        if (hasTarget) readAccent(accepted, target, context) else null

    suspend fun activate(profileId: ProfileId): Submission<ApplyExecution> =
        submit { work, _ ->
            val profile = profiles.singleOrNull { it.id == profileId } ?: return@submit null
            StudioDraftPolicy.select(work, profile, DraftId("profile"), work.drafts.single().base)
        }

    suspend fun chooseAccent(
        context: AccentContext,
        color: AccentHex,
    ): Submission<ApplyExecution> =
        submit { work, baseline ->
            when (context) {
                is AccentContext.Ayu -> {
                    val variant = context.ayuVariant
                    val retained = StudioAccentContinuationPolicy.retainedColor(baseline, target.target, variant)
                    val draft = StudioAccentEditing.choose(work.drafts.single(), variant, color, retained)
                    work.copy(drafts = StudioList(listOf(draft)))
                }
                AccentContext.External ->
                    work.copy(
                        shared = StudioPluginsEditing.edits(baseline.shared.plugins, StudioPluginsEdit.Accent(color)),
                    )
            }
        }

    suspend fun pinAccent(color: AccentHex): Submission<ApplyExecution> {
        val project =
            target.target as? StudioTarget.Project ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        return submit { work, baseline ->
            val before =
                baseline.shared.mappings.records
                    .single { it.key.name == "projectAccents" }
            val after =
                StudioFieldEdits.edit(
                    before,
                    FieldPart.MapEntry(project.key.value),
                    FieldValue.Present(RawValue.Text(color.value)),
                )
            if (after == before) work else work.copy(shared = StudioList(listOf(SharedIntent.Field(before, after))))
        }
    }

    private suspend fun submit(edit: (SessionWork, StudioDocument) -> SessionWork?): Submission<ApplyExecution> {
        if (!hasTarget) return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val baseline = accepted
        val operation = UUID.randomUUID()
        val session =
            requireNotNull(
                StudioSessionRecords.current(baseline, target.target, operation.toString(), DraftId("current")),
            )
        val work = edit(session.work, baseline) ?: return Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
        val request =
            ApplyRequest(
                session.copy(generation = 1, work = work),
                target.generation,
                ApplyOrigin.QUICK_SWITCHER,
            )
        val result =
            try {
                coordinator.submit(request, operation)
            } finally {
                withContext(NonCancellable) { coordinator.acknowledge(operation) }
            }
        when (val settlement = (result as? Submission.Admitted)?.result?.settlement) {
            is ApplySettlement.Accepted -> accepted = settlement.document
            is ApplySettlement.AcceptedCleanupPending -> accepted = settlement.document
            else -> Unit
        }
        return result
    }
}
