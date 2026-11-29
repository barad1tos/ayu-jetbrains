package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

/** One popup's catalog and baseline, captured together from accepted state. */
internal class StudioQuickSwitcherProfiles(
    document: StudioDocument,
    private val target: TargetObservation,
    private val coordinator: StudioApplyCoordinator,
) {
    private val current =
        StudioTargets.current(document, target.target).takeUnless {
            target.presence ==
                TargetPresence.UNAVAILABLE
        }
    private var accepted = document

    val profiles = if (current == null) StudioList(emptyList()) else document.catalog
    val currentProfile = current?.source?.id

    suspend fun activate(profileId: ProfileId): Submission<ApplyExecution> {
        if (current == null) return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val profile =
            profiles.singleOrNull { it.id == profileId }
                ?: return Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
        val operation = UUID.randomUUID()
        val session =
            requireNotNull(
                StudioSessionRecords.current(accepted, target.target, operation.toString(), DraftId("current")),
            )
        val work =
            StudioDraftPolicy.select(
                session.work,
                profile,
                DraftId("profile"),
                session.work.drafts
                    .single()
                    .base,
            )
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
        val settlement = (result as? Submission.Admitted)?.result?.settlement
        if (settlement is ApplySettlement.Accepted) accepted = settlement.document
        return result
    }
}
