package dev.ayuislands.studio.persistence

import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.settings.StartupVersionChange
import dev.ayuislands.studio.model.DraftDiscard
import dev.ayuislands.studio.model.DraftDiscardReadback
import dev.ayuislands.studio.model.DraftRestore
import dev.ayuislands.studio.model.DraftRestoreReadback
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.SessionAvailability
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Shares the application writer and keeps pending draft decisions across Settings calls. */
internal class StudioSettingsPersistence(
    store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
    private val transactionId: () -> String,
) {
    private val drafts = StudioDraftStore(store)
    private val preferences = StudioUiPreferenceStore(store, queue, ioDispatcher, drafts)

    suspend fun saveDraft(record: StudioSessionRecord): DraftWriteResult =
        writeDraft { drafts.save(record, transactionId()) }

    suspend fun retireDraft(sessionId: String): DraftWriteResult =
        writeDraft { drafts.finish(sessionId, SessionAvailability.RETIRED, transactionId()) }

    suspend fun restoreDraft(
        request: DraftRestore,
        attached: Set<String>,
    ): DraftRestoreReadback = writeDraft { drafts.restoreWithReadback(request, attached) }

    suspend fun discardDraft(
        request: DraftDiscard,
        attached: Set<String>,
    ): DraftDiscardReadback = writeDraft { drafts.discardWithReadback(request, attached) }

    suspend fun setExpanded(
        disclosure: StudioDisclosure,
        expanded: Boolean,
        operation: UUID,
    ): StudioDisclosureSave = preferences.setExpanded(disclosure, expanded, operation)

    suspend fun markOnboardingShown(
        wizard: WizardAction.Open,
        operation: UUID,
    ): Submission<StudioDocument> = preferences.markOnboardingShown(wizard, operation)

    suspend fun prepareStartupOnboarding(
        isReturningUser: Boolean,
        isLicensedOrGrace: Boolean,
        operation: UUID,
    ): Submission<WizardAction> = preferences.prepareStartupOnboarding(isReturningUser, isLicensedOrGrace, operation)

    suspend fun prepareTrialExpiryWarning(
        daysRemaining: Long,
        operation: UUID,
    ): Submission<Boolean> = preferences.prepareTrialExpiryWarning(daysRemaining, operation)

    suspend fun markTrialEndShown(operation: UUID): Submission<StudioDocument> =
        preferences.markTrialEndShown(operation)

    suspend fun markWhatsNewShown(
        version: String,
        operation: UUID,
    ): Submission<StudioDocument> = preferences.markWhatsNewShown(version, operation)

    suspend fun recordSettingsVisit(
        section: StudioSettingsSection?,
        seen: List<String>,
        operation: UUID,
    ): Submission<StudioDocument> = preferences.recordSettingsVisit(section, seen, operation)

    suspend fun recordStartupVersion(
        version: String,
        operation: UUID,
    ): Submission<StartupVersionChange> = preferences.recordStartupVersion(version, operation)

    private suspend fun <T> writeDraft(write: () -> T): T = queue.withLock { withContext(ioDispatcher) { write() } }
}
