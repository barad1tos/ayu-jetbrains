package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

/** One popup's catalog and baseline, captured together from accepted state. */
internal class StudioQuickSwitcherProfiles(
    document: StudioDocument,
    private val target: TargetObservation,
    private val coordinator: StudioApplyCoordinator,
) {
    private val current = StudioTargets.current(document, target.target)
    private val baseline =
        StudioSessionRecords.current(document, target.target, UUID.randomUUID().toString(), DraftId("current"))
    private var generation = 0L

    val profiles = if (current == null) StudioList(emptyList()) else document.catalog
    val currentProfile = current?.source?.id

    suspend fun activate(profileId: ProfileId): Submission<ApplyExecution> {
        val session = baseline ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val profile =
            profiles.singleOrNull { it.id == profileId }
                ?: return Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
        val work = StudioDraftPolicy.select(session.work, profile, DraftId("profile"), requireNotNull(current))
        val request =
            ApplyRequest(
                session.copy(generation = ++generation, work = work),
                target.generation,
                ApplyOrigin.QUICK_SWITCHER,
            )
        val operation = UUID.randomUUID()
        return try {
            coordinator.submit(request, operation)
        } finally {
            withContext(NonCancellable) { coordinator.acknowledge(operation) }
        }
    }
}
