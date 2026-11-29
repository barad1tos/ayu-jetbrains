package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.session.ProjectMetadataPlan
import dev.ayuislands.studio.session.StudioLastProjectClose
import dev.ayuislands.studio.session.StudioLastProjectObservation
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission
import dev.ayuislands.studio.session.planLastProjectClose
import dev.ayuislands.studio.session.planProjectOpen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Project lifecycle metadata uses the same store and queue as native appearance acceptance. */
internal class StudioProjectStore(
    private val store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /** The project lifecycle producer updates the same lifetime used for publication. */
    suspend fun open(
        request: StudioProjectOpen,
        operation: UUID,
        lifetime: StudioTargetLifetime<TargetObservation>,
    ): Submission<StudioDocument> {
        val expected = request.target
        return submit(
            publish = { replace ->
                lifetime.publish({ it.sameLifetime(expected) && it.presence != TargetPresence.UNAVAILABLE }, replace)
            },
        ) { document ->
            val observed = lifetime.observe()
            if (observed == null || !observed.sameLifetime(expected)) {
                ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
            } else {
                planProjectOpen(document, request.copy(target = observed), operation)
            }
        }
    }

    suspend fun closeLast(
        request: StudioLastProjectClose,
        operation: UUID,
        lifetime: StudioTargetLifetime<StudioLastProjectObservation>,
    ): Submission<StudioDocument> =
        submit(publish = { replace -> lifetime.publish({ it == request.observation }, replace) }) { document ->
            if (lifetime.observe() != request.observation) {
                ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
            } else {
                planLastProjectClose(document, request, operation)
            }
        }

    private suspend fun submit(
        publish: StatePublication,
        plan: (StudioDocument) -> ProjectMetadataPlan,
    ): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                when (val outcome = plan(loaded.document)) {
                    ProjectMetadataPlan.Unchanged -> Submission.Admitted(loaded.document)
                    is ProjectMetadataPlan.Blocked -> Submission.Blocked(outcome.reason)
                    is ProjectMetadataPlan.Commit -> save(loaded.document, outcome, publish)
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
        plan: ProjectMetadataPlan.Commit,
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

/** Orders a target lifetime change against the atomic state move. */
internal class StudioTargetLifetime<T : Any>(
    private var current: T?,
) {
    @Synchronized
    fun observe(): T? = current

    @Synchronized
    fun update(observation: T?) {
        current = observation
    }

    @Synchronized
    fun publish(
        qualifies: (T) -> Boolean,
        replace: () -> Unit,
    ): Boolean {
        val latest = current ?: return false
        if (!qualifies(latest)) return false
        return publishImmediately(replace)
    }
}

private fun TargetObservation.sameLifetime(expected: TargetObservation): Boolean =
    target == expected.target && generation == expected.generation
