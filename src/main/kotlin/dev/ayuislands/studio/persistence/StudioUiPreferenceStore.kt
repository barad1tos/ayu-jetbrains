package dev.ayuislands.studio.persistence

import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.studio.fields.editUiScalar
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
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
    store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
    private val drafts: StudioDraftStore? = null,
) {
    private val metadata = StudioMetadataPublisher(store)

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

private val WizardAction.Open.shownField: String
    get() =
        when (this) {
            WizardAction.ShowFreeWizard -> "freeOnboardingShown"
            WizardAction.ShowPremiumWizard -> "premiumOnboardingShown"
        }
