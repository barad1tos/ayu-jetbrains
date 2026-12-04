package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission

/** Publishes effect-free metadata under the caller's serialized store operation. */
internal class StudioMetadataPublisher(
    private val store: StudioAppearanceStore,
) {
    fun load(): StoreLoad {
        val loaded = store.load()
        return if (loaded is StoreLoad.Recovering && loaded.journal.recovery.purpose == RecoveryPurpose.Metadata) {
            store.settleEffectFree(loaded)
        } else {
            loaded
        }
    }

    fun write(
        revision: Long,
        document: StudioDocument,
        target: StudioTarget,
        publish: StatePublication = ::publishImmediately,
    ): Submission<StudioDocument> = write(revision, document, target, publish) { it }

    fun <T> write(
        revision: Long,
        document: StudioDocument,
        target: StudioTarget,
        publish: StatePublication,
        accepted: (StudioDocument) -> T,
    ): Submission<T> {
        val recovery = RecoveryPlan(target, StudioList(emptyList()), purpose = RecoveryPurpose.Metadata)
        val prepared = store.prepare(revision, document, recovery)
        if (prepared is PrepareResult.Rejected) {
            return blockedSubmission(store.load()) ?: Submission.StoreUnavailable(prepared.issue)
        }
        val token = (prepared as PrepareResult.Prepared).token
        val pending = Submission.Recovery(token.transactionId)
        return when (val result = store.commit(token, document.runtime, publish)) {
            is CommitResult.Committed ->
                if (store.finishAccepted(token) == JournalResult.Acknowledged) {
                    Submission.Admitted(accepted(result.document))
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
