package dev.ayuislands.studio.persistence

import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.settings.SettingsBadgeProgress
import dev.ayuislands.settings.SettingsBadges
import dev.ayuislands.settings.StartupVersionChange
import dev.ayuislands.studio.fields.editUiFields
import dev.ayuislands.studio.fields.editUiScalar
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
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

    suspend fun markWhatsNewShown(
        version: String,
        operation: UUID,
    ): Submission<StudioDocument> = editPreference("lastWhatsNewShownVersion", RawValue.Text(version), operation)

    suspend fun recordStartupVersion(
        version: String,
        operation: UUID,
    ): Submission<StartupVersionChange> =
        withLatestPreferences { loaded ->
            if (loaded !is StoreLoad.Ready) return@withLatestPreferences checkNotNull(blockedSubmission(loaded))
            val before = loaded.document
            val settings = checkNotNull(StudioLegacyProjection.project(before, StudioTarget.Global)).settings
            val change = StartupVersionChange.compare(settings.lastSeenVersion, version)
            val nowMs = System.currentTimeMillis()
            val after = before.editStartupVersion(settings, change, version, nowMs, operation.toString())
            val notice =
                if (change == StartupVersionChange.UNCHANGED && pendingUpdateVersion == version) {
                    StartupVersionChange.UPDATED
                } else {
                    change
                }
            val written = publishStartup(before, after, notice)
            when (written) {
                is Submission.Admitted -> pendingUpdateVersion = null
                is Submission.Recovery -> if (notice == StartupVersionChange.UPDATED) pendingUpdateVersion = version
                else -> Unit
            }
            written
        }

    private fun publishStartup(
        before: StudioDocument,
        after: StudioDocument,
        notice: StartupVersionChange,
    ): Submission<StartupVersionChange> {
        if (after == before) return Submission.Admitted(notice)
        val written =
            metadata.write(before.header.revision, after, StudioTarget.Global, ::publishImmediately) { notice }
        if (written !is Submission.Recovery) return written

        // The notice depends on durable acceptance. Cleanup may still be pending.
        if (store.confirmedDocument?.header != after.header) metadata.load()
        return if (store.confirmedDocument?.header == after.header) Submission.Admitted(notice) else written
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
    val previous =
        SettingsBadgeProgress(
            settings.acknowledgedSettingsBadges,
            settings.settingsBadgeDeadlines,
            settings.settingsBadgesExpireAtMs,
        )
    val badges = SettingsBadges.startupProgress(previous, change, nowMs)
    val deadlines = badges.deadlines.map { (id, deadline) -> RawValue.Entry(id, RawValue.Text(deadline)) }
    return editUiFields(
        mapOf(
            "lastSeenVersion" to RawValue.Text(version),
            "acknowledgedSettingsBadges" to RawValue.OrderedSet(StudioList(badges.acknowledged)),
            "settingsBadgeDeadlines" to RawValue.OrderedMap(StudioList(deadlines)),
            "settingsBadgesExpireAtMs" to RawValue.LongValue(badges.legacyExpiryMs),
        ),
        operation,
    )
}

private val WizardAction.Open.shownField: String
    get() =
        when (this) {
            WizardAction.ShowFreeWizard -> "freeOnboardingShown"
            WizardAction.ShowPremiumWizard -> "premiumOnboardingShown"
        }
