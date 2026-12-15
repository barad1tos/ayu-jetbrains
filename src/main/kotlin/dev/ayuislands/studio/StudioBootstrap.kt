package dev.ayuislands.studio

import dev.ayuislands.studio.migration.LegacySnapshot
import dev.ayuislands.studio.migration.MigrationResult
import dev.ayuislands.studio.migration.StudioLegacyMigration
import dev.ayuislands.studio.model.MigrationSource
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.persistence.CommitResolution
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.INITIAL_MIGRATION_BASE
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.LegacyCapture
import dev.ayuislands.studio.persistence.LegacyCaptureIssue
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.PreparedToken
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.StoreDataException
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioLegacyCapture
import dev.ayuislands.studio.persistence.hasRotationEffects
import dev.ayuislands.studio.persistence.hasRotationRetry
import dev.ayuislands.studio.persistence.initialMigrationRecovery
import dev.ayuislands.studio.persistence.readLegacyFiles
import dev.ayuislands.studio.persistence.settleEffectFree
import java.io.IOException
import java.nio.file.Path

internal sealed interface StudioBootstrapResult {
    data class Ready(
        val document: StudioDocument,
    ) : StudioBootstrapResult

    data class Recovering(
        val state: StoreLoad.Recovering,
    ) : StudioBootstrapResult

    data class ReadOnly(
        val state: StoreLoad.ReadOnly,
    ) : StudioBootstrapResult

    /** The first write did not commit and there are no effects to undo. Inspect the candidate while awaiting Retry. */
    data class LegacyReadOnlyRecovery(
        val document: StudioDocument,
        val issue: StoreIssue?,
    ) : StudioBootstrapResult
}

/** Opens preference authority before runtime activation. The caller serializes loading off the UI thread. */
internal class StudioBootstrap(
    private val store: StudioAppearanceStore,
    private val optionsDirectory: Path,
    private val userHome: String,
) {
    fun load(
        transactionId: String,
        retryMigration: Boolean = false,
    ): StudioBootstrapResult =
        when (val loaded = store.load()) {
            StoreLoad.Empty -> migrate(transactionId)
            is StoreLoad.Ready -> StudioBootstrapResult.Ready(loaded.document)
            is StoreLoad.Recovering ->
                when (loaded.journal.recovery.purpose) {
                    RecoveryPurpose.DraftWrite, RecoveryPurpose.Metadata -> recoverEffectFree(loaded)
                    is RecoveryPurpose.RotationSchedule, is RecoveryPurpose.RotationStep -> recoverRotation(loaded)
                    is RecoveryPurpose.RotationRetry -> recoverRotationRetry(loaded)
                    else -> recoverInitial(loaded, retryTransactionId = transactionId.takeIf { retryMigration })
                }
            is StoreLoad.ReadOnly -> StudioBootstrapResult.ReadOnly(loaded)
        }

    private fun migrate(
        transactionId: String,
        retry: PreparedToken? = null,
    ): StudioBootstrapResult {
        val source =
            try {
                val archives = readLegacyFiles(optionsDirectory)
                store.findSource(archives) ?: MigrationSource(transactionId, archives)
            } catch (failure: IOException) {
                return migrationRejected((failure as? StoreDataException)?.issue ?: StoreIssue.IO, retry)
            }
        val archived = store.preserveSource(source, retry)
        if (archived is JournalResult.Rejected) return migrationRejected(archived.issue, retry)

        return when (val captured = StudioLegacyCapture.read(source, transactionId, userHome)) {
            is LegacyCapture.Ready -> acceptMigration(captured.snapshot, retry)
            is LegacyCapture.Blocked -> {
                val issue =
                    when (captured.issue) {
                        LegacyCaptureIssue.INVALID_DATA -> StoreIssue.INVALID_DATA
                        LegacyCaptureIssue.PATH_CONFLICT -> StoreIssue.CONFLICT
                    }
                migrationRejected(issue, retry)
            }
        }
    }

    private fun acceptMigration(
        snapshot: LegacySnapshot,
        retry: PreparedToken?,
    ): StudioBootstrapResult {
        val planned = StudioLegacyMigration.plan(snapshot)
        if (planned !is MigrationResult.Ready) return migrationRejected(StoreIssue.INVALID_CANDIDATE, retry)
        val prepared = store.prepare(INITIAL_MIGRATION_BASE, planned.document, initialMigrationRecovery, retry)
        return when (prepared) {
            is PrepareResult.Prepared -> commitInitial(StoreLoad.Recovering(null, prepared.journal))
            is PrepareResult.Rejected -> observeRejectedPreparation(prepared.issue)
        }
    }

    private fun migrationRejected(
        issue: StoreIssue,
        retry: PreparedToken?,
    ): StudioBootstrapResult = if (retry == null) readOnly(issue) else observeRejectedPreparation(issue)

    private fun observeRejectedPreparation(issue: StoreIssue): StudioBootstrapResult =
        when (val loaded = store.load()) {
            StoreLoad.Empty -> readOnly(issue)
            is StoreLoad.Ready -> StudioBootstrapResult.Ready(loaded.document)
            is StoreLoad.Recovering -> recoverInitial(loaded, issue = issue)
            is StoreLoad.ReadOnly -> StudioBootstrapResult.ReadOnly(loaded)
        }

    private fun commitInitial(state: StoreLoad.Recovering): StudioBootstrapResult {
        val journal = state.journal
        return when (val committed = store.commit(journal.token, journal.candidate.runtime)) {
            is CommitResult.Committed -> finishAccepted(state.copy(document = committed.document))
            is CommitResult.NotCommitted ->
                StudioBootstrapResult.LegacyReadOnlyRecovery(journal.candidate, committed.issue)
            is CommitResult.OutcomeUnknown -> StudioBootstrapResult.Recovering(state)
        }
    }

    private fun recoverInitial(
        state: StoreLoad.Recovering,
        issue: StoreIssue? = null,
        retryTransactionId: String? = null,
    ): StudioBootstrapResult {
        val journal = state.journal
        if (!journal.isInitialMigration) return StudioBootstrapResult.Recovering(state)
        return when (store.resolveOutcome(journal.token)) {
            CommitResolution.Committed -> finishAccepted(state)
            CommitResolution.NotCommitted ->
                if (retryTransactionId == null) {
                    // Keep the journal as evidence of the rejected import across restarts.
                    StudioBootstrapResult.LegacyReadOnlyRecovery(journal.candidate, issue)
                } else {
                    migrate(retryTransactionId, retry = journal.token)
                }
            CommitResolution.Unknown -> StudioBootstrapResult.Recovering(state)
        }
    }

    private fun recoverRotation(state: StoreLoad.Recovering): StudioBootstrapResult {
        // Native writes require an acknowledged receipt. Leave those journals to the effect owner.
        if (!canRecoverRotation(state.journal.recovery)) return StudioBootstrapResult.Recovering(state)
        return recoverEffectFree(state)
    }

    private fun recoverEffectFree(state: StoreLoad.Recovering): StudioBootstrapResult =
        when (val settled = store.settleEffectFree(state)) {
            is StoreLoad.Ready -> StudioBootstrapResult.Ready(settled.document)
            else -> StudioBootstrapResult.Recovering(state)
        }

    private fun canRecoverRotation(plan: RecoveryPlan): Boolean =
        when (plan.purpose) {
            is RecoveryPurpose.RotationSchedule -> plan.owners.isEmpty() && plan.rotationStep == null
            is RecoveryPurpose.RotationStep -> plan.hasRotationEffects()
            else -> false
        }

    private fun recoverRotationRetry(state: StoreLoad.Recovering): StudioBootstrapResult {
        val journal = state.journal
        if (journal.hasRotationRetry()) {
            val result = store.commit(journal.token, journal.candidate.runtime)
            if (result is CommitResult.Committed && result.document == journal.candidate) {
                return finishAccepted(state.copy(document = result.document))
            }
        }
        return StudioBootstrapResult.Recovering(state)
    }

    private fun finishAccepted(state: StoreLoad.Recovering): StudioBootstrapResult =
        when (store.finishAccepted(state.journal.token)) {
            JournalResult.Acknowledged -> StudioBootstrapResult.Ready(state.journal.candidate)
            is JournalResult.Rejected -> StudioBootstrapResult.Recovering(state)
        }

    private fun readOnly(issue: StoreIssue): StudioBootstrapResult.ReadOnly =
        StudioBootstrapResult.ReadOnly(StoreLoad.ReadOnly(issue))
}
