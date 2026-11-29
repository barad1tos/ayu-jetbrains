package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.session.ProjectOpenPlan
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission
import dev.ayuislands.studio.session.planProjectOpen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** First-open records use the same store and queue as native appearance acceptance. */
internal class StudioProjectStore(
    private val store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /** The target reader supplies its latest in-memory lifetime observation, including at publication. */
    suspend fun open(
        request: StudioProjectOpen,
        operation: UUID,
        readTarget: () -> TargetObservation?,
    ): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                val expected = request.target
                val observed = readTarget()
                if (observed == null || !observed.sameProject(expected)) {
                    return@withContext Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
                }
                val stillOpen = {
                    val latest = readTarget()
                    latest != null && latest.sameProject(expected) && latest.presence != TargetPresence.UNAVAILABLE
                }
                when (val plan = planProjectOpen(loaded.document, request.copy(target = observed), operation)) {
                    ProjectOpenPlan.Existing -> Submission.Admitted(loaded.document)
                    is ProjectOpenPlan.Blocked -> Submission.Blocked(plan.reason)
                    is ProjectOpenPlan.Initialize -> save(loaded.document, plan, stillOpen)
                }
            }
        }

    private fun load(): StoreLoad {
        val loaded = store.load()
        return if (loaded is StoreLoad.Recovering && loaded.journal.recovery.purpose == RecoveryPurpose.Metadata) {
            store.settleEffectFree(loaded)
        } else {
            loaded
        }
    }

    private fun save(
        before: StudioDocument,
        plan: ProjectOpenPlan.Initialize,
        stillOpen: () -> Boolean,
    ): Submission<StudioDocument> {
        val recovery = RecoveryPlan(plan.target, StudioList(emptyList()), purpose = RecoveryPurpose.Metadata)
        val prepared = store.prepare(before.header.revision, plan.document, recovery)
        if (prepared is PrepareResult.Rejected) {
            return blockedSubmission(store.load()) ?: Submission.StoreUnavailable(prepared.issue)
        }
        val token = (prepared as PrepareResult.Prepared).token
        val pending = Submission.Recovery(token.transactionId)
        return when (val result = store.commit(token, plan.document.runtime, stillOpen)) {
            is CommitResult.Committed ->
                if (store.finishAccepted(token) ==
                    JournalResult.Acknowledged
                ) {
                    Submission.Admitted(result.document)
                } else {
                    pending
                }

            is CommitResult.NotCommitted ->
                if (store.finishRollback(token) == JournalResult.Acknowledged) {
                    if (result.issue == StoreIssue.STALE) {
                        Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
                    } else {
                        Submission.StoreUnavailable(result.issue)
                    }
                } else {
                    pending
                }

            is CommitResult.OutcomeUnknown -> pending
        }
    }
}

private fun TargetObservation.sameProject(expected: TargetObservation): Boolean =
    target == expected.target && generation == expected.generation
