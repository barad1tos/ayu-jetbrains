package dev.ayuislands.studio.persistence

import dev.ayuislands.licensing.TrialExpiryWarnings
import dev.ayuislands.licensing.dueTrialExpiryWarnings
import dev.ayuislands.onboarding.OnboardingOrchestrator
import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.settings.BadgeProgressEdit
import dev.ayuislands.settings.SettingsBadgeProgress
import dev.ayuislands.settings.SettingsBadges
import dev.ayuislands.settings.StartupVersionChange
import dev.ayuislands.studio.fields.editUiFields
import dev.ayuislands.studio.fields.editUiScalar
import dev.ayuislands.studio.fields.shownField
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SETTINGS_SELECTED_TAB
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Shares the appearance store's application queue without applying native effects. */
internal class StudioUiPreferenceStore(
    private val store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
    private val drafts: StudioDraftStore? = null,
) {
    private val metadata = StudioMetadataPublisher(store)
    private var pendingUpdateVersion: String? = null
    private var pendingTrialWarning: TrialExpiryWarnings? = null

    suspend fun setExpanded(
        disclosure: StudioDisclosure,
        expanded: Boolean,
        operation: UUID,
    ): StudioDisclosureSave =
        withLatestPreferences { loaded ->
            when (loaded) {
                is StoreLoad.Ready -> saveDisclosure(loaded.document, disclosure, expanded, operation)
                is StoreLoad.Recovering -> StudioDisclosureSave.Pending
                else -> StudioDisclosureSave.Failed(null)
            }
        }

    suspend fun markOnboardingShown(
        wizard: WizardAction.Open,
        operation: UUID,
    ): Submission<StudioDocument> = editPreference(wizard.shownField, RawValue.BooleanValue(true), operation)

    suspend fun prepareStartupOnboarding(
        isReturningUser: Boolean,
        isLicensedOrGrace: Boolean,
        operation: UUID,
    ): Submission<WizardAction> =
        withLatestPreferences { loaded ->
            if (loaded !is StoreLoad.Ready) return@withLatestPreferences checkNotNull(blockedSubmission(loaded))
            val before = loaded.document
            val settings = before.discoverySettings()
            val action =
                OnboardingOrchestrator.resolve(
                    isLicensedOrGrace = isLicensedOrGrace,
                    freeOnboardingShown = settings.freeOnboardingShown,
                    premiumOnboardingShown = settings.premiumOnboardingShown,
                    isReturningUser = isReturningUser,
                )
            val after =
                if (isReturningUser && !settings.freeOnboardingShown) {
                    before.editUiScalar(
                        WizardAction.ShowFreeWizard.shownField,
                        RawValue.BooleanValue(true),
                        operation.toString(),
                    )
                } else {
                    before
                }
            publishConfirmed(before, after, action)
        }

    suspend fun prepareTrialExpiryWarning(
        daysRemaining: Long,
        operation: UUID,
    ): Submission<Boolean> =
        withLatestPreferences { loaded ->
            if (loaded !is StoreLoad.Ready) return@withLatestPreferences checkNotNull(blockedSubmission(loaded))
            val before = loaded.document
            val settings = before.discoverySettings()
            val warnings =
                dueTrialExpiryWarnings(
                    daysRemaining,
                    sevenDayShown = settings.trialExpiryWarningShown,
                    threeDayShown = settings.trialExpiry3DayWarningShown,
                )
            if (warnings == null) {
                val recovered = pendingTrialWarning?.isRecorded(settings) == true
                pendingTrialWarning = null
                return@withLatestPreferences Submission.Admitted(recovered)
            }
            val after = before.editUiFields(warnings.markerEdits(), operation.toString())
            val recorded = publishConfirmed(before, after, true)
            when (recorded) {
                is Submission.Admitted -> pendingTrialWarning = null
                is Submission.Recovery -> {
                    if (recorded.transactionId == after.header.transactionId) pendingTrialWarning = warnings
                }

                else -> Unit
            }
            recorded
        }

    suspend fun markWhatsNewShown(
        version: String,
        operation: UUID,
    ): Submission<StudioDocument> = editPreference("lastWhatsNewShownVersion", RawValue.Text(version), operation)

    suspend fun markTrialEndShown(operation: UUID): Submission<StudioDocument> =
        editPreference("trialExpiredNotified", RawValue.BooleanValue(true), operation)

    suspend fun recordSettingsVisit(
        section: StudioSettingsSection?,
        seen: List<String>,
        operation: UUID,
    ): Submission<StudioDocument> =
        withLatestPreferences { loaded ->
            if (loaded !is StoreLoad.Ready) return@withLatestPreferences checkNotNull(blockedSubmission(loaded))
            val before = loaded.document
            val after = before.editSettingsVisit(section, seen, operation.toString())
            confirmPublication(after, publish(before, after)) { after }
        }

    suspend fun recordStartupVersion(
        version: String,
        operation: UUID,
    ): Submission<StartupVersionChange> =
        withLatestPreferences { loaded ->
            if (loaded !is StoreLoad.Ready) return@withLatestPreferences checkNotNull(blockedSubmission(loaded))
            val before = loaded.document
            val settings = before.discoverySettings()
            val change = StartupVersionChange.compare(settings.lastSeenVersion, version)
            val nowMs = System.currentTimeMillis()
            val after = before.editStartupVersion(settings, change, version, nowMs, operation.toString())
            val notice =
                if (change == StartupVersionChange.UNCHANGED && pendingUpdateVersion == version) {
                    StartupVersionChange.UPDATED
                } else {
                    change
                }
            val written = publishConfirmed(before, after, notice)
            when (written) {
                is Submission.Admitted -> pendingUpdateVersion = null
                is Submission.Recovery -> if (notice == StartupVersionChange.UPDATED) pendingUpdateVersion = version
                else -> Unit
            }
            written
        }

    private fun <T> publishConfirmed(
        before: StudioDocument,
        after: StudioDocument,
        result: T,
    ): Submission<T> {
        if (after == before) return Submission.Admitted(result)
        val written =
            metadata.write(before.header.revision, after, StudioTarget.Global, ::publishImmediately) { result }
        return confirmPublication(after, written) { result }
    }

    private inline fun <T> confirmPublication(
        after: StudioDocument,
        written: Submission<T>,
        confirmed: () -> T,
    ): Submission<T> {
        if (written !is Submission.Recovery) return written

        // Visible feedback depends on durable acceptance. Cleanup may still be pending.
        if (store.confirmedDocument?.header != after.header) metadata.load()
        return if (store.confirmedDocument?.header == after.header) Submission.Admitted(confirmed()) else written
    }

    private suspend fun editPreference(
        fieldName: String,
        value: RawValue,
        operation: UUID,
    ): Submission<StudioDocument> =
        withLatestPreferences { loaded ->
            if (loaded !is StoreLoad.Ready) return@withLatestPreferences checkNotNull(blockedSubmission(loaded))
            val before = loaded.document
            val after = before.editUiScalar(fieldName, value, operation.toString())
            publish(before, after)
        }

    private suspend fun <T> withLatestPreferences(consume: (StoreLoad) -> T): T =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = metadata.load()
                consume(drafts?.settleSaveBeforeMetadata(loaded) ?: loaded)
            }
        }

    private fun saveDisclosure(
        before: StudioDocument,
        disclosure: StudioDisclosure,
        expanded: Boolean,
        operation: UUID,
    ): StudioDisclosureSave {
        val after = disclosure.edit(before, expanded, operation.toString())
        return when (publish(before, after)) {
            is Submission.Admitted -> StudioDisclosureSave.Saved(expanded)
            is Submission.Recovery -> StudioDisclosureSave.Pending
            else -> StudioDisclosureSave.Failed(disclosure.expanded(before.auxiliary.ui))
        }
    }

    private fun publish(
        before: StudioDocument,
        after: StudioDocument,
    ): Submission<StudioDocument> =
        if (after ==
            before
        ) {
            Submission.Admitted(before)
        } else {
            metadata.write(before.header.revision, after, StudioTarget.Global)
        }
}

private fun StudioDocument.editStartupVersion(
    settings: AyuSettingsView,
    change: StartupVersionChange,
    version: String,
    nowMs: Long,
    operation: String,
): StudioDocument {
    val badges = SettingsBadges.startupProgress(settings.badgeProgress(), change, nowMs, SettingsBadges.studioRegistry)
    return editUiFields(
        badges.fields() + ("lastSeenVersion" to RawValue.Text(version)),
        operation,
    )
}

private fun StudioDocument.editSettingsVisit(
    section: StudioSettingsSection?,
    seen: List<String>,
    operation: String,
): StudioDocument {
    val settings = discoverySettings()
    val visible = settings.pendingBadges().filter { it.id in seen }
    val edits =
        buildMap {
            if (section != null) put(SETTINGS_SELECTED_TAB, RawValue.Integer(section.ordinal))
            if (visible.isNotEmpty()) {
                val badges = BadgeProgressEdit(settings.badgeProgress())
                visible.forEach { badges.acknowledge(it.id) }
                putAll(badges.result().fields())
            }
        }
    return editUiFields(edits, operation)
}

internal fun StudioDocument.pendingStudioBadgeIds(): StudioList<String> =
    StudioList(discoverySettings().pendingBadges().map { it.id })

internal fun StudioDocument.hasSeenVersion(): Boolean = discoverySettings().lastSeenVersion != null

private fun StudioDocument.discoverySettings(): AyuSettingsView =
    checkNotNull(StudioLegacyProjection.project(this, StudioTarget.Global)).settings

private fun TrialExpiryWarnings.markerEdits(): Map<String, RawValue> =
    buildMap {
        if (markSevenDay) put("trialExpiryWarningShown", RawValue.BooleanValue(true))
        if (markThreeDay) put("trialExpiry3DayWarningShown", RawValue.BooleanValue(true))
    }

private fun TrialExpiryWarnings.isRecorded(settings: AyuSettingsView): Boolean =
    (!markSevenDay || settings.trialExpiryWarningShown) && (!markThreeDay || settings.trialExpiry3DayWarningShown)

private fun AyuSettingsView.badgeProgress() =
    SettingsBadgeProgress(acknowledgedSettingsBadges, settingsBadgeDeadlines, settingsBadgesExpireAtMs)

private fun AyuSettingsView.pendingBadges() =
    SettingsBadges.pendingStudioAnchors(lastSeenVersion, acknowledgedSettingsBadges)

private fun SettingsBadgeProgress.fields(): Map<String, RawValue> {
    val deadlineEntries = deadlines.map { (id, deadline) -> RawValue.Entry(id, RawValue.Text(deadline)) }
    return mapOf(
        "acknowledgedSettingsBadges" to RawValue.OrderedSet(StudioList(acknowledged)),
        "settingsBadgeDeadlines" to RawValue.OrderedMap(StudioList(deadlineEntries)),
        "settingsBadgesExpireAtMs" to RawValue.LongValue(legacyExpiryMs),
    )
}
