package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.LegacyArchive
import dev.ayuislands.studio.model.MigrationSource
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioRuntimeState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException

/** Serializes durable changes. Only verified state bytes can settle a pending transaction. */
internal class StudioAppearanceStore(
    private val files: StudioFiles,
) : AutoCloseable {
    private val io = StudioStoreIo(files)
    private var phase: StorePhase = StorePhase.Unloaded
    private var finished: FinishedTransaction? = null
    private val appearanceSettled =
        MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** Signals verified journal retirement for an external appearance transaction. */
    val appearanceSettlements: SharedFlow<Unit> = appearanceSettled.asSharedFlow()

    /** Latest verified durable document. Readers never take the store lock or access its files. */
    @Volatile
    var confirmedDocument: StudioDocument? = null
        private set

    @Synchronized
    fun load(): StoreLoad {
        if (phase == StorePhase.Closed) return StoreLoad.ReadOnly(StoreIssue.CLOSED)
        var accepted: StoredDocument? = null
        val loaded =
            try {
                accepted = io.readState()
                val journal = if (files.hasWriteLock) io.readJournal() else null
                observed(accepted, journal)
            } catch (failure: IOException) {
                StoreLoad.ReadOnly(storeIssue(failure), accepted?.document)
            }
        phase = StorePhase.Loaded(loaded, accepted)
        loaded.confirmedDocument(accepted)?.let { confirmedDocument = it }
        return loaded
    }

    @Synchronized
    fun findSource(archives: StudioList<LegacyArchive>): MigrationSource? {
        if (phase == StorePhase.Closed) throw StoreDataException(StoreIssue.CLOSED)
        return io.findSource(archives)
    }

    @Synchronized
    fun preserveSource(
        source: MigrationSource,
        retry: PreparedToken? = null,
    ): JournalResult {
        writeProblem()?.let { return JournalResult.Rejected(it) }
        val pending = (phase as StorePhase.Loaded).pendingJournal
        if (pending.blocksPreparation(retry)) return JournalResult.Rejected(StoreIssue.BUSY)
        return journalChange { io.preserveSource(source) }
    }

    /** Journals the admitted plan before the coordinator can write any of its native effects. */
    fun prepare(
        plan: AcceptancePlan.Commit,
        purpose: RecoveryPurpose = RecoveryPurpose.UserAcceptance,
    ): PrepareResult =
        prepare(
            plan.lease.documentRevision,
            plan.document,
            recoveryPlanFor(plan, purpose),
        )

    /** A migration retry replaces its uncommitted journal without exposing an empty store. */
    @Synchronized
    fun prepare(
        expectedRevision: Long,
        candidate: StudioDocument,
        recoveryPlan: RecoveryPlan,
        retry: PreparedToken? = null,
    ): PrepareResult {
        writeProblem()?.let { return PrepareResult.Rejected(it) }
        if (retry != null && (expectedRevision != INITIAL_MIGRATION_BASE || recoveryPlan != initialMigrationRecovery)) {
            return PrepareResult.Rejected(StoreIssue.INVALID_CANDIDATE)
        }
        val loaded = phase as StorePhase.Loaded
        if (loaded.pendingJournal.blocksPreparation(retry)) return PrepareResult.Rejected(StoreIssue.BUSY)
        var attemptedJournal: PendingJournal? = null
        return try {
            val current = io.readState()
            if (current == null && io.hasPrevious()) return PrepareResult.Rejected(StoreIssue.INVALID_DATA)
            if (current?.digest != loaded.accepted?.digest || current.revision() != expectedRevision) {
                return PrepareResult.Rejected(StoreIssue.STALE)
            }
            if (io.readJournal().blocksPreparation(retry)) return PrepareResult.Rejected(StoreIssue.BUSY)
            if (!canPrepare(current, candidate, expectedRevision)) {
                return PrepareResult.Rejected(StoreIssue.INVALID_CANDIDATE)
            }
            io.verifySource(candidate.header.migration)
            val token =
                PreparedToken(
                    candidate.header.transactionId,
                    expectedRevision,
                    current?.digest,
                    candidate.header.revision,
                )
            val journal = PendingJournal(token, current?.bytes, candidate, recoveryPlan, StudioList(emptyList()))
            attemptedJournal = journal
            io.writeJournal(journal)
            phase = StorePhase.Loaded(StoreLoad.Recovering(current?.document, journal), current)
            finished = null
            PrepareResult.Prepared(journal)
        } catch (failure: IOException) {
            phase = StorePhase.Unloaded
            PrepareResult.Rejected(storeIssue(failure), attemptedJournal)
        }
    }

    @Synchronized
    fun recordRecovery(
        token: PreparedToken,
        receipts: List<PortableReceipt>,
    ): JournalResult {
        writeProblem()?.let { return JournalResult.Rejected(it) }
        return journalChange {
            val journal = requireJournal(token)
            if (!retainsReceipts(journal.receipts, receipts)) throw StoreDataException(StoreIssue.CONFLICT)
            phase = io.retainJournal(phase as StorePhase.Loaded, journal.copy(receipts = StudioList(receipts)))
        }
    }

    /** Keep the restored attempt under the same token until its runtime-only retry is published. */
    @Synchronized
    fun recordRotationRetry(
        token: PreparedToken,
        restoredAt: Long,
    ): JournalResult {
        writeProblem()?.let { return JournalResult.Rejected(it) }
        return journalChange {
            val journal = requireJournal(token)
            if (journal.hasRotationRetry()) return@journalChange
            val decision = observeDecision(journal)
            if (decision.resolution != CommitResolution.NotCommitted) {
                throw StoreDataException(StoreIssue.RECOVERY_REQUIRED)
            }
            val previous = decision.current?.document?.runtime
            val staged =
                previous?.let { journal.planRotationRetry(it, restoredAt) }
                    ?: throw StoreDataException(StoreIssue.INVALID_CANDIDATE)
            phase = io.retainJournal(phase as StorePhase.Loaded, staged)
        }
    }

    @Synchronized
    fun commit(
        token: PreparedToken,
        settledRuntime: StudioRuntimeState,
        publish: StatePublication = ::publishImmediately,
    ): CommitResult {
        writeProblem()?.let { return CommitResult.OutcomeUnknown(it) }
        return try {
            val journal = requireJournal(token)
            val existing = observeDecision(journal)
            when (existing.resolution) {
                CommitResolution.Committed -> acknowledge(journal, existing)
                CommitResolution.Unknown -> CommitResult.OutcomeUnknown(StoreIssue.RECOVERY_REQUIRED)
                CommitResolution.NotCommitted -> {
                    val settled = journal.copy(candidate = journal.candidate.copy(runtime = settledRuntime))
                    io.writeJournal(settled)
                    io.writeState(settled, publish)
                    resolveResult(token, StoreIssue.IO)
                }
            }
        } catch (failure: IOException) {
            resolveResult(token, storeIssue(failure))
        }
    }

    @Synchronized
    fun resolveOutcome(token: PreparedToken): CommitResolution {
        if (phase == StorePhase.Closed) return CommitResolution.Unknown
        return try {
            val observed = observeDecision(requireJournal(token))
            observed.resolution.confirmedDocument(observed.current)?.let { confirmedDocument = it }
            observed.resolution
        } catch (_: IOException) {
            CommitResolution.Unknown
        }
    }

    @Synchronized
    fun finishAccepted(token: PreparedToken): JournalResult = finish(token, CommitResolution.Committed)

    @Synchronized
    fun finishRollback(token: PreparedToken): JournalResult = finish(token, CommitResolution.NotCommitted)

    @Synchronized
    override fun close() {
        if (phase == StorePhase.Closed) return
        phase = StorePhase.Closed
        confirmedDocument = null
        files.close()
    }

    private fun finish(
        token: PreparedToken,
        expected: CommitResolution,
    ): JournalResult {
        writeProblem()?.let { return JournalResult.Rejected(it) }
        return journalChange {
            val journal = io.readJournal()
            val accepted = io.readState()
            val evidence = evidenceOf(accepted)
            val purpose =
                journal?.recovery?.purpose
                    ?: finished?.purpose
                    ?: throw StoreDataException(StoreIssue.CONFLICT)
            val completion = FinishedTransaction(token, expected, evidence, purpose)
            val problem = cleanupProblem(journal, completion)
            if (problem != null) throw StoreDataException(problem)
            if (journal != null) {
                finished = completion
                io.removeJournal()
            }
            refreshAfterCleanup(accepted)
            if (purpose.notifiesAppearanceObservers()) {
                appearanceSettled.tryEmit(Unit)
            }
        }
    }

    private fun cleanupProblem(
        journal: PendingJournal?,
        completion: FinishedTransaction,
    ): StoreIssue? =
        when {
            journal == null -> StoreIssue.CONFLICT.takeUnless { finished == completion }
            journal.token != completion.token -> StoreIssue.CONFLICT
            decision(journal, completion.evidence) != completion.resolution -> StoreIssue.RECOVERY_REQUIRED
            completion.resolution == CommitResolution.NotCommitted &&
                !journal.receipts.all(StudioReceiptPolicy::isTerminal) -> StoreIssue.RECOVERY_REQUIRED
            else -> null
        }

    private fun refreshAfterCleanup(accepted: StoredDocument?) {
        // Cleanup already proved the journal absent under the store's write lock.
        val loaded = observed(accepted, journal = null)
        phase = StorePhase.Loaded(loaded, accepted)
        loaded.confirmedDocument(accepted)?.let { confirmedDocument = it }
        if (loaded is StoreLoad.ReadOnly) throw StoreDataException(loaded.issue)
    }

    private fun observed(
        current: StoredDocument?,
        journal: PendingJournal?,
    ): StoreLoad =
        when {
            !files.hasWriteLock -> StoreLoad.ReadOnly(StoreIssue.LOCKED, current?.document)
            journal != null -> StoreLoad.Recovering(current?.document, journal)
            current != null -> StoreLoad.Ready(current.document)
            io.hasPrevious() -> StoreLoad.ReadOnly(StoreIssue.INVALID_DATA)
            else -> StoreLoad.Empty
        }

    private fun writeProblem(): StoreIssue? =
        when (val current = phase) {
            StorePhase.Closed -> StoreIssue.CLOSED
            StorePhase.Unloaded -> if (files.hasWriteLock) StoreIssue.NOT_LOADED else StoreIssue.LOCKED
            is StorePhase.Loaded -> {
                if (files.hasWriteLock) (current.status as? StoreLoad.ReadOnly)?.issue else StoreIssue.LOCKED
            }
        }

    private fun requireJournal(token: PreparedToken): PendingJournal {
        val journal = io.readJournal()
        if (journal?.token != token) throw StoreDataException(StoreIssue.CONFLICT)
        return journal
    }

    private fun observeDecision(journal: PendingJournal): StoreDecision {
        val current = io.readState()
        val resolution = decision(journal, evidenceOf(current))
        return StoreDecision(current, resolution)
    }

    private fun evidenceOf(current: StoredDocument?): CommitEvidence =
        current?.evidence() ?: if (io.hasPrevious()) CommitEvidence.Unreadable else CommitEvidence.Absent

    private fun resolveResult(
        token: PreparedToken,
        problem: StoreIssue,
    ): CommitResult =
        try {
            val journal = requireJournal(token)
            val observed = observeDecision(journal)
            when (observed.resolution) {
                CommitResolution.Committed -> acknowledge(journal, observed)
                CommitResolution.NotCommitted -> CommitResult.NotCommitted(problem)
                CommitResolution.Unknown -> CommitResult.OutcomeUnknown(problem)
            }
        } catch (failure: IOException) {
            CommitResult.OutcomeUnknown(storeIssue(failure))
        }

    private fun acknowledge(
        journal: PendingJournal,
        observed: StoreDecision,
    ): CommitResult {
        val accepted = checkNotNull(observed.current)
        phase = StorePhase.Loaded(StoreLoad.Recovering(accepted.document, journal), accepted)
        confirmedDocument = accepted.document
        return CommitResult.Committed(accepted.document)
    }

    private inline fun journalChange(change: () -> Unit): JournalResult =
        try {
            change()
            JournalResult.Acknowledged
        } catch (failure: IOException) {
            JournalResult.Rejected(storeIssue(failure))
        }
}

internal fun recoveryPlanFor(
    plan: AcceptancePlan.Commit,
    purpose: RecoveryPurpose,
): RecoveryPlan =
    RecoveryPlan(
        plan.target,
        plan.route.owners,
        plan.limitations,
        rotationStep = plan.rotation?.candidate,
        purpose = purpose,
    )

private sealed interface StorePhase {
    data object Unloaded : StorePhase

    data object Closed : StorePhase

    data class Loaded(
        val status: StoreLoad,
        val accepted: StoredDocument?,
    ) : StorePhase {
        val pendingJournal: PendingJournal? get() = (status as? StoreLoad.Recovering)?.journal
    }
}

private data class StoreDecision(
    val current: StoredDocument?,
    val resolution: CommitResolution,
)

private fun StudioStoreIo.retainJournal(
    loaded: StorePhase.Loaded,
    journal: PendingJournal,
): StorePhase.Loaded {
    writeJournal(journal)
    return loaded.copy(status = StoreLoad.Recovering(loaded.accepted?.document, journal))
}

private data class FinishedTransaction(
    val token: PreparedToken,
    val resolution: CommitResolution,
    val evidence: CommitEvidence,
    val purpose: RecoveryPurpose,
)

private fun RecoveryPurpose.notifiesAppearanceObservers(): Boolean =
    when (this) {
        RecoveryPurpose.DraftWrite,
        is RecoveryPurpose.RotationStep,
        is RecoveryPurpose.RotationRetry,
        is RecoveryPurpose.RotationSchedule,
        -> false
        RecoveryPurpose.UserAcceptance,
        RecoveryPurpose.Metadata,
        is RecoveryPurpose.NativeChange,
        is RecoveryPurpose.ContextHandoff,
        -> true
    }

private fun StoredDocument?.revision(): Long = this?.document?.header?.revision ?: -1

private fun canPrepare(
    current: StoredDocument?,
    candidate: StudioDocument,
    revision: Long,
): Boolean =
    revision < Long.MAX_VALUE &&
        candidate.header.revision == revision + 1 &&
        transactionFileId.matches(candidate.header.transactionId) &&
        candidate.header.transactionId != current?.document?.header?.transactionId &&
        (current == null || candidate.header.migration == current.document.header.migration)

private fun retainsReceipts(
    before: List<PortableReceipt>,
    after: List<PortableReceipt>,
): Boolean =
    after.size >= before.size && before.indices.all { after[it].copy(status = before[it].status) == before[it] }

private fun decision(
    journal: PendingJournal,
    evidence: CommitEvidence,
): CommitResolution {
    val bytes = StudioStateCodec.encode(journal.candidate)
    val decoded = StudioStateCodec.decode(bytes)
    check(decoded is DecodeResult.Ready)
    return resolveCommit(journal.token, decoded.digest, evidence)
}

private fun CommitResolution.confirmedDocument(current: StoredDocument?): StudioDocument? =
    if (this == CommitResolution.Unknown) null else current?.document

private fun StoreLoad.confirmedDocument(current: StoredDocument?): StudioDocument? =
    when (this) {
        is StoreLoad.Ready -> document
        is StoreLoad.Recovering ->
            current?.let { stored -> decision(journal, stored.evidence()).confirmedDocument(stored) }
        StoreLoad.Empty, is StoreLoad.ReadOnly -> null
    }

private fun storeIssue(failure: IOException): StoreIssue =
    when (failure) {
        is StoreDataException -> failure.issue
        is AtomicMoveNotSupportedException -> StoreIssue.ATOMIC_MOVE_UNSUPPORTED
        else -> StoreIssue.IO
    }
