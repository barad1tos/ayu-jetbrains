package dev.ayuislands.integration

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.ui.StudioAccentSettingsScenarios

class StudioSettingsHostTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testAccentAppliesAndReopensInTheNativeSettingsPanel() = StudioAccentSettingsScenarios.previewApplyAndReopen()

    fun testNativeAccentRollbackRetainsForeignChanges() = StudioAccentSettingsScenarios.restoreOwnedValues()

    fun testNativeDialogApplyAndCancelPreserveAcceptedAppearance() =
        StudioAccentSettingsScenarios.nativeDialogApplyAndCancel()

    fun testSettingsUsesTheProjectCapturedAtOpen() {
        val key = StudioProjectKey(checkNotNull(AccentResolver.projectKey(project)))
        StudioAccentSettingsScenarios.keepSettingsProject(key)
    }

    fun testNativeOverridePinsDraftAndApply() = StudioAccentSettingsScenarios.editOverridePins(project)

    fun testPinFromProjectSettingsKeepsTheGlobalAccent() =
        StudioAccentSettingsScenarios.pinGlobalAccentFromProjectSettings(project)

    fun testProjectIconAccentFollowsTheSettingsDraft() = StudioAccentSettingsScenarios.editProjectIconAccent(project)

    fun testOverridesExplainAccentAndStageActions() = StudioAccentSettingsScenarios.editProjectAccentRules(project)

    fun testReleaseOnlyTheActiveProjectAccent() = StudioAccentSettingsScenarios.releaseProjectAccent(project)

    fun testBlankStoredLanguageRuleCanBeCleared() = StudioAccentSettingsScenarios.clearBlankLanguageRule(project)

    fun testRescanUpdatesOverridesBeforeThePanelIsShown() =
        StudioAccentSettingsScenarios.refreshUnshownDiagnostics(project)

    fun testChromeTintingPreservesLegacyChoicesAndStagesEdits() = StudioAccentSettingsScenarios.editChromeTinting()

    fun testRotationAndQuickSwitcherSettingsStageAndReopen() = StudioAccentSettingsScenarios.editAccentRotation()

    fun testAccentElementsPreviewStageAndReopen() = StudioAccentSettingsScenarios.editAccentElements()

    fun testAccentElementsShowsTheLinkedGlowWidth() = StudioAccentSettingsScenarios.linkedAccentWidth()

    fun testResetAccentRequiresConfirmationAndApply() = StudioAccentSettingsScenarios.resetAccent()

    fun testResetAccentReplacesTheRetainedProjectColor() = StudioAccentSettingsScenarios.resetRetainedAccent()

    fun testDraftReleasesOnlyTheRetainedPin() = StudioAccentSettingsScenarios.previewRetainedPin()

    fun testGlowAndVcsShareTheSettingsDraft() = StudioAccentSettingsScenarios.editGlowAndVcs()

    fun testProfileSelectionUpdatesGlowAndVcs() = StudioAccentSettingsScenarios.previewGlowAndVcsProfile()

    fun testLicenseLossKeepsGlowAndVcsDrafts() = StudioAccentSettingsScenarios.keepPremiumEffectDrafts()

    fun testWorkspaceAndPluginsUseSharedSettingsDraft() = StudioAccentSettingsScenarios.editSharedTabs()

    fun testLicenseLossKeepsSharedDraftsAndFreePluginEdits() = StudioAccentSettingsScenarios.keepPremiumSharedDrafts()

    fun testFontUsesTheSettingsDraftForEnableAndReapply() = StudioAccentSettingsScenarios.editFontTab()

    fun testFontInventoryRefreshAfterCancelKeepsTheDraftClean() = StudioAccentSettingsScenarios.refreshFontInventory()

    fun testSyntaxKeepsProDraftsAndAppliesFreePresets() = StudioAccentSettingsScenarios.editSyntaxTab()

    fun testCreateProfileStagesTheExactDraftWithoutActivatingIt() = StudioAccentSettingsScenarios.createProfile()

    fun testRenameFromWorkingCopyPreservesCurrentUntilApply() = StudioAccentSettingsScenarios.renameWorkingCopy()

    fun testRenameAndUpdateProfilePreserveItsIdentityAndOrder() = StudioAccentSettingsScenarios.editSavedProfile()

    fun testProfileNameDialogRetainsInvalidTextForCorrection() = StudioAccentSettingsScenarios.validateProfileName()

    fun testProfileApplyCanKeepTheCapturedSnapshot() = StudioAccentSettingsScenarios.reviewProfileCapture(true)

    fun testProfileApplyCanRefreshTheCapturedSnapshot() = StudioAccentSettingsScenarios.reviewProfileCapture(false)

    fun testProfilePickerUsesTheStagedUpdate() = StudioAccentSettingsScenarios.selectUpdatedProfile()

    fun testProfilePickerRefreshesAnUneditedDraft() =
        StudioAccentSettingsScenarios.selectUpdatedProfile(openFirst = true)

    fun testHiddenProfileCaptureCanReturnToSettings() = StudioAccentSettingsScenarios.returnFromHiddenCapture()

    fun testRemovingProfileKeepsClosedProjectAppearance() = StudioAccentSettingsScenarios.removeReferencedProfile()

    fun testRemovingBrowsedProfileDoesNotActivateIt() = StudioAccentSettingsScenarios.removeBrowsedProfile()

    fun testRestoringSavedDraftLeavesCurrentUntilApply() = StudioAccentSettingsScenarios.restoreSavedDraft()

    fun testRestoreKeepsTheDraftWhenTheProjectWasReplaced() {
        val key = StudioProjectKey(checkNotNull(AccentResolver.projectKey(project)))
        StudioAccentSettingsScenarios.keepDraftForReplacedProject(key)
    }

    fun testRestoredDraftDisappearsFromAnotherSettingsWindow() =
        StudioAccentSettingsScenarios.refreshStaleRecoveryMenu()

    fun testRetryRestoresDraftAfterLostAcknowledgement() = StudioAccentSettingsScenarios.retrySavedDraftRestore()

    fun testDiscardSavedDraftRequiresConfirmation() = StudioAccentSettingsScenarios.discardSavedDraft()

    fun testStaleDiscardCannotRetireRestoredDraft() = StudioAccentSettingsScenarios.discardAlreadyRestoredDraft()

    fun testFailedDiscardKeepsTheDraftAndRefreshesCurrent() = StudioAccentSettingsScenarios.retrySavedDraftDiscard()

    fun testHiddenDraftReviewCanReturnEditAndDiscard() = StudioAccentSettingsScenarios.reviewHiddenDraft()

    fun testHiddenDraftReviewStagesUserAndFactorySnapshots() = StudioAccentSettingsScenarios.saveHiddenDrafts()

    fun testHiddenFontReapplyCanReturnToItsDraft() = StudioAccentSettingsScenarios.reviewHiddenReapply()

    fun testSettingsConflictDefaultsToKeepLatest() =
        StudioAccentSettingsScenarios.reviewPersistedConflict(keepLatest = true)

    fun testSettingsConflictCanUseMyChange() = StudioAccentSettingsScenarios.reviewPersistedConflict(keepLatest = false)

    fun testSettingsConflictKeepsPerSettingChoices() = StudioAccentSettingsScenarios.reviewMixedConflicts()

    fun testSettingsConflictFollowsProfileSnapshotReview() = StudioAccentSettingsScenarios.reviewCaptureBeforeConflict()
}
