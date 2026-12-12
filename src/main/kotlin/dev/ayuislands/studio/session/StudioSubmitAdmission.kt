package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.settleEffectFree
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Keeps the accepted document stable through the caller's admitted transaction on the shared queue. */
internal class StudioSubmitAdmission(
    private val store: StudioAppearanceStore,
    private val queue: Mutex,
    private val flush: suspend (StudioSessionRecord) -> DraftWriteResult,
    private val observe: suspend (ApplyRequest, StudioDocument) -> ApplyInputs,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun <T> submit(
        request: ApplyRequest,
        operation: UUID,
        consume: suspend (AcceptancePlan.Commit) -> T,
        beforeAdmission: suspend () -> Submission<T>? = { null },
    ): Submission<T> {
        // Only editable Settings drafts need an autosave acknowledgement.
        // Immediate commands become durable in the acceptance journal before effects.
        val flushed =
            if (request.origin == ApplyOrigin.SETTINGS) {
                val pending = queue.withLock { beforeAdmission() ?: blockedSubmission(load()) }
                if (pending != null) return pending
                flush(request.session)
            } else {
                null
            }

        return withReadyDocument(beforeAdmission) { latest ->
            if (flushed is DraftWriteResult.Failed) {
                Submission.FlushFailed(flushed.code)
            } else {
                admit(request, operation, latest, consume)
            }
        }
    }

    /** Builds immediate intent from the accepted state after earlier operations have settled. */
    suspend fun <T> submitImmediate(
        operation: UUID,
        createRequest: (StudioDocument) -> ApplyRequest?,
        beforeAdmission: suspend () -> Submission<T>?,
        consume: suspend (AcceptancePlan.Commit) -> T,
    ): Submission<T> =
        withReadyDocument(beforeAdmission) { latest ->
            val request =
                createRequest(latest)
                    ?: return@withReadyDocument Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            admit(request, operation, latest, consume)
        }

    private suspend fun <T> withReadyDocument(
        beforeAdmission: suspend () -> Submission<T>?,
        submit: suspend (StudioDocument) -> Submission<T>,
    ): Submission<T> =
        queue.withLock {
            beforeAdmission()?.let { return@withLock it }
            when (val loaded = load()) {
                is StoreLoad.Ready -> submit(loaded.document)
                else -> checkNotNull(blockedSubmission(loaded))
            }
        }

    private suspend fun <T> admit(
        request: ApplyRequest,
        operation: UUID,
        latest: StudioDocument,
        consume: suspend (AcceptancePlan.Commit) -> T,
    ): Submission<T> {
        val confirmed =
            if (request.origin == ApplyOrigin.SETTINGS) {
                val saved =
                    StudioJournalPolicy.acknowledgedDraft(latest, request.session)
                        ?: return Submission.Blocked(AcceptanceBlock.STALE_SESSION)
                request.copy(session = saved)
            } else {
                request
            }
        val inputs = observe(confirmed, latest)
        return when (
            val plan =
                StudioAcceptancePlanner.plan(
                    confirmed,
                    latest,
                    inputs.context,
                    inputs.effects,
                    operation,
                )
        ) {
            AcceptancePlan.NoChanges -> Submission.NoChanges
            is AcceptancePlan.Blocked -> Submission.Blocked(plan.reason)
            is AcceptancePlan.Review -> Submission.Review(plan.items)
            is AcceptancePlan.Commit -> {
                currentCoroutineContext().ensureActive()
                Submission.Admitted(consume(plan))
            }
        }
    }

    private suspend fun load(): StoreLoad =
        withContext(ioDispatcher) {
            val loaded = store.load()
            if (loaded is StoreLoad.Recovering && loaded.journal.recovery.purpose == RecoveryPurpose.DraftWrite) {
                store.settleEffectFree(loaded)
            } else {
                loaded
            }
        }
}

internal fun blockedSubmission(loaded: StoreLoad): Submission<Nothing>? =
    when (loaded) {
        is StoreLoad.Ready -> null
        is StoreLoad.Recovering -> Submission.Recovery(loaded.journal.token.transactionId)
        is StoreLoad.ReadOnly -> Submission.StoreUnavailable(loaded.issue)
        StoreLoad.Empty -> Submission.Blocked(AcceptanceBlock.READ_ONLY)
    }
