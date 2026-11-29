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
    /** The project lifecycle producer updates the same lifetime used for publication. */
    suspend fun open(
        request: StudioProjectOpen,
        operation: UUID,
        lifetime: StudioProjectLifetime,
    ): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                val expected = request.target
                val observed = lifetime.observe()
                if (observed == null || !observed.sameProject(expected)) {
                    return@withContext Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
                }
                when (val plan = planProjectOpen(loaded.document, request.copy(target = observed), operation)) {
                    ProjectOpenPlan.Existing -> Submission.Admitted(loaded.document)
                    is ProjectOpenPlan.Blocked -> Submission.Blocked(plan.reason)
                    is ProjectOpenPlan.Initialize ->
                        save(loaded.document, plan) { replace -> lifetime.publish(expected, replace) }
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
        publish: StatePublication,
    ): Submission<StudioDocument> {
        val recovery = RecoveryPlan(plan.target, StudioList(emptyList()), purpose = RecoveryPurpose.Metadata)
        val prepared = store.prepare(before.header.revision, plan.document, recovery)
        if (prepared is PrepareResult.Rejected) {
            return blockedSubmission(store.load()) ?: Submission.StoreUnavailable(prepared.issue)
        }
        val token = (prepared as PrepareResult.Prepared).token
        val pending = Submission.Recovery(token.transactionId)
        return when (val result = store.commit(token, plan.document.runtime, publish)) {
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

/** Orders a project lifetime change against the atomic state move. */
internal class StudioProjectLifetime(
    private var current: TargetObservation?,
) {
    @Synchronized
    fun observe(): TargetObservation? = current

    @Synchronized
    fun update(observation: TargetObservation?) {
        current = observation
    }

    @Synchronized
    fun publish(
        expected: TargetObservation,
        replace: () -> Unit,
    ): Boolean {
        val latest = current ?: return false
        if (!latest.sameProject(expected) || latest.presence == TargetPresence.UNAVAILABLE) return false
        return publishImmediately(replace)
    }
}

private fun TargetObservation.sameProject(expected: TargetObservation): Boolean =
    target == expected.target && generation == expected.generation
