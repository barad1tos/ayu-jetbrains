package dev.ayuislands.studio.ui

import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.testFramework.TestActionEvent
import com.intellij.ui.EditorTextField
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.ActionLink
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.accent.AccentResolutionStep
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AccentUiPolicy
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ChromeSupport
import dev.ayuislands.accent.ExternalAccentSource
import dev.ayuislands.accent.ProjectLanguageDetectionListener
import dev.ayuislands.accent.ProjectLanguageDetector
import dev.ayuislands.accent.ProjectLanguageVerdict
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.StepOutcome
import dev.ayuislands.accent.UiDefaultsOwnership
import dev.ayuislands.accent.accentUiPolicy
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.accent.toolbar.QuickSwitcherProfilesSection
import dev.ayuislands.accent.toolbar.popup.AccentStripe
import dev.ayuislands.font.FontPreset
import dev.ayuislands.font.FontStatus
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.rotation.RotationOutput
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.rotation.nextPresetHex
import dev.ayuislands.settings.SyntaxPreviewComponent
import dev.ayuislands.settings.mappings.LanguageMapping
import dev.ayuislands.settings.mappings.MappingPrompts
import dev.ayuislands.settings.mappings.ProjectLanguageResolutionPanel
import dev.ayuislands.settings.mappings.ProjectMapping
import dev.ayuislands.studio.FaultingStudioFiles
import dev.ayuislands.studio.IoBoundary
import dev.ayuislands.studio.IoEvent
import dev.ayuislands.studio.IoOperation
import dev.ayuislands.studio.StudioApplication
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioBootstrap
import dev.ayuislands.studio.StudioBootstrapResult
import dev.ayuislands.studio.StudioObservations
import dev.ayuislands.studio.StudioTestThemeHost
import dev.ayuislands.studio.journalRecord
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.CatalogIntent
import dev.ayuislands.studio.model.ConflictChoice
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.FontAvailability
import dev.ayuislands.studio.model.FontObservation
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.LimitationReason
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.SETTINGS_SELECTED_TAB
import dev.ayuislands.studio.model.SessionAvailability
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioAccentContinuation
import dev.ayuislands.studio.model.StudioAcceptedInput
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinRow
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.model.selectedSettingsSection
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioDraftStore
import dev.ayuislands.studio.persistence.StudioTargetLifetime
import dev.ayuislands.studio.persistence.StudioUiPreferenceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.RotationReadbackContext
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.SettlementProblem
import dev.ayuislands.studio.session.StudioAccentContinuationPolicy
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentObservation
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioAccentUiOperation
import dev.ayuislands.studio.session.StudioAccentUiOwner
import dev.ayuislands.studio.session.StudioAccentUiSelection
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.StudioDraftPolicy
import dev.ayuislands.studio.session.StudioFontTerminal
import dev.ayuislands.studio.session.StudioGlowProjection
import dev.ayuislands.studio.session.StudioLastProjectClose
import dev.ayuislands.studio.session.StudioLastProjectObservation
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioOverrideEdits
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioQuickToggle
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.StudioVcsProjection
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.observeStudioProcess
import dev.ayuislands.studio.session.withAccent
import dev.ayuislands.studio.session.withSystemAppearance
import dev.ayuislands.theme.AyuEditorSchemeBinder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.event.ActionEvent
import java.awt.event.ContainerAdapter
import java.awt.event.ContainerEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.beans.PropertyChangeListener
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.swing.AbstractButton
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JRadioButton
import javax.swing.JSlider
import javax.swing.JTabbedPane
import javax.swing.JToggleButton
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.text.JTextComponent
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class StudioAccentSettingsFlowTest {
    @BeforeTest
    fun provideDisclosureShortcuts() {
        mockkStatic(ActionManager::class)
        every { ActionManager.getInstance() } returns mockk(relaxed = true)
    }

    @AfterTest
    fun restoreActionManager() {
        SwingUtilities.invokeAndWait {}
        unmockkStatic(ActionManager::class)
    }

    @Test
    fun `application storage restores drafts and keeps disclosure after Cancel`() =
        StudioAccentSettingsScenarios.useApplicationStorage()

    @Test
    fun `Settings restores the last visited section independently of Apply and Cancel`() =
        StudioAccentSettingsScenarios.rememberNavigation()

    @Test
    fun `Review new settings clears a tab marker only after its visit is stored`() =
        StudioAccentSettingsScenarios.reviewNewSettings()

    @Test
    fun `A confirmed Glow visit clears visible badges while cleanup is pending`() =
        StudioAccentSettingsScenarios.reviewGlowDuringCleanup()

    @Test
    fun `Collapsed Overrides retains its badge until the controls are shown`() =
        StudioAccentSettingsScenarios.reviewOverrides()

    @Test
    fun `Settings dialog honors the application settlement and retires only unaccepted work`() =
        StudioAccentSettingsScenarios.settingsDialogLifecycle()

    @Test
    fun `Settings keeps the project captured when the dialog opened`() =
        StudioAccentSettingsScenarios.keepSettingsProject()

    @Test
    fun `Settings restores its project draft after focus moves away`() =
        StudioAccentSettingsScenarios.restoreSettingsProjectDraft()

    @Test
    fun `Restore qualifies the opening project and generation`() {
        val target = StudioTarget.Project(StudioProjectKey("/workspace/settings"))
        val captured = TargetObservation(target, 1, TargetPresence.ACTIVE)
        val inactive = captured.copy(presence = TargetPresence.INACTIVE)
        val unavailable = captured.copy(presence = TargetPresence.UNAVAILABLE)
        assertEquals(inactive, qualifyDraftRestoreTarget(captured, inactive))
        assertEquals(unavailable, qualifyDraftRestoreTarget(captured, captured.copy(generation = 2)))
        assertEquals(unavailable, qualifyDraftRestoreTarget(captured, captured.copy(target = StudioTarget.Global)))
    }

    @Test
    fun `Restore stops if Settings becomes busy during target lookup`() =
        StudioAccentSettingsScenarios.stopRestoreWhenTargetLookupIsPending()

    @Test
    fun `Settings reports modal cancellation and unconfirmed discard without undoing an accepted change`() =
        StudioAccentSettingsScenarios.settingsDialogCancellation()

    @Test
    fun `Settings reports accepted effect limitations through native notifications`() =
        StudioAccentSettingsScenarios.settingsDialogLimitations()

    @Test
    fun `Settings Apply explains why the dialog stays open`() {
        val recovery = ApplyExecution(ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed), failure = null)
        val cases =
            mapOf(
                Submission.NoChanges to null,
                Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED) to
                    "Ayu Islands Pro is required for the selected changes.",
                Submission.Blocked(AcceptanceBlock.ACTIVATE_TARGET) to
                    "Return to the IDE window where you opened Settings, then retry Apply.",
                Submission.Blocked(AcceptanceBlock.TARGET_REPLACED) to
                    "The project changed while Settings was open. Reopen Settings to continue.",
                Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE) to
                    "The original project is unavailable. Reopen Settings to continue.",
                Submission.Blocked(AcceptanceBlock.INVALID_REQUEST) to
                    "Changes could not be applied. Review your settings and try again.",
                Submission.Review(StudioList(listOf(AcceptanceReview.LiveSession("settings-session")))) to
                    "Review your pending changes to finish applying them.",
                Submission.Recovery("transaction") to "Settings recovery needs attention. Retry Apply.",
                Submission.Admitted(recovery) to "Settings recovery needs attention. Retry Apply.",
                Submission.FlushFailed("save-unconfirmed") to "Draft not saved. Retry Apply.",
                Submission.StoreUnavailable(StoreIssue.CLOSED) to
                    "Ayu Islands settings storage is unavailable. Retry Apply.",
            )
        for (submission in cases.keys) {
            assertEquals(cases.getValue(submission), studioSettingsApplyNotice(submission))
        }
    }

    @Test
    fun `Quick Switcher reviews an unsaved edit in open Settings`() = StudioAccentSettingsScenarios.reviewOpenSettings()

    @Test
    fun `Quick Switcher profile activation respects an unsaved Settings preview`() =
        StudioAccentSettingsScenarios.reviewPopupProfile()

    @Test
    fun `Free profile activation keeps unavailable preferences and survives reopening`() =
        StudioAccentSettingsScenarios.activateFreePopupProfile()

    @Test
    fun `a popup requires fresh selection after the displayed profile changes`() =
        StudioAccentSettingsScenarios.rejectChangedPopupProfile()

    @Test
    fun `a profile popup cannot apply against a newer target generation`() =
        StudioAccentSettingsScenarios.rejectStaleProfileTarget()

    @Test
    fun `a profile font that cannot be used gives a recovery action before applying`() =
        StudioAccentSettingsScenarios.explainUnavailableProfileFont()

    @Test
    fun `closing a profile popup leaves its explicit activation to settle`() =
        StudioAccentSettingsScenarios.settleClosedProfilePopup()

    @Test
    fun `native failure preserves the active appearance and allows retrying a profile`() =
        StudioAccentSettingsScenarios.retryFailedPopupProfile()

    @Test
    fun `selecting the stored color from the popup replaces the retained project accent`() =
        StudioAccentSettingsScenarios.chooseRetainedAccentFromPopup()

    @Test
    fun `the popup saves external accent and manual source together`() =
        StudioAccentSettingsScenarios.chooseExternalAccentFromPopup()

    @Test
    fun `remembered popup themes survive reopen and preserve newer System choices`() =
        StudioAccentSettingsScenarios.rememberPopupThemes()

    @Test
    fun `a popup reapplies a remembered theme and restores both native choices on failure`() =
        StudioAccentSettingsScenarios.applyPopupThemeAndScheme()

    @Test
    fun `a popup theme change waits for an unsaved Settings edit`() = StudioAccentSettingsScenarios.reviewPopupTheme()

    @Test
    fun `pinning from the popup preserves ordered mappings and survives rollback and reopen`() =
        StudioAccentSettingsScenarios.pinAccentFromPopup()

    @Test
    fun `quick system accent switch preserves the global rule through rejection and reopen`() =
        StudioAccentSettingsScenarios.toggleSystemAccentFromPopup()

    @Test
    fun `Global keeps the visible pin through an unrelated repaint and a failed color change`() =
        StudioAccentSettingsScenarios.applyRetainedAccentToSwing()

    @Test
    fun `choosing the saved swatch replaces the retained visible pin`() =
        StudioAccentSettingsScenarios.chooseSavedSwatch()

    @Test
    fun `choosing the saved swatch requires review when Current changes`() =
        StudioAccentSettingsScenarios.reviewSavedSwatch()

    @Test
    fun `editing the retained pin replaces only the held accent`() = StudioAccentSettingsScenarios.replaceRetainedPin()

    @Test
    fun `choosing a manual external color replaces the retained pin`() =
        StudioAccentSettingsScenarios.replaceRetainedExternalAccent()

    @Test
    fun `a masked profile edit keeps the held accent until the system policy changes`() =
        StudioAccentSettingsScenarios.replaceOnSystemPolicyChange()

    @Test
    fun `rotation Apply writes the prepared color to native Swing defaults`() =
        StudioAccentSettingsScenarios.applyRotationToSwing()

    @Test
    fun `Accent apply without Swing changes skips unavailable process observation`() =
        StudioAccentSettingsScenarios.applyWithoutAccentWrites()

    @Test
    fun `focus applies the saved project accent without a rotation checkpoint`() =
        StudioAccentSettingsScenarios.applyFocusedAccentToSwing()

    @Test
    fun `profile preview cancel manual apply and reopen`() = StudioAccentSettingsScenarios.previewApplyAndReopen()

    @Test
    fun `factory caption offers editing only while the draft is editable`() =
        StudioAccentSettingsScenarios.checkFactoryCaption()

    @Test
    fun `the six accent sections expose their current values without extra navigation`() =
        StudioAccentSettingsScenarios.inspectAccentSummaries()

    @Test
    fun `accent pin counts stay visible with large text and return to one line`() {
        SwingUtilities.invokeAndWait {
            val group = StudioAccentGroup("Overrides") {}
            val counts = "12345 projects · 123 languages"
            group.summarize(counts, AccentHex.require("#5CCFE6"))
            val button = group.components.filterIsInstance<JToggleButton>().single()
            val status = button.components.filterIsInstance<JLabel>().single { it.text == counts }
            status.font = status.font.deriveFont(32f)
            val wide = button.preferredSize.width
            for (width in listOf(wide, 374, wide)) {
                repeat(3) {
                    button.setSize(width, button.preferredSize.height)
                    button.doLayout()
                }
                assertTrue(button.bounds.contains(status.bounds))
                assertTrue(status.width >= status.preferredSize.width)
                assertTrue(status.height >= status.preferredSize.height)
                assertTrue("12345 projects" in status.text && "123 languages" in status.text)
            }
            assertEquals(counts, status.text)
        }
    }

    @Test
    fun `editor scheme sync is shared and saves only through apply`() =
        StudioAccentSettingsScenarios.editEditorSchemeSync()

    @Test
    fun `chrome tinting preserves legacy choices and stages edits`() = StudioAccentSettingsScenarios.editChromeTinting()

    @Test
    fun `chrome tint summary uses the applied percentage after reopening`() =
        StudioAccentSettingsScenarios.reopenChromeIntensity()

    @Test
    fun `rotation and Quick Switcher preferences stage and reopen`() =
        StudioAccentSettingsScenarios.editAccentRotation()

    @Test
    fun `Accent Elements edits change only the local Draft sample`() =
        StudioAccentSettingsScenarios.previewAccentElements()

    @Test
    fun `Accent Elements shows the linked width and keeps the manual value`() =
        StudioAccentSettingsScenarios.linkedAccentWidth()

    @Test
    fun `failed apply preserves newer native values`() = StudioAccentSettingsScenarios.restoreOwnedValues()

    @Test
    fun `stale prepared write is rejected`() = StudioAccentSettingsScenarios.rejectStalePreparation()

    @Test
    fun `cancelled caller does not leave the retired draft open`() =
        StudioAccentSettingsScenarios.finishCancelledRetirement()

    @Test
    fun `cancel leaves accepted cleanup available for repeated apply`() =
        StudioAccentSettingsScenarios.resumeAcceptedCleanup()

    @Test
    fun `apply settles accepted cleanup before submitting a newer draft`() =
        StudioAccentSettingsScenarios.applyNewDraftAfterCleanup()

    @Test
    fun `an unconfirmed cancel quarantines its draft before the next apply`() =
        StudioAccentSettingsScenarios.quarantineUnconfirmedRetirement()
}

internal object StudioAccentSettingsScenarios {
    private val edt =
        object : CoroutineDispatcher() {
            override fun dispatch(
                context: CoroutineContext,
                block: Runnable,
            ) = SwingUtilities.invokeLater(block)
        }

    fun useApplicationStorage() {
        val root = createTempDirectory("studio-settings")
        try {
            val options = Files.createDirectory(root.resolve("options"))
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    val application =
                        StudioApplication(
                            openStore = { StudioAppearanceStore(openStudioFiles(root.resolve("studio"))) },
                            bootstrap = { store -> StudioBootstrap(store, options, root.toString()) },
                            ioDispatcher = io,
                            observations =
                                StudioObservations(applyInputs = { _, _ -> error("Apply was not requested") }),
                            applyLeases = StudioApplyLeases({ error("No native writes expected") }, { _, _ -> null }),
                            transactionId = { UUID.randomUUID().toString() },
                        )
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(application.start())
                        val target = TargetObservation(StudioTarget.Global, GENERATION, TargetPresence.ACTIVE)
                        useApplicationStorage(ready, target)
                    } finally {
                        application.close()
                    }
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    fun rememberNavigation() =
        exercise(legacyNavigation = LegacyNavigationOptions(section = StudioSettingsSection.GLOW)) { fixture, host ->
            host.use {
                val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
                val initial = fixture.stored()
                assertEquals(StudioSettingsSection.GLOW.ordinal, tabs.selectedIndex)

                tabs.selectedIndex = StudioSettingsSection.PLUGINS.ordinal
                assertFalse(host.isModified)
                assertNavigationState(initial, fixture.stored())
                host.cancel()
            }

            fixture.host(fixture.reopen()).use { reopened ->
                val tabs = components(reopened.panel).filterIsInstance<JTabbedPane>().single()
                assertEquals(StudioSettingsSection.PLUGINS.ordinal, tabs.selectedIndex)
            }
        }

    fun reviewNewSettings() =
        exercise(legacyNavigation = LegacyNavigationOptions(version = "2.8.9")) { fixture, host ->
            host.use {
                val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
                val links = components(host.panel).filterIsInstance<ActionLink>()
                val review =
                    assertNotNull(
                        links.singleOrNull { link -> link.text == "Review new settings" },
                        "Settings should offer navigation to pending badges",
                    )
                val plugins = StudioSettingsSection.PLUGINS.ordinal

                fun tabBadge() = tabs.getTabComponentAt(plugins)?.accessibleContext?.accessibleName

                val before = fixture.saveRecoverableDraft("#F07178", baseline = fixture.stored())
                assertTrue(review.isVisible)
                assertTrue(review.toolTipText.contains("Chrome tint on external themes"))
                assertEquals("Plugins, contains new settings", tabBadge())

                fixture.failNextMetadataCommit()
                review.doClick()
                assertEquals(plugins, tabs.selectedIndex)
                assertEquals(before, fixture.stored())
                assertEquals("Plugins, contains new settings", tabBadge())

                review.doClick()
                val accepted = fixture.stored()
                assertEquals(StudioSettingsSection.PLUGINS, accepted.auxiliary.ui.selectedSettingsSection())
                assertFalse(tabBadge().orEmpty().contains("new settings"))
                assertNavigationState(before, accepted)
                assertFalse(host.isModified)
            }
        }

    fun reviewGlowDuringCleanup() =
        exercise(legacyNavigation = LegacyNavigationOptions(version = "2.8.9")) { fixture, host ->
            host.use {
                val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
                val review =
                    components(host.panel).filterIsInstance<ActionLink>().single { link ->
                        link.text == "Review new settings"
                    }
                val before = fixture.saveRecoverableDraft("#F07178", baseline = fixture.stored())
                fixture.failNextMetadataCleanup()
                tabs.selectedIndex = StudioSettingsSection.GLOW.ordinal
                assertFalse(review.toolTipText.contains("ECG waveform glow"))
                assertTrue(review.toolTipText.contains("Glow placement"))
                assertEquals(before.sessions, fixture.storedDuringCleanup().sessions)
            }
        }

    fun inspectAccentSummaries() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, _ ->
            val before = fixture.stored()
            val context = StudioOverrideContext(project = null, isLicensed = { true })
            fixture.host(before, systemAppearanceAvailable = true, overrideContext = context).use { host ->
                val frame = components(host.panel).filterIsInstance<StudioAccentFrame>().single()
                val titles =
                    listOf(
                        "Overrides",
                        "Accent elements",
                        "Chrome tinting",
                        "Accent rotation",
                        "Quick switcher",
                        "Theme and system",
                    )
                val rows = titles.map { host.accentHeading(it) }
                assertFalse(host.hasVisibleText("More Settings"))
                assertTrue(rows.all { it.isFocusable && host.shows(it) })
                assertTrue(host.shows(host.button("Enable accent rotation")))
                host.assertSummary("Overrides", "2 projects")
                host.assertSummary("Accent elements", "All on")
                host.assertSummary("Chrome tinting", "Off")
                host.assertSummary("Accent rotation", "Off")
                host.assertSummary("Quick switcher", "On")
                host.assertSummary("Theme and system", "System accent off")

                for (width in listOf(833, 402, 833)) {
                    host.panel.setSize(width, 875)
                    repeat(4) { components(host.panel).filterIsInstance<Container>().forEach(Container::doLayout) }
                    val bounds = rows.map { SwingUtilities.convertRectangle(it.parent, it.bounds, frame) }
                    assertTrue(bounds.all { it.width == frame.width && it.height > 0 })
                    for (index in 1..<bounds.size) assertTrue(bounds[index - 1].maxY <= bounds[index].y)
                }
                val quick = host.accentHeading("Quick switcher")
                for (released in listOf(false, true)) {
                    val key = KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0, released)
                    val action = assertNotNull(quick.actionMap.get(quick.inputMap.get(key)))
                    action.actionPerformed(ActionEvent(quick, ActionEvent.ACTION_PERFORMED, "Space"))
                }
                assertTrue(host.shows(host.button("Show quick-switcher widget in main toolbar")))
                assertFalse(host.isModified)
                assertEquals(before, fixture.stored())
            }
        }

    private fun StudioSettingsHost.accentHeading(title: String): JToggleButton {
        val frame = components(panel).filterIsInstance<StudioAccentFrame>().single()
        val buttons = components(frame).filterIsInstance<JToggleButton>()
        return buttons.single { it.accessibleContext.accessibleName == title }
    }

    private fun StudioSettingsHost.assertSummary(
        title: String,
        expected: String,
    ) {
        val heading = accentHeading(title)
        val description = heading.accessibleContext.accessibleDescription
        assertTrue(expected in description, "$title should report $expected, got $description")
        val label = components(heading).filterIsInstance<JLabel>().single { it.text == expected }
        assertTrue(shows(label))
    }

    fun reviewOverrides() =
        exercise(legacyNavigation = LegacyNavigationOptions(version = "2.8.9")) { fixture, initialHost ->
            initialHost.close()
            val before = fixture.saveRecoverableDraft(PINNED_ACCENT, baseline = fixture.stored())
            val context = StudioOverrideContext(project = null, isLicensed = { true })
            fixture.host(before, overrideContext = context).use { host ->
                val separator =
                    components(host.panel).filterIsInstance<TitledSeparator>().single { it.text == "Overrides" }
                val iconControl = host.button("Automatically pin an accent from the project icon")
                assertFalse(host.shows(iconControl))
                assertEquals("Contains new settings", separator.label.accessibleContext.accessibleDescription)
                assertEquals(before, fixture.stored())

                host.toggleDisclosure("Quick switcher")
                assertEquals("Contains new settings", separator.label.accessibleContext.accessibleDescription)
                host.toggleDisclosure("Overrides")

                assertTrue(host.shows(iconControl))
                assertNull(separator.label.accessibleContext.accessibleDescription)
                with(fixture.stored()) {
                    assertEquals(before.sessions, sessions)
                    assertEquals(before.currents, currents)
                }
                assertFalse(host.isModified)
            }
        }

    suspend fun useApplicationStorage(
        ready: StudioApplicationState.Ready,
        target: TargetObservation,
    ) = withContext(edt) {
        val before = assertNotNull(ready.document)
        val source =
            assertNotNull(
                StudioSessionRecords.current(
                    before,
                    StudioTarget.Global,
                    "detached-settings",
                    DraftId("detached-accent"),
                ),
            )
        val color = "#F07178"
        val changed =
            StudioAccentEditing.choose(source.work.drafts.single(), AyuVariant.MIRAGE, AccentHex.unsafeOf(color))
        val saved =
            source.copy(
                generation = source.generation + 1,
                availability = SessionAvailability.RECOVERED,
                work = source.work.copy(drafts = StudioList(listOf(changed))),
            )
        assertIs<DraftWriteResult.Saved>(ready.settings.saveDraft(saved))

        val bindings =
            ready.settings.settingsBindings(this) { target }.copy(
                chromeSupport = { ChromeSupport.Unsupported.NativeMacTitleBar },
                isAppearanceLicensed = { false },
                accentElements = StudioElementContext(isIslandsUi = { true }, blockedElements = { emptyMap() }),
            )
        val expanded = !StudioDisclosure.SYSTEM.expanded(before.auxiliary.ui)
        applicationHost(ready, bindings, target).use { host ->
            host.toggleDisclosure("Theme and system")
            withTimeout(5.seconds) {
                while (StudioDisclosure.SYSTEM.expanded(assertNotNull(ready.document).auxiliary.ui) != expanded) yield()
            }
            val menu = assertIs<JMenu>(host.profileAction("Restore saved draft"))
            host.restoreAndPreview(menu.getItem(0), color)
            assertTrue(host.isModified)
            val sessions = assertNotNull(ready.document).sessions
            with(sessions.single { it.availability == SessionAvailability.LIVE }) {
                assertEquals(saved.work, work)
                assertIs<DraftWriteResult.Saved>(host.cancel())
                val records = assertNotNull(ready.document).sessions.associateBy { it.id }
                assertEquals(SessionAvailability.RETIRED, records.getValue(source.id).availability)
                assertEquals(SessionAvailability.RETIRED, records.getValue(id).availability)
            }
        }

        applicationHost(ready, bindings, target).use { reopened ->
            assertEquals(expanded, reopened.shows(reopened.button("Follow system appearance (Light / Dark)")))
            assertFalse(reopened.isModified)
        }
        assertEquals(before.currents, assertNotNull(ready.document).currents)
    }

    private fun applicationHost(
        ready: StudioApplicationState.Ready,
        bindings: StudioSettingsBindings,
        target: TargetObservation,
    ): StudioSettingsHost =
        StudioSettingsHost(
            assertNotNull(ready.document),
            AyuVariant.MIRAGE,
            target,
            ready.coordinator,
            bindings,
            createAccentSection = { editAccent, revealSystemRule ->
                StudioAccentSection(
                    editAccent,
                    chooseCustom = { null },
                    shuffleColor = { error("Shuffle was not requested") },
                    systemAppearanceAvailable = true,
                    revealSystemRule = revealSystemRule,
                )
            },
            version = "3.0",
            openCommunityLink = { error("Community link was not requested") },
        )

    fun editEditorSchemeSync() =
        exercise { fixture, host ->
            val before = fixture.stored()
            val sync = host.schemeSyncButton()
            assertFalse(host.shows(sync))
            host.assertSummary("Theme and system", "Scheme sync on")
            host.toggleDisclosure("Theme and system")
            assertTrue(host.shows(sync))
            host.panel.setSize(402, 875)
            repeat(4) { components(host.panel).filterIsInstance<Container>().forEach(Container::doLayout) }
            assertTrue(sync.width >= sync.preferredSize.width, "Sync label clipped at 402 px")
            assertTrue(sync.isSelected)
            sync.doClick()
            assertFalse(sync.isSelected)
            assertTrue(host.isModified)
            val expanded = fixture.stored()
            assertEquals(before.copy(header = expanded.header, auxiliary = expanded.auxiliary), expanded)
            host.toggleDisclosure("Theme and system")
            assertFalse(host.shows(sync))
            host.assertSummary("Theme and system", "Scheme sync off")
            host.toggleDisclosure("Theme and system")
            assertTrue(host.shows(sync))
            assertFalse(sync.isSelected)
            val reopened = fixture.stored()
            assertEquals(expanded.auxiliary.ui.orderedValues(), reopened.auxiliary.ui.orderedValues())
            assertEquals(expanded.copy(header = reopened.header, auxiliary = reopened.auxiliary), reopened)

            sync.doClick()
            assertFalse(host.isModified)
            sync.doClick()
            host.cancel()
            assertTrue(sync.isSelected)
            assertFalse(host.isModified)
            assertEquals(reopened, fixture.stored())

            sync.doClick()
            with(assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document) {
                assertEquals(listOf("syncEditorScheme"), changedFieldNames(before.shared.system, shared.system))
                val syncField = shared.system.records.single { it.key.name == "syncEditorScheme" }
                assertEquals(RawValue.BooleanValue(false), syncField.value)
                assertEquals(before.currents, currents)
            }
            assertFalse(fixture.host(fixture.reopen()).schemeSyncButton().isSelected)
        }

    fun reopenChromeIntensity() {
        val percentages = mapOf(5 to "5%", 0 to "0%", 75 to "50%")
        for (saved in percentages.keys) {
            exercise(legacyEffects = LegacyEffects(chromeIntensity = saved)) { fixture, host ->
                val disabled = toggleChromeMaster(fixture, host, host.button("Enable chrome tinting"))
                assertEquals(RawValue.Integer(saved), disabled.chromeIntensity())
                fixture.host(fixture.reopen()).use { reopened ->
                    reopened.assertSummary("Chrome tinting", "Off")
                    reopened.button("Enable chrome tinting").doClick()
                    reopened.assertSummary("Chrome tinting", "On · ${percentages.getValue(saved)}")
                    assertEquals(disabled, fixture.stored())
                }
            }
        }
    }

    fun editChromeTinting() =
        exercise(legacyEffects = LegacyEffects(chromeIntensity = 75)) { fixture, host ->
            val master = host.button("Enable chrome tinting")
            val statusBar = host.button("Status bar")
            val toolbar = host.button("Main toolbar")
            val slider = host.chromeIntensitySlider()
            assertTrue(host.shows(statusBar))
            assertTrue(statusBar.isSelected)
            assertTrue(toolbar.isSelected)
            assertFalse(toolbar.isEnabled)
            assertTrue(toolbar.toolTipText.contains("native title bar"))
            host.assertSummary("Chrome tinting", "Off")
            assertEquals(50, slider.value)
            slider.valueIsAdjusting = true
            slider.valueIsAdjusting = false
            assertFalse(host.isModified)

            val before = toggleChromeMaster(fixture, host, master)
            assertEquals(RawValue.Integer(75), before.chromeIntensity())
            statusBar.doClick()
            assertTrue(host.isModified)
            assertEquals(before, fixture.stored())
            host.cancel()
            assertTrue(statusBar.isSelected)
            assertFalse(host.isModified)
            val afterCancel = fixture.stored()
            assertEquals(before.currents, afterCancel.currents)

            statusBar.doClick()
            fixture.appearanceLicensed = false
            val blocked = assertIs<Submission.Blocked>(host.apply(UUID.randomUUID()))
            assertEquals(AcceptanceBlock.ENTITLEMENT_REQUIRED, blocked.reason)
            assertFalse(master.isEnabled)
            assertFalse(statusBar.isEnabled)
            host.assertSummary("Chrome tinting", "Pro")
            assertFalse(slider.isEnabled)
            assertFalse(statusBar.isSelected)
            assertEquals(afterCancel, fixture.stored())

            fixture.appearanceLicensed = true
            val changedSurface = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(
                listOf("chromeStatusBar"),
                changedAccentFields(before, changedSurface),
            )
            slider.value = 35
            val changedIntensity = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(listOf("chromeTintIntensity"), changedAccentFields(changedSurface, changedIntensity))
            assertEquals(RawValue.Integer(35), changedIntensity.chromeIntensity())

            host.toggleDisclosure("Chrome tinting")
            assertFalse(host.isModified)
            host.close()
            fixture.host(fixture.reopen()).use { reopened ->
                val restored = reopened.button("Status bar")
                assertFalse(reopened.shows(restored))
                reopened.toggleDisclosure("Chrome tinting")
                assertTrue(reopened.shows(restored))
                assertFalse(restored.isSelected)
                assertFalse(reopened.button("Enable chrome tinting").isSelected)
                assertTrue(reopened.button("Main toolbar").isSelected)
                assertEquals(35, reopened.chromeIntensitySlider().value)
            }
        }

    private fun StudioSettingsHost.chromeIntensitySlider(): JSlider =
        components(panel).filterIsInstance<JSlider>().single {
            it.accessibleContext.accessibleName == "Chrome tint intensity"
        }

    fun editAccentRotation() =
        exercise(systemExpanded = true, legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, _ ->
            val before = fixture.stored()
            fixture.host(before, systemAppearanceAvailable = true, observeRotation = true).use { host ->
                host.toggleDisclosure("Quick switcher")
                val widget = host.button("Show quick-switcher widget in main toolbar")
                val rotation = host.button("Enable accent rotation")
                val systemAccent = host.button("Follow system accent color")
                val mode = host.comboWithOption("Random color")
                val interval = host.comboWithOption("12 hours")
                assertTrue(host.shows(widget))
                assertTrue(widget.isSelected)
                assertFalse(rotation.isSelected)
                assertFalse(host.shows(mode))

                widget.doClick()
                host.systemAccentRule().selectedItem = "By profile"
                systemAccent.doClick()
                rotation.doClick()
                assertTrue(systemAccent.isSelected)
                assertTrue(host.hasVisibleText("Paused while following system accent"))
                host.assertSummary("Quick switcher", "Off")
                host.assertSummary("Theme and system", "System accent on")
                host.assertSummary("Accent rotation", "Paused")
                mode.selectedItem = "Random color"
                interval.selectedItem = "12 hours"
                assertEquals(before, fixture.stored())
                host.cancel()
                assertTrue(widget.isSelected)
                assertFalse(rotation.isSelected)
                assertFalse(systemAccent.isSelected)
                assertEquals("Preset cycle", mode.selectedItem)
                assertEquals("6 hours", interval.selectedItem)
                host.assertSummary("Quick switcher", "On")
                host.assertSummary("Accent rotation", "Off")

                widget.doClick()
                rotation.doClick()
                interval.selectedItem = "12 hours"
                val enabled = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                val enabledIntent = enabled.rotationIntent()
                host.assertSummary("Accent rotation", "On")
                assertTrue(enabledIntent.enabled)
                assertEquals(12, enabledIntent.intervalHoursRaw)
                assertEquals(before.rotationIntent().modeRaw, enabledIntent.modeRaw)
                val beforeSerial = before.runtime.rotation?.successfulStepSerial ?: 0L
                val enabledSerial = requireNotNull(enabled.runtime.rotation).successfulStepSerial
                assertEquals(beforeSerial + 1, enabledSerial)
                assertEquals(
                    RawValue.BooleanValue(false),
                    enabled.shared.system.records
                        .single { it.key.name == "quickSwitcherWidgetEnabled" }
                        .value,
                )

                rotation.doClick()
                val disabled = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertEquals(enabledIntent.copy(enabled = false), disabled.rotationIntent())
                assertEquals(enabledSerial, disabled.runtime.rotation?.successfulStepSerial)
            }
            fixture.host(fixture.reopen()).use { reopened ->
                assertFalse(reopened.button("Enable accent rotation").isSelected)
                reopened.assertSummary("Accent rotation", "Off")
                reopened.assertSummary("Quick switcher", "Off")
                assertFalse(reopened.accentHeading("Quick switcher").isSelected)
                assertFalse(reopened.button("Show quick-switcher widget in main toolbar").isSelected)
                assertEquals("12 hours", reopened.comboWithOption("12 hours").selectedItem)
            }
        }

    private fun StudioDocument.rotationIntent() =
        StudioAccentPolicy.rotationPreferences(currents.global.appearance, shared.systemAccentPolicy).intent

    fun editGlowAndVcs() =
        exercise(legacyEffects = LegacyEffects(glowWidth = 10)) { fixture, host ->
            val before = fixture.stored()
            val baseline = before.currents.global.appearance
            val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
            tabs.selectedIndex = StudioSettingsSection.GLOW.ordinal
            val glow = host.button("Enable glow")
            assertTrue(host.shows(glow))
            assertTrue(glow.isSelected)
            tabs.selectedIndex = StudioSettingsSection.VCS.ordinal
            val vcs = host.button("Enable VCS color customization")
            assertTrue(host.shows(vcs))
            assertFalse(vcs.isSelected)

            host.stageGlowAndVcs(tabs, glow, vcs)
            host.button("Current").doClick()
            assertTrue(host.hasVisibleText("Stock VCS colors"))
            host.button("Draft").doClick()
            assertFalse(host.hasVisibleText("Stock VCS colors"))
            assertOnlyTabVisitChanged(before, fixture.stored(), StudioSettingsSection.VCS)
            host.cancel()
            assertTrue(glow.isSelected)
            assertFalse(vcs.isSelected)

            host.stageGlowAndVcs(tabs, glow, vcs)
            val appliedCurrents =
                with(assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document) {
                    val current = currents.global.appearance
                    assertEquals(
                        StudioGlowProjection.settings(baseline).copy(enabled = false),
                        StudioGlowProjection.settings(current),
                    )
                    assertEquals(
                        StudioVcsProjection.settings(baseline).copy(enabled = true),
                        StudioVcsProjection.settings(current),
                    )
                    assertEquals(before.shared, shared)
                    currents
                }
            host.toggleDisclosure("Merge and Conflict")
            with(fixture.stored()) {
                val mergeExpanded = auxiliary.ui.records.single { it.key.name == "vcsMergeSectionExpanded" }
                assertEquals(RawValue.BooleanValue(true), mergeExpanded.value)
                assertEquals(appliedCurrents, currents)
            }
            fixture.host(fixture.reopen()).use { reopened ->
                assertFalse(reopened.button("Enable glow").isSelected)
                assertTrue(reopened.button("Enable VCS color customization").isSelected)
            }
        }

    fun previewGlowAndVcsProfile() =
        exercise { fixture, host ->
            val before = fixture.stored()
            val glow = host.button("Enable glow")
            val vcs = host.button("Enable VCS color customization")
            assertFalse(glow.isSelected)
            assertFalse(vcs.isSelected)
            val picker = host.profilePicker()
            picker.selectedIndex = 1
            assertTrue(glow.isSelected)
            assertTrue(vcs.isSelected)
            assertTrue(host.isModified)
            assertEquals(before, fixture.stored())
            host.cancel()
            assertFalse(glow.isSelected)
            assertFalse(vcs.isSelected)
            assertEquals(before, fixture.stored())
        }

    fun keepPremiumEffectDrafts() =
        exercise(legacyEffects = LegacyEffects(glowWidth = 10)) { fixture, host ->
            val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
            val controls =
                mapOf(
                    StudioSettingsSection.GLOW to "Enable glow",
                    StudioSettingsSection.VCS to "Enable VCS color customization",
                )
            for (section in controls.keys) {
                val name = controls.getValue(section)
                val before = fixture.stored()
                tabs.selectedIndex = section.ordinal
                val button = host.button(name)
                val intended = !button.isSelected
                button.doClick()
                fixture.appearanceLicensed = false
                val blocked = assertIs<Submission.Blocked>(host.apply(UUID.randomUUID()))
                assertEquals(AcceptanceBlock.ENTITLEMENT_REQUIRED, blocked.reason)
                assertOnlyTabVisitChanged(before, fixture.stored(), section)
                assertTrue(host.isModified)
                assertFalse(button.isEnabled)
                assertEquals(intended, button.isSelected)

                fixture.appearanceLicensed = true
                assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement)
                assertFalse(host.isModified)
                assertEquals(intended, button.isSelected)
            }
        }

    fun editSharedTabs() =
        exercise { fixture, host ->
            val before = fixture.stored()
            val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
            tabs.selectedIndex = StudioSettingsSection.WORKSPACE.ordinal
            val scrollbar = host.button("Hide vertical scrollbar")
            assertTrue(host.shows(scrollbar))
            assertFalse(scrollbar.isSelected)
            scrollbar.doClick()
            tabs.selectedIndex = StudioSettingsSection.PLUGINS.ordinal
            val ignore = host.button(".ignore syntax colors")
            assertTrue(host.shows(ignore))
            assertTrue(ignore.isSelected)
            ignore.doClick()
            host.profilePicker().selectedIndex = 1
            assertTrue(scrollbar.isSelected)
            assertFalse(ignore.isSelected)
            assertOnlyTabVisitChanged(before, fixture.stored(), StudioSettingsSection.PLUGINS)
            host.cancel()
            assertFalse(scrollbar.isSelected)
            assertTrue(ignore.isSelected)
            assertFalse(host.isModified)

            tabs.selectedIndex = StudioSettingsSection.WORKSPACE.ordinal
            scrollbar.doClick()
            scrollbar.doClick()
            assertFalse(host.isModified)
            scrollbar.doClick()
            tabs.selectedIndex = StudioSettingsSection.PLUGINS.ordinal
            ignore.doClick()
            with(assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document) {
                assertEquals(
                    listOf("hideEditorVScrollbar"),
                    changedFieldNames(before.shared.workspace, shared.workspace),
                )
                assertEquals(
                    listOf("ignorePluginSyntaxColorsEnabled"),
                    changedFieldNames(before.shared.plugins, shared.plugins),
                )
                assertEquals(before.currents, currents)
                assertEquals(before.catalog, catalog)
            }
            fixture.host(fixture.reopen()).use { reopened ->
                assertTrue(reopened.button("Hide vertical scrollbar").isSelected)
                assertFalse(reopened.button(".ignore syntax colors").isSelected)
            }
        }

    fun keepPremiumSharedDrafts() =
        exercise { fixture, host ->
            val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
            val controls =
                mapOf(
                    StudioSettingsSection.WORKSPACE to "Hide vertical scrollbar",
                    StudioSettingsSection.PLUGINS to "Chrome tint",
                )
            for (section in controls.keys) {
                val name = controls.getValue(section)
                val before = fixture.stored()
                tabs.selectedIndex = section.ordinal
                val control = host.button(name)
                control.doClick()
                val intended = control.isSelected
                fixture.appearanceLicensed = false
                val blocked = assertIs<Submission.Blocked>(host.apply(UUID.randomUUID()))
                assertEquals(AcceptanceBlock.ENTITLEMENT_REQUIRED, blocked.reason)
                assertOnlyTabVisitChanged(before, fixture.stored(), section)
                assertTrue(host.isModified)
                assertFalse(control.isEnabled)
                assertEquals(intended, control.isSelected)

                fixture.appearanceLicensed = true
                assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement)
                assertFalse(host.isModified)
                assertEquals(intended, control.isSelected)
            }

            fixture.appearanceLicensed = false
            host.cancel()
            tabs.selectedIndex = StudioSettingsSection.PLUGINS.ordinal
            val ignore = host.button(".ignore syntax colors")
            assertTrue(ignore.isEnabled)
            ignore.doClick()
            assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement)
            assertFalse(host.isModified)
        }

    fun editFontTab() =
        exercise { fixture, host ->
            val before = fixture.stored()
            fixture.fontAvailability = FontAvailability.AVAILABLE
            val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
            tabs.selectedIndex = StudioSettingsSection.FONT.ordinal
            val enable = host.button("Apply font preset")
            assertTrue(host.shows(enable))
            assertFalse(enable.isSelected)
            enable.doClick()
            assertTrue(host.isModified)
            assertOnlyTabVisitChanged(before, fixture.stored(), StudioSettingsSection.FONT)
            assertIs<DraftWriteResult.Saved>(host.cancel())
            assertFalse(enable.isSelected)
            assertFalse(host.isModified)

            enable.doClick()
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(
                listOf("fontPresetEnabled"),
                changedFieldNames(before.currents.global.appearance.font, accepted.currents.global.appearance.font),
            )
            assertEquals(before.shared, accepted.shared)
            assertFalse(host.isModified)

            val reapply = host.button("Reapply preset")
            if (!host.shows(reapply)) host.toggleDisclosure("Customize")
            assertTrue(host.shows(reapply))
            reapply.doClick()
            assertTrue(host.isModified)
            assertEquals(accepted, fixture.stored())
            val reapplied = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(accepted.currents, reapplied.currents)
            assertFalse(host.isModified)
            fixture.host(fixture.reopen()).use { reopened ->
                assertTrue(reopened.button("Apply font preset").isSelected)
            }
        }

    fun refreshFontInventory() =
        exercise { fixture, _ ->
            val before = fixture.stored()
            val observations = mutableListOf<(StudioFontAvailability?) -> Unit>()
            val requests = mutableListOf<StudioFontAction.Resource>()
            val completions = mutableListOf<() -> Unit>()
            val context =
                StudioFontContext(
                    showManualInstall = true,
                    requestAvailability = { observations.add(it) },
                    handleResource = { action, complete ->
                        requests.add(action)
                        completions.add(complete)
                    },
                )
            fixture.host(before, fontContext = context).use { host ->
                val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
                assertTrue(observations.isEmpty())
                tabs.selectedIndex = StudioSettingsSection.FONT.ordinal
                val enable = host.button("Apply font preset")
                val install = host.button("Install font")
                enable.doClick()
                assertFalse(host.shows(install))
                observations.single()(fontInventory(FontStatus.NOT_INSTALLED))
                assertTrue(host.shows(install))
                tabs.selectedIndex = StudioSettingsSection.ACCENT.ordinal
                tabs.selectedIndex = StudioSettingsSection.FONT.ordinal
                assertEquals(2, observations.size)
                observations.last()(fontInventory(FontStatus.NOT_INSTALLED))
                val systemTerminal = StudioFontTerminal.SYSTEM.displayName
                val terminal = host.comboWithOption(systemTerminal)
                terminal.selectedItem = systemTerminal
                host.button("Open Terminal").doClick()
                install.doClick()
                assertEquals(
                    listOf(
                        StudioFontAction.OpenInstallTerminal(FontPreset.AMBIENT, StudioFontTerminal.SYSTEM),
                        StudioFontAction.ManageFont(FontPreset.AMBIENT, StudioFontOperation.INSTALL),
                    ),
                    requests,
                )
                assertOnlyTabVisitChanged(before, fixture.stored(), StudioSettingsSection.FONT)

                host.cancel()
                assertFalse(enable.isSelected)
                assertFalse(host.isModified)
                completions.last()()
                observations.last()(fontInventory(FontStatus.HEALTHY))
                assertFalse(host.isModified)
                assertEquals(before.currents, fixture.stored().currents)
                assertEquals(before.shared, fixture.stored().shared)

                enable.doClick()
                assertTrue(host.hasVisibleText("Installed"))
                assertFalse(host.shows(install))
                host.button("Reinstall").doClick()
                completions.last()()
                host.close()
                observations.last()(fontInventory(FontStatus.NOT_INSTALLED))
                assertTrue(host.hasVisibleText("Installed"))
                assertFalse(host.shows(install))
            }
        }

    private fun fontInventory(status: FontStatus): StudioFontAvailability =
        StudioFontAvailability(
            curated = mapOf(FontPreset.AMBIENT to StudioCuratedFont(status, null)),
            families = listOf("Monospaced"),
        )

    fun editSyntaxTab() =
        exercise { fixture, host ->
            val before = fixture.stored()
            val manager = EditorColorsManager.getInstance()
            val global = manager.globalScheme
            val keyword = TextAttributesKey.find("KOTLIN_KEYWORD")
            val original = global.getAttributes(keyword)?.clone()
            val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
            tabs.selectedIndex = StudioSettingsSection.SYNTAX.ordinal
            val sample = host.awaitSyntaxPreview()
            val field = components(sample).filterIsInstance<EditorTextField>().single()
            val editor = requireNotNull(field.getEditor(true))

            fun keywordColor(): Int? {
                val attributes = editor.colorsScheme.getAttributes(keyword)
                return attributes?.foregroundColor?.rgb
            }

            val currentColor = keywordColor()
            val dimComments = host.button("Dim comments")
            val initial = dimComments.isSelected
            assertTrue(host.shows(dimComments))
            dimComments.doClick()
            assertTrue(host.isModified)
            fixture.appearanceLicensed = false
            val blocked = assertIs<Submission.Blocked>(host.apply(UUID.randomUUID()))
            assertEquals(AcceptanceBlock.ENTITLEMENT_REQUIRED, blocked.reason)
            val afterNavigation = fixture.stored()
            assertOnlyTabVisitChanged(before, afterNavigation, StudioSettingsSection.SYNTAX)
            assertEquals(!initial, dimComments.isSelected)
            assertFalse(dimComments.isEnabled)
            host.cancel()
            assertEquals(initial, dimComments.isSelected)
            assertFalse(host.isModified)

            val neon =
                components(host.panel)
                    .filterIsInstance<AbstractButton>()
                    .single { it.text == "Neon" && host.shows(it) }
            assertTrue(neon.isEnabled)
            neon.doClick()
            assertTrue(neon.isSelected)
            val draftColor = keywordColor()
            assertNotEquals(currentColor, draftColor)
            host.button("Current").doClick()
            assertEquals(currentColor, keywordColor())
            host.button("Draft").doClick()
            assertEquals(draftColor, keywordColor())
            assertSame(editor, field.getEditor(true))
            assertSame(global, manager.globalScheme)
            assertEquals(original, global.getAttributes(keyword))
            assertEquals(afterNavigation, fixture.stored())
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(
                listOf("selectedPreset", "subordinatePreset"),
                changedFieldNames(before.currents.global.appearance.syntax, accepted.currents.global.appearance.syntax),
            )
            assertEquals(before.shared, accepted.shared)
            assertEquals(accepted, fixture.reopen())
            assertFalse(host.isModified)
            host.close()
        }

    private suspend fun StudioSettingsHost.awaitSyntaxPreview(): SyntaxPreviewComponent {
        val containers = components(panel).filterIsInstance<Container>()
        val slot = containers.single { it.accessibleContext?.accessibleName == "Syntax preview" }
        val previews = slot.components.filterIsInstance<SyntaxPreviewComponent>()
        previews.singleOrNull()?.let { return it }
        val mounted = CompletableDeferred<SyntaxPreviewComponent>()
        val listener =
            object : ContainerAdapter() {
                override fun componentAdded(event: ContainerEvent) {
                    val preview = event.child as? SyntaxPreviewComponent ?: return
                    mounted.complete(preview)
                }
            }
        slot.addContainerListener(listener)
        return try {
            withTimeout(15.seconds) { mounted.await() }
        } finally {
            slot.removeContainerListener(listener)
        }
    }

    fun createProfile() =
        exercise { fixture, host ->
            host.use {
                val before = fixture.stored()
                val picker = host.profilePicker()
                val selected = picker.selectedIndex
                val profileName = before.catalog.first().name
                val create = host.profileAction("Create profile…")
                assertTrue(host.profileAction("Update profile").isEnabled)
                assertTrue(host.profileAction("Rename profile…").isEnabled)
                create.doClick()
                assertFalse(host.isModified)

                fixture.enteredProfileName = "  $profileName  "
                create.doClick()
                assertTrue(host.isModified)
                assertEquals(selected, picker.selectedIndex)
                assertEquals(before.catalog.size + 2, picker.itemCount)
                assertEquals(before, fixture.stored())

                host.cancel()
                assertEquals(before.catalog, fixture.stored().catalog)
                assertEquals(before.catalog.size + 1, picker.itemCount)
                assertFalse(host.isModified)

                fixture.enteredProfileName = profileName
                create.doClick()
                val applied = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                with(assertIs<ProfileDefinition.User>(applied.catalog.last())) {
                    assertEquals(profileName, name)
                    assertEquals(before.currents.global.appearance, appearance)
                }
                assertEquals(before.catalog, applied.catalog.dropLast(1))
                assertEquals(before.currents, applied.currents)
                assertEquals(applied, fixture.reopen())
                assertFalse(host.isModified)
            }
        }

    fun renameWorkingCopy() =
        exercise { fixture, host ->
            host.use {
                val before = fixture.stored()
                val picker = host.profilePicker()
                val original = assertNotNull(picker.selectedItem).toString()
                val selected = picker.selectedIndex
                val workingCopy = picker.accessibleContext.accessibleName
                fixture.enteredProfileName = "Next workspace"
                host.profileAction("Rename profile…").doClick()
                assertEquals("Next workspace", picker.selectedItem?.toString())
                assertEquals(selected, picker.selectedIndex)
                host.assertDraftCaption("Next workspace")
                host.button("Current").doClick()
                assertEquals("Current appearance: $original", picker.accessibleContext.accessibleDescription)
                assertEquals(before, fixture.stored())
                host.cancel()
                assertEquals(original, picker.selectedItem?.toString())
                picker.selectedIndex =
                    (0 until picker.itemCount).single { index ->
                        index != selected && picker.getItemAt(index)?.toString() == original
                    }
                assertNotEquals(workingCopy, picker.accessibleContext.accessibleName)
                assertEquals(before, fixture.stored())
            }
        }

    fun editSavedProfile() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, host ->
            host.use {
                fixture.enteredProfileName = "My workspace"
                host.profileAction("Create profile…").doClick()
                val before = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                val saved = assertIs<ProfileDefinition.User>(before.catalog.last())
                val picker = host.profilePicker()
                picker.selectedIndex = 1
                assertFalse(host.profileAction("Update profile").isEnabled)
                assertFalse(host.profileAction("Rename profile…").isEnabled)
                picker.selectedIndex = picker.itemCount - 1
                fixture.enteredProfileName = "Renamed workspace"
                host.profileAction("Rename profile…").doClick()
                assertEquals("Renamed workspace", picker.selectedItem?.toString())
                host.clickSwatch("#5CCFE6")
                host.profileAction("Update profile").doClick()
                assertEquals(before, fixture.stored())

                val applied = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                val profile = assertIs<ProfileDefinition.User>(applied.catalog.last())
                assertProfileUpdated(saved, profile)
                assertEquals("Renamed workspace", profile.name)
                assertEquals(applied.currents.global.appearance, profile.appearance)
                assertEquals(before.catalog.dropLast(1), applied.catalog.dropLast(1))
                assertEquals(applied, fixture.reopen())
                assertFalse(host.isModified)
            }
        }

    fun validateProfileName() =
        exercise { _, host ->
            host.use {
                val dialog = StudioProfileNameDialog(host.panel, "Rename Profile", "Profile name", "Existing")
                try {
                    val editor = assertIs<JTextComponent>(dialog.preferredFocusedComponent)
                    assertEquals("Existing", editor.selectedText)
                    val enter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0)
                    val submit = requireNotNull(editor.getActionForKeyStroke(enter))
                    for (invalid in listOf(" ", "Alpha\nBeta", "\tAlpha")) {
                        editor.text = invalid
                        assertEquals(invalid, editor.text)
                        assertNull(dialog.name)
                        submit.actionPerformed(ActionEvent(editor, ActionEvent.ACTION_PERFORMED, "submit"))
                        assertFalse(dialog.isDisposed)
                    }
                    editor.text = "  Alpha  "
                    assertEquals("Alpha", dialog.name)
                } finally {
                    if (!dialog.isDisposed) dialog.close(DialogWrapper.CANCEL_EXIT_CODE)
                }
            }
        }

    fun reviewProfileCapture(keepCaptured: Boolean) =
        exercise { fixture, host ->
            host.use {
                val before = fixture.stored()
                val profileName = "My captured workspace"
                fixture.enteredProfileName = profileName
                host.profileAction("Create profile…").doClick()
                val newAccent = "#5CCFE6"
                assertNotEquals(newAccent, currentAccent(before))
                host.clickSwatch(newAccent)
                var decision = 2
                val previous =
                    TestDialogManager.setTestDialog { message ->
                        assertTrue(message.contains(profileName))
                        decision
                    }
                val applied =
                    try {
                        assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                        assertEquals(before.catalog, fixture.stored().catalog)
                        assertEquals(before.currents, fixture.stored().currents)
                        assertTrue(host.isModified)
                        decision = if (keepCaptured) 1 else 0
                        assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                    } finally {
                        TestDialogManager.setTestDialog(previous)
                    }
                assertEquals(newAccent, currentAccent(applied))
                val expected =
                    if (keepCaptured) before.currents.global.appearance else applied.currents.global.appearance
                assertEquals(expected, applied.catalog.single { it.name == profileName }.appearance)
                assertEquals(before.currents.global.source, applied.currents.global.source)
                assertEquals(applied, fixture.reopen())
            }
        }

    fun selectUpdatedProfile(openFirst: Boolean = false) =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, host ->
            host.use {
                val before = fixture.stored()
                val id = requireNotNull(before.currents.global.source).id
                val saved = before.catalog.single { profile -> profile.id == id }
                val newAccent = "#5CCFE6"
                assertNotEquals(newAccent, currentAccent(before))
                val picker = host.profilePicker()
                val profileIndex =
                    (1 until picker.itemCount).single { index ->
                        picker.getItemAt(index).toString() == saved.name
                    }
                if (openFirst) {
                    picker.selectedIndex = profileIndex
                    picker.selectedIndex = 0
                }
                host.clickSwatch(newAccent)
                host.profileAction("Update profile").doClick()
                picker.selectedIndex = profileIndex
                assertEquals(newAccent, previewHex(host))
                val applied = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertEquals(newAccent, currentAccent(applied))
                assertEquals(applied.currents.global.appearance, applied.catalog.single { it.id == id }.appearance)
            }
        }

    fun returnFromHiddenCapture() =
        exercise { fixture, host ->
            host.use {
                val before = fixture.stored()
                val name =
                    with(before) {
                        val capturedId = requireNotNull(currents.global.source).id
                        catalog.single { profile -> profile.id == capturedId }.name
                    }
                host.profileAction("Update profile").doClick()
                host.clickSwatch("#5CCFE6")
                host.profilePicker().selectedIndex = 1
                var opened = false
                val previous =
                    TestDialogManager.setTestDialog { message ->
                        assertTrue(message.contains(name))
                        opened = true
                        1
                    }
                try {
                    assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                } finally {
                    TestDialogManager.setTestDialog(previous)
                }
                assertTrue(opened)
                with(fixture.stored()) {
                    assertEquals(before.catalog, catalog)
                    assertEquals(before.currents, currents)
                }
                assertTrue(host.isModified)
            }
        }

    fun reviewHiddenDraft() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, initialHost ->
            initialHost.close()
            var choice: HiddenDraftAction? = null
            var rows = emptyList<HiddenDraftRow>()
            fixture.hiddenDraftPrompt = { _, offered ->
                rows = offered
                choice?.let { HiddenDraftChoice(offered.single().draft, it) }
            }
            val before = fixture.document
            val editedColor = "#5CCFE6"
            fixture.shuffleColor = { AccentHex.require(editedColor) }
            fixture.host(before).use { host ->
                val picker = host.profilePicker()
                val factory = picker.getItemAt(1).toString()
                picker.selectedIndex = 1
                val baseline = previewHex(host)
                host.button("Shuffle").doClick()
                val recent = host.button("Recent colors")
                assertTrue(host.shows(recent))
                picker.selectedIndex = 0
                assertFalse(host.shows(recent))

                assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                assertEquals(listOf(factory), rows.map(HiddenDraftRow::name))
                assertNull(rows.single().update)
                assertEquals(0, picker.selectedIndex)
                assertEquals(before.currents, fixture.stored().currents)

                choice = HiddenDraftAction.EDIT
                assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                assertEquals(1, picker.selectedIndex)
                assertEquals(editedColor, previewHex(host))
                assertTrue(host.shows(recent))
                assertEquals(before.currents, fixture.stored().currents)
                picker.selectedIndex = 0

                choice = HiddenDraftAction.DISCARD
                var confirmation = Messages.NO
                val previous =
                    TestDialogManager.setTestDialog { message ->
                        assertTrue(factory in message)
                        confirmation
                    }
                try {
                    assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                    confirmation = Messages.YES
                    assertIs<Submission.NoChanges>(host.apply(UUID.randomUUID()))
                } finally {
                    TestDialogManager.setTestDialog(previous)
                }
                val result = fixture.stored()
                assertCurrentsAndCatalog(before, result)
                val drafts =
                    result.sessions
                        .single()
                        .work
                        .drafts
                assertFalse(drafts.any(StudioDraftPolicy::isDirty))
                assertFalse(host.isModified)
                picker.selectedIndex = 1
                assertEquals(baseline, previewHex(host))
                assertFalse(host.shows(recent))
            }
        }

    fun saveHiddenDrafts() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, initialHost ->
            initialHost.close()
            val before = fixture.document
            val customId = requireNotNull(before.currents.global.source).id
            val custom = before.catalog.single { it.id == customId }
            val cyan = "#5CCFE6"
            val coral = AYU_ACCENT_PRESETS.first().hex
            fixture.host(before).use { host ->
                val picker = host.profilePicker()
                val factory = picker.getItemAt(1).toString()
                val userIndex = (1 until picker.itemCount).single { picker.getItemAt(it).toString() == custom.name }
                picker.selectedIndex = 1
                host.clickSwatch(cyan)
                picker.selectedIndex = userIndex
                host.clickSwatch(coral)
                picker.selectedIndex = 0
                fixture.hiddenDraftPrompt = { parent, rows ->
                    assertEquals(listOf(factory, custom.name), rows.map(HiddenDraftRow::name))
                    assertEquals(customId, rows.last().update)
                    chooseHiddenDraft(parent, rows, 1, HiddenDraftAction.UPDATE)
                }
                assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                assertEquals(before.catalog, fixture.stored().catalog)
                assertEquals(before.currents, fixture.stored().currents)

                val createdName = "My cyan workspace"
                fixture.enteredProfileName = createdName
                fixture.hiddenDraftPrompt = { parent, rows ->
                    assertEquals(listOf(factory), rows.map(HiddenDraftRow::name))
                    chooseHiddenDraft(parent, rows, 0, HiddenDraftAction.CREATE)
                }
                val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertEquals(before.currents, accepted.currents)
                assertEquals(before.catalog.map { it.name } + createdName, accepted.catalog.map { it.name })
                val updated = accepted.catalog.single { it.id == customId }
                val created = accepted.catalog.last()
                assertEquals(coral, StudioAccentEditing.sample(updated.appearance, AyuVariant.MIRAGE).value)
                assertEquals(cyan, StudioAccentEditing.sample(created.appearance, AyuVariant.MIRAGE).value)
                assertEquals(accepted, fixture.reopen())
            }
        }

    fun reviewHiddenReapply() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, host ->
            host.use {
                fixture.fontAvailability = FontAvailability.AVAILABLE
                val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
                tabs.selectedIndex = StudioSettingsSection.FONT.ordinal
                host.button("Apply font preset").doClick()
                val before = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                val reapply = host.button("Reapply preset")
                if (!host.shows(reapply)) host.toggleDisclosure("Customize")
                assertTrue(host.shows(reapply))
                reapply.doClick()
                val picker = host.profilePicker()
                picker.selectedIndex = 1
                fixture.enteredProfileName = "Unresolved reapply"

                var action = HiddenDraftAction.CREATE
                fixture.hiddenDraftPrompt = { parent, rows ->
                    val dialog = StudioHiddenDraftDialog(parent, rows)
                    try {
                        val actions = components(dialog.content).filterIsInstance<JComboBox<*>>().single()
                        val offered = (0 until actions.itemCount).map(actions::getItemAt)
                        assertEquals(listOf(HiddenDraftAction.EDIT, HiddenDraftAction.DISCARD), offered)
                        HiddenDraftChoice(rows.single().draft, action)
                    } finally {
                        if (!dialog.isDisposed) dialog.close(DialogWrapper.CANCEL_EXIT_CODE)
                    }
                }
                assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                val pendingWork =
                    with(fixture.stored()) {
                        assertEquals(before.catalog, catalog)
                        sessions.single().work
                    }
                with(pendingWork) {
                    assertTrue(catalog.isEmpty())
                    assertTrue(drafts.any { draft -> draft.tracking.reapply.isNotEmpty() })
                }
                action = HiddenDraftAction.EDIT
                assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                assertEquals(0, picker.selectedIndex)
                assertTrue(host.isModified)

                val applied = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertCurrentsAndCatalog(before, applied)
                assertFalse(host.isModified)
            }
        }

    private fun chooseHiddenDraft(
        parent: Component,
        rows: List<HiddenDraftRow>,
        index: Int,
        action: HiddenDraftAction,
    ): HiddenDraftChoice {
        val dialog = StudioHiddenDraftDialog(parent, rows)
        try {
            val drafts = assertIs<JList<*>>(dialog.preferredFocusedComponent)
            val actions = components(dialog.content).filterIsInstance<JComboBox<*>>().single()
            assertEquals(rows, (0 until drafts.model.size).map(drafts.model::getElementAt))
            assertFalse((0 until actions.itemCount).any { actions.getItemAt(it) == HiddenDraftAction.UPDATE })
            drafts.selectedIndex = index
            assertTrue((0 until actions.itemCount).any { actions.getItemAt(it) == action })
            actions.selectedItem = action
            return requireNotNull(dialog.choice)
        } finally {
            if (!dialog.isDisposed) dialog.close(DialogWrapper.CANCEL_EXIT_CODE)
        }
    }

    fun removeReferencedProfile() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val projectKey = StudioProjectKey("/workspace/closed-project")
            val before = fixture.saveProjectAppearance("#5CCFE6", projectKey)
            val profileId = requireNotNull(before.currents.global.source).id
            val name = before.catalog.single { profile -> profile.id == profileId }.name
            fixture.host(before).use { host ->
                host.profileAction("Remove profile…").doClick()
                assertTrue(host.isModified)
                assertEquals(before, fixture.stored())
                var decision = Messages.NO
                val previous =
                    TestDialogManager.setTestDialog { message ->
                        assertTrue(message.contains(name))
                        assertTrue(message.contains(projectKey.value))
                        decision
                    }
                val applied =
                    try {
                        assertIs<Submission.Review>(host.apply(UUID.randomUUID()))
                        with(fixture.stored()) {
                            assertEquals(before.catalog, catalog)
                            assertEquals(before.currents, currents)
                        }
                        decision = Messages.YES
                        assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                    } finally {
                        TestDialogManager.setTestDialog(previous)
                    }
                assertEquals(before.catalog.filterNot { profile -> profile.id == profileId }, applied.catalog)
                assertEquals(before.currents.global.copy(source = null), applied.currents.global)
                val project = before.currents.projects.single()
                val detached = project.copy(current = project.current.copy(source = null))
                assertEquals(detached, applied.currents.projects.single())
                assertEquals("Current appearance", host.profilePicker().selectedItem?.toString())
                assertEquals(applied, fixture.reopen())
            }
        }

    fun removeBrowsedProfile() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, host ->
            host.use {
                val name = "Saved workspace"
                fixture.enteredProfileName = name
                host.profileAction("Create profile…").doClick()
                host.applyDraft()
                val currentColor = "#5CCFE6"
                host.clickSwatch(currentColor)
                val before = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                val picker = host.profilePicker()
                val remove = host.profileAction("Remove profile…")
                picker.selectedIndex = 1
                assertFalse(remove.isEnabled)
                val profileIndex = picker.itemCount - 1
                picker.selectedIndex = profileIndex
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                remove.doClick()
                assertEquals(currentColor, previewHex(host))
                assertTrue(host.isModified)

                val undo = assertIs<JMenu>(host.profileAction("Undo profile change"))
                undo.getItem(0).doClick()
                assertFalse(host.isModified)
                assertEquals(before, fixture.stored())
                picker.selectedIndex = profileIndex
                remove.doClick()

                val previous = TestDialogManager.setTestDialog { Messages.YES }
                val applied =
                    try {
                        assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                    } finally {
                        TestDialogManager.setTestDialog(previous)
                    }
                with(applied) {
                    assertEquals(before.currents, currents)
                    assertEquals(before.catalog.filterNot { profile -> profile.name == name }, catalog)
                }
                assertTrue((0 until picker.itemCount).any { index -> picker.getItemAt(index).toString() == name })
            }
        }

    fun restoreSavedDraft() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val editedColor = "#5CCFE6"
            val stored = fixture.saveRecoverableDraft(editedColor)
            val orphan = stored.sessions.single()
            fixture.host(stored).use { host ->
                assertFalse(host.isModified)
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                val menu = assertIs<JMenu>(host.profileAction("Restore saved draft"))
                assertEquals(1, menu.itemCount)
                host.clickSwatch(editedColor)
                assertFalse(menu.isEnabled)
                menu.getItem(0).doClick()
                assertEquals(stored, fixture.stored())
                host.cancel()
                assertTrue(menu.isEnabled)
                val picker = host.profilePicker()
                val original = assertNotNull(picker.selectedItem).toString()
                host.restoreAndPreview(menu.getItem(0), editedColor)
                assertTrue(host.isModified)

                val afterRestore = fixture.stored()
                assertEquals(stored.currents, afterRestore.currents)
                assertEquals(stored.catalog, afterRestore.catalog)
                assertDraftRestored(orphan, afterRestore)
                fixture.enteredProfileName = "Restored workspace"
                host.profileAction("Rename profile…").doClick()
                assertEquals("Restored workspace", picker.selectedItem?.toString())
                host.assertDraftCaption("Restored workspace")
                assertEquals(afterRestore, fixture.stored())
                host.button("Current").doClick()
                assertEquals("Current appearance: $original", picker.accessibleContext.accessibleDescription)
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                assertEquals(afterRestore, fixture.stored())

                val applied = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertEquals(editedColor, currentAccent(applied))
                assertEquals(applied, fixture.reopen())
            }
        }

    fun restoreSettingsProjectDraft() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val target = StudioTarget.Project(StudioProjectKey("/workspace/settings-recovery"))
            val initialAccent = AYU_ACCENT_PRESETS.first().hex
            val current = fixture.saveProjectAppearance(initialAccent, target.key)
            val draftAccent = AYU_ACCENT_PRESETS[1].hex
            val projectDraft = fixture.saveRecoverableDraft(draftAccent, baseline = current, target = target)
            val saved = fixture.saveRecoverableDraft(draftAccent, id = "global-draft", baseline = projectDraft)
            fixture.observedTarget = target
            fixture.readDraftTarget = { requested ->
                assertEquals(target, requested)
                TargetObservation(requested, GENERATION, TargetPresence.INACTIVE)
            }
            fixture.host(saved).use { host ->
                assertEquals(initialAccent, previewHex(host))
                fixture.observedTarget = StudioTarget.Global
                val restore = assertIs<JMenu>(host.profileAction("Restore saved draft"))
                assertEquals(1, restore.itemCount)
                host.restoreAndPreview(restore.getItem(0), draftAccent)
                assertTrue(host.isModified)
                with(fixture.stored()) {
                    assertEquals(saved.currents, currents)
                    assertEquals(target, sessions.single { it.availability == SessionAvailability.LIVE }.target)
                }
            }
        }

    fun keepDraftForReplacedProject(key: StudioProjectKey) =
        exercise { fixture, initialHost ->
            initialHost.close()
            val target = StudioTarget.Project(key)
            val initialAccent = AYU_ACCENT_PRESETS.first().hex
            val current = fixture.saveProjectAppearance(initialAccent, target.key)
            val saved = fixture.saveRecoverableDraft(AYU_ACCENT_PRESETS[1].hex, baseline = current, target = target)
            fixture.observedTarget = target
            fixture.readDraftTarget = { requested ->
                TargetObservation(requested, fixture.observedTargetGeneration, TargetPresence.ACTIVE)
            }
            fixture.host(saved).use { host ->
                fixture.observedTargetGeneration++
                val restore = assertIs<JMenu>(host.profileAction("Restore saved draft"))
                assertEquals("Could not restore the saved draft. Try again.", restoreError(restore.getItem(0)))
                assertEquals(saved, fixture.stored())
                assertTrue(restore.isVisible)
                assertFalse(host.isModified)
                assertEquals(initialAccent, previewHex(host))
            }
        }

    fun stopRestoreWhenTargetLookupIsPending() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val saved = fixture.saveRecoverableDraft(AYU_ACCENT_PRESETS.first().hex)
            val target = TargetObservation(StudioTarget.Global, GENERATION, TargetPresence.ACTIVE)
            val lookupStarted = CompletableDeferred<Unit>()
            val currentTarget = CompletableDeferred<TargetObservation>()
            val attachCalled = CompletableDeferred<Unit>()
            val binding =
                StudioDraftRecoveryBinding(
                    scope = CoroutineScope(edt),
                    observeTarget = {
                        lookupStarted.complete(Unit)
                        currentTarget.await()
                    },
                    restore = { _, _ -> error("The test checks the restore action before issuing a store request") },
                    discard = { _, _ -> error("Discard was not requested") },
                )
            StudioDraftRecoveryControls(binding, target, retire = { error("Discard was not requested") }) {
                attachCalled.complete(Unit)
                false
            }.use { controls ->
                controls.render(saved, emptySet(), isEnabled = true)
                controls
                    .menus
                    .first()
                    .getItem(0)
                    .doClick()
                withTimeout(5.seconds) { lookupStarted.await() }
                controls.render(saved, emptySet(), isEnabled = false)
                currentTarget.complete(target)
                yield()
                assertFalse(attachCalled.isCompleted)
                assertEquals(saved, fixture.stored())
            }
        }

    fun refreshStaleRecoveryMenu() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val editedColor = "#5CCFE6"
            val orphaned = fixture.saveRecoverableDraft(editedColor)
            fixture.host(orphaned).use { first ->
                fixture.host(orphaned).use { second ->
                    val available = assertIs<JMenu>(first.profileAction("Restore saved draft"))
                    val stale = assertIs<JMenu>(second.profileAction("Restore saved draft"))
                    first.restoreAndPreview(available.getItem(0), editedColor)
                    val accepted = fixture.stored()
                    val displayed = restoreError(stale.getItem(0))
                    assertFalse(stale.isVisible)
                    assertEquals("This saved draft is no longer available.", displayed)
                    assertFalse(second.isModified)
                    assertEquals(accepted, fixture.stored())
                }
            }
        }

    fun retrySavedDraftRestore() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val editedColor = "#5CCFE6"
            val stored = fixture.saveRecoverableDraft(editedColor)
            fixture.host(stored).use { host ->
                val menu = assertIs<JMenu>(host.profileAction("Restore saved draft"))
                fixture.failRestoreAcknowledgements()
                assertEquals("Could not restore the saved draft. Try again.", restoreError(menu.getItem(0)))
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                assertFalse(host.isModified)

                host.restoreAndPreview(menu.getItem(0), editedColor)
                with(fixture.stored()) {
                    assertEquals(stored.header.revision + 1, header.revision)
                    assertEquals(stored.currents, currents)
                    assertEquals(stored.catalog, catalog)
                    assertDraftRestored(stored.sessions.single(), this)
                }
                assertTrue(host.isModified)
                assertFalse(menu.isVisible)
            }
        }

    fun discardSavedDraft() =
        exercise { fixture, initialHost ->
            initialHost.close()
            fixture.saveRecoverableDraft("#5CCFE6", "first-saved-draft")
            val stored = fixture.saveRecoverableDraft("#FF8F40", "second-saved-draft")
            val first = stored.sessions[0]
            val second = stored.sessions[1]
            fixture.host(stored).use { host ->
                val discard = assertIs<JMenu>(host.profileAction("Discard saved draft…"))
                val restore = assertIs<JMenu>(host.profileAction("Restore saved draft"))
                assertEquals(2, discard.itemCount)
                assertEquals(2, restore.itemCount)
                val item = discard.getItem(0)
                val caption = item.text.removePrefix("Discard ")
                val confirmation = savedDraftDialog(item, Messages.NO)
                assertTrue(caption in confirmation)
                assertEquals(stored, fixture.stored())
                assertEquals(2, discard.itemCount)
                assertFalse(host.isModified)

                assertEquals(confirmation, savedDraftDialog(item, Messages.YES))
                withTimeout(5.seconds) { while (discard.itemCount != 1 || !discard.isEnabled) yield() }
                assertEquals(1, restore.itemCount)
                val durable = fixture.reopen()
                assertCurrentsAndCatalog(stored, durable)
                assertEquals(stored.runtime, durable.runtime)
                val retired = first.copy(generation = first.generation + 1, availability = SessionAvailability.RETIRED)
                assertEquals(listOf(retired, second), durable.sessions)
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                assertFalse(host.isModified)
            }
        }

    fun discardAlreadyRestoredDraft() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val editedColor = "#5CCFE6"
            val stored = fixture.saveRecoverableDraft(editedColor)
            fixture.host(stored).use { first ->
                fixture.host(stored).use { second ->
                    val restore = assertIs<JMenu>(first.profileAction("Restore saved draft"))
                    val stale = assertIs<JMenu>(second.profileAction("Discard saved draft…"))
                    first.restoreAndPreview(restore.getItem(0), editedColor)
                    val before = fixture.stored()
                    val displayed = confirmFailingDiscard(stale.getItem(0))
                    assertEquals("This version of the saved draft is no longer available.", displayed)
                    assertFalse(stale.isVisible)
                    assertFalse(second.isModified)
                    assertTrue(first.isModified)
                    assertEquals(before, fixture.stored())
                }
            }
        }

    fun retrySavedDraftDiscard() =
        exercise { fixture, initialHost ->
            initialHost.close()
            val stored = fixture.saveRecoverableDraft("#FF8F40")
            val currentColor = "#5CCFE6"
            fixture.host(stored).use { first ->
                fixture.host(stored).use { second ->
                    val discard = assertIs<JMenu>(second.profileAction("Discard saved draft…"))
                    first.clickSwatch(currentColor)
                    val accepted = assertIs<ApplySettlement.Accepted>(first.applyDraft().settlement).document
                    assertEquals(MIGRATED_ACCENT, previewHex(second))
                    fixture.failNextMetadataCommit()
                    val displayed = confirmFailingDiscard(discard.getItem(0))
                    assertEquals("Could not discard the saved draft. Try again.", displayed)
                    assertEquals(accepted, fixture.stored())
                    assertEquals(currentColor, previewHex(second))
                    assertFalse(second.isModified)

                    savedDraftDialog(discard.getItem(0), Messages.YES)
                    withTimeout(5.seconds) { while (discard.isVisible) yield() }
                    val durable = fixture.stored()
                    assertCurrentsAndCatalog(accepted, durable)
                    val orphan = stored.sessions.single()
                    val retired =
                        orphan.copy(generation = orphan.generation + 1, availability = SessionAvailability.RETIRED)
                    val expected = accepted.sessions.map { record -> if (record.id == orphan.id) retired else record }
                    assertEquals(expected, durable.sessions)
                    assertEquals(currentColor, previewHex(second))
                    assertFalse(second.isModified)
                }
            }
        }

    private suspend fun confirmFailingDiscard(action: JMenuItem): String {
        val problem = CompletableDeferred<String>()
        val previous =
            TestDialogManager.setTestDialog { text ->
                if (text.startsWith("Discard ")) {
                    Messages.YES
                } else {
                    problem.complete(text)
                    Messages.OK
                }
            }
        return try {
            action.doClick()
            withTimeout(5.seconds) { problem.await() }
        } finally {
            TestDialogManager.setTestDialog(previous)
        }
    }

    private suspend fun restoreError(action: JMenuItem): String = savedDraftDialog(action, Messages.OK)

    private suspend fun savedDraftDialog(
        action: JMenuItem,
        answer: Int,
    ): String {
        val message = CompletableDeferred<String>()
        val previous =
            TestDialogManager.setTestDialog { text ->
                message.complete(text)
                answer
            }
        return try {
            action.doClick()
            withTimeout(5.seconds) { message.await() }
        } finally {
            TestDialogManager.setTestDialog(previous)
        }
    }

    private suspend fun StudioSettingsHost.restoreAndPreview(
        restore: JMenuItem,
        expectedColor: String,
    ) {
        val sample =
            components(panel).filterIsInstance<JComponent>().single {
                it.accessibleContext?.accessibleName == "Global accent sample"
            }
        val accessible = sample.accessibleContext
        val restored = CompletableDeferred<Unit>()
        val listener =
            PropertyChangeListener {
                if (previewHex(this) == expectedColor) restored.complete(Unit)
            }
        accessible.addPropertyChangeListener(listener)
        try {
            restore.doClick()
            withTimeout(5.seconds) { restored.await() }
        } finally {
            accessible.removePropertyChangeListener(listener)
        }
    }

    private fun StudioSettingsHost.profileAction(label: String): JMenuItem {
        val button =
            components(panel)
                .filterIsInstance<JButton>()
                .single { it.accessibleContext?.accessibleName == "Profile actions" }
        assertTrue(shows(button))
        assertTrue(button.isEnabled)
        return button.componentPopupMenu.components
            .filterIsInstance<JMenuItem>()
            .single { it.text == label }
    }

    private fun assertNavigationState(
        before: StudioDocument,
        after: StudioDocument,
    ) {
        assertEquals(before.currents, after.currents)
        assertEquals(before.sessions, after.sessions)
        assertEquals(before.runtime, after.runtime)
    }

    private fun assertCurrentsAndCatalog(
        before: StudioDocument,
        after: StudioDocument,
    ) {
        assertEquals(before.currents, after.currents)
        assertEquals(before.catalog, after.catalog)
    }

    private fun assertProfileUpdated(
        before: ProfileDefinition.User,
        after: ProfileDefinition.User,
    ) {
        assertEquals(before.id, after.id)
        assertEquals(before.revision + 1, after.revision)
    }

    private fun assertDraftRestored(
        original: StudioSessionRecord,
        restored: StudioDocument,
    ) {
        val retired = restored.sessions.single { record -> record.id == original.id }
        assertEquals(SessionAvailability.RETIRED, retired.availability)
        with(restored.sessions.single { record -> record.availability == SessionAvailability.LIVE }) {
            assertEquals(original.work, work)
            assertNotEquals(original.id, id)
        }
    }

    private fun changedFieldNames(
        before: StudioFields,
        after: StudioFields,
    ): List<String> =
        before.records
            .zip(after.records) { old, new -> old.key.name.takeIf { old != new } }
            .filterNotNull()

    private fun StudioFields.orderedValues(): List<Pair<LegacyFieldKey, RawValue>> =
        records.map { (key, value) -> key to value }

    private fun assertOnlyTabVisitChanged(
        before: StudioDocument,
        after: StudioDocument,
        section: StudioSettingsSection,
    ) {
        val previousTab =
            before.auxiliary.ui.records
                .single { it.key.name == SETTINGS_SELECTED_TAB }
        val visitedUi = after.auxiliary.ui
        val visitedTab = visitedUi.records.single { it.key == previousTab.key }
        assertEquals(RawValue.Integer(section.ordinal), visitedTab.value)
        assertTrue(after.header.revision > before.header.revision)
        val restoredRecords = visitedUi.records.map { if (it.key == previousTab.key) previousTab else it }
        assertEquals(
            before,
            after.copy(
                header =
                    after.header.copy(
                        revision = before.header.revision,
                        transactionId = before.header.transactionId,
                    ),
                auxiliary = after.auxiliary.copy(ui = visitedUi.copy(records = StudioList(restoredRecords))),
            ),
        )
    }

    private fun StudioSettingsHost.assertDraftCaption(name: String) {
        assertTrue(components(panel).any { it.accessibleContext?.accessibleName == "$name · Draft" })
    }

    private fun StudioSettingsHost.profilePicker(): JComboBox<*> {
        val controls = components(panel).filterIsInstance<StudioProfileControls>().single()
        return components(controls).filterIsInstance<JComboBox<*>>().single()
    }

    private fun StudioSettingsHost.stageGlowAndVcs(
        tabs: JTabbedPane,
        glow: AbstractButton,
        vcs: AbstractButton,
    ) {
        tabs.selectedIndex = StudioSettingsSection.GLOW.ordinal
        glow.doClick()
        tabs.selectedIndex = StudioSettingsSection.VCS.ordinal
        vcs.doClick()
        assertTrue(isModified)
    }

    fun previewAccentElements() =
        exercise { fixture, host ->
            previewAccentElements(fixture, host)
        }

    fun editAccentElements() =
        exercise { fixture, host ->
            val before = previewAccentElements(fixture, host)
            host.button("Inlay hints").doClick()
            host.button("Highlight bracket scope on gutter").doClick()
            val heightOption = host.segment("6px")
            assertTrue(heightOption.accessibleContext.accessibleAction.doAccessibleAction(0))
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(
                setOf("inlayHints", "bracketScopeEnabled", "tabUnderlineHeight"),
                changedAccentFields(before, accepted).toSet(),
            )

            fixture.islandsUi = true
            fixture.host(fixture.reopen()).use { reopened ->
                assertTrue(reopened.shows(reopened.button("Inlay hints")))
                assertFalse(reopened.button("Inlay hints").isSelected)
                assertFalse(reopened.shows(reopened.segment("6px")))
                val full = reopened.segment("Full")
                assertTrue(reopened.shows(full))
                assertTrue(full.accessibleContext.accessibleAction.doAccessibleAction(0))
                val styled = assertIs<ApplySettlement.Accepted>(reopened.applyDraft().settlement).document
                assertEquals(listOf("glowTabMode"), changedAccentFields(accepted, styled))
            }
        }

    fun linkedAccentWidth() =
        exercise(legacyEffects = LegacyEffects(glowWidth = 10)) { fixture, host ->
            host.toggleDisclosure("Accent elements")
            val before = fixture.stored()
            val sync = host.button("Sync with glow width")
            assertTrue(sync.isEnabled)
            assertFalse(sync.isSelected)

            sync.doClick()
            assertTrue(host.hasVisibleText("10 px from Glow"))
            assertEquals(before, fixture.stored())
            host.cancel()
            assertFalse(sync.isSelected)
            assertFalse(host.hasVisibleText("10 px from Glow"))

            sync.doClick()
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(listOf("tabUnderlineGlowSync"), changedAccentFields(before, accepted))
            fixture.host(fixture.reopen()).use { reopened ->
                assertTrue(reopened.hasVisibleText("10 px from Glow"))
            }
        }

    fun resetAccent() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, _ ->
            val before = fixture.stored()
            fixture.host(before, systemAppearanceAvailable = true).use { host ->
                val follow = host.button("Follow system accent color")
                follow.doClick()
                val baseline = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertEquals(SystemAccentPolicy.FORCE_OFF, baseline.shared.systemAccentPolicy)
                val reset = host.resetButton()

                reset.answerReset(Messages.NO)
                assertTrue(follow.isSelected)
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                assertFalse(host.isModified)

                reset.answerReset(Messages.YES)
                assertFalse(follow.isSelected)
                assertEquals(AyuVariant.MIRAGE.defaultAccent, previewHex(host))
                host.button("Current").doClick()
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                assertEquals(baseline, fixture.stored())
                host.cancel()
                assertTrue(follow.isSelected)
                assertFalse(host.isModified)
                assertEquals(baseline.currents, fixture.stored().currents)

                reset.answerReset(Messages.YES)
                val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertEquals(
                    setOf("mirageAccent", "followSystemAccent"),
                    changedAccentFields(baseline, accepted).toSet(),
                )
                assertEquals("", StudioAccentEditing.stored(accepted.currents.global.appearance, AyuVariant.MIRAGE))
                assertEquals(baseline.shared, accepted.shared)
                assertEquals(baseline.catalog, accepted.catalog)
            }
            fixture.host(fixture.reopen(), systemAppearanceAvailable = true).use { reopened ->
                assertFalse(reopened.button("Follow system accent color").isSelected)
                assertEquals(AyuVariant.MIRAGE.defaultAccent, previewHex(reopened))
                reopened.resetButton().answerReset(Messages.YES)
                assertFalse(reopened.isModified)
            }
        }

    fun resetRetainedAccent() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false, color = "")) { fixture, _ ->
            UIManager.put(AccentUiKeys.TAB_UNDERLINE, Color.decode(PINNED_ACCENT))
            val before = fixture.closePinnedProject()
            val defaultAccent = AyuVariant.MIRAGE.defaultAccent
            assertNull(StudioAccentEditing.stored(before.currents.global.appearance, AyuVariant.MIRAGE))
            fixture.host(before).use { host ->
                assertEquals(PINNED_ACCENT, previewHex(host))
                val reset = host.resetButton()
                reset.answerReset(Messages.YES)
                assertTrue(host.isModified)
                assertEquals(defaultAccent, previewHex(host))
                assertEquals(before, fixture.stored())
                host.cancel()
                assertEquals(PINNED_ACCENT, previewHex(host))

                reset.answerReset(Messages.YES)
                with(assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document) {
                    assertNull(runtime.effectiveContinuation?.accent)
                    assertEquals(before.currents.global.appearance, currents.global.appearance)
                    assertEquals(before.currents.projects, currents.projects)
                    assertEquals(before.shared, shared)
                }
                assertEquals(Color.decode(defaultAccent).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            }
            fixture.host(fixture.reopen()).use { assertEquals(defaultAccent, previewHex(it)) }
        }

    private fun AbstractButton.answerReset(answer: Int) {
        val previous =
            TestDialogManager.setTestDialog { message ->
                assertTrue(message.contains("current variant"))
                assertTrue(message.contains("Follow system accent"))
                answer
            }
        try {
            doClick()
        } finally {
            TestDialogManager.setTestDialog(previous)
        }
    }

    private suspend fun previewAccentElements(
        fixture: Fixture,
        host: StudioSettingsHost,
    ): StudioDocument {
        host.toggleDisclosure("Accent elements")
        val before = fixture.stored()
        val inlays = host.button("Inlay hints")
        val scope = host.button("Highlight bracket scope on gutter")
        assertTrue(host.shows(inlays))
        assertTrue(inlays.isSelected)
        assertFalse(host.button("Sync with glow width").isEnabled)
        val current = host.accentPreviewPixels()

        val disableAll =
            components(host.panel)
                .filterIsInstance<AbstractButton>()
                .single { it.text == "Disable all" && host.shows(it) }
        disableAll.doClick()
        assertFalse(inlays.isSelected)
        host.assertSummary("Accent elements", "All off")
        assertTrue(scope.isSelected)
        assertFalse(current.contentEquals(host.accentPreviewPixels()))
        host.button("Current").doClick()
        assertContentEquals(current, host.accentPreviewPixels())
        assertEquals(before, fixture.stored())
        host.cancel()
        assertTrue(inlays.isSelected)
        assertTrue(host.shows(inlays))
        assertContentEquals(current, host.accentPreviewPixels())
        return before
    }

    private fun StudioSettingsHost.segment(label: String): JComponent =
        components(panel).filterIsInstance<JComponent>().single {
            val context = it.accessibleContext
            context?.accessibleName == label && context.accessibleAction != null
        }

    private fun StudioSettingsHost.accentPreviewPixels(): IntArray {
        val sample =
            components(panel).filterIsInstance<JComponent>().single {
                it.accessibleContext?.accessibleName == "Global accent sample"
            }
        return paintedPixels(sample, sample.preferredSize.width)
    }

    private fun paintedPixels(
        sample: JComponent,
        width: Int,
    ): IntArray {
        sample.setSize(width, sample.preferredSize.height)
        sample.doLayout()
        val image = BufferedImage(sample.width, sample.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            sample.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
    }

    private fun StudioSettingsHost.comboWithOption(label: String): JComboBox<*> =
        components(panel).filterIsInstance<JComboBox<*>>().single { combo ->
            (0 until combo.itemCount).any { combo.getItemAt(it) == label }
        }

    private suspend fun toggleChromeMaster(
        fixture: Fixture,
        host: StudioSettingsHost,
        toggle: AbstractButton,
    ): StudioDocument {
        assertTrue(host.shows(toggle))
        assertFalse(toggle.isSelected)
        val before = fixture.stored()
        toggle.doClick()
        assertTrue(toggle.isSelected)
        assertEquals(before, fixture.stored())
        host.cancel()
        assertFalse(toggle.isSelected)

        toggle.doClick()
        val enabled = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
        assertEquals(listOf("chromeTintingEnabled"), changedAccentFields(before, enabled))
        toggle.doClick()
        val disabled = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
        assertEquals(listOf("chromeTintingEnabled"), changedAccentFields(enabled, disabled))
        return disabled
    }

    private fun StudioDocument.chromeIntensity(): RawValue =
        currents.global.appearance.accent.records
            .single { it.key.name == "chromeTintIntensity" }
            .value

    private fun changedAccentFields(
        before: StudioDocument,
        after: StudioDocument,
    ): List<String> =
        changedFieldNames(before.currents.global.appearance.accent, after.currents.global.appearance.accent)

    fun editSystemAppearance() =
        exercise(systemExpanded = true) { fixture, portableHost ->
            val label = "Follow system appearance (Light / Dark)"
            assertTrue(components(portableHost.panel).filterIsInstance<AbstractButton>().none { it.text == label })

            for (remembered in listOf("Ayu Mirage", "Ayu Mirage (Islands UI)")) {
                val popup = fixture.openProfilePopup(captured = fixture.stored())
                val baseline =
                    assertIs<ApplySettlement.Accepted>(
                        popup.chooseTheme(fixture.themeChoice(remembered)).settlement(),
                    ).document
                val host = fixture.host(baseline, systemAppearanceAvailable = true)
                val follow = host.button(label)
                val night = host.nightThemeCombo()
                val originallyFollowing = follow.isSelected
                assertEquals(originallyFollowing, night.isVisible)
                assertEquals("Mirage", night.selectedItem)

                if (!originallyFollowing) follow.doClick()
                assertTrue(night.isVisible)
                night.selectedItem = "Dark"
                assertTrue(host.isModified)
                assertEquals(baseline, fixture.stored())
                host.cancel()
                assertEquals(originallyFollowing, follow.isSelected)
                assertEquals(originallyFollowing, night.isVisible)
                assertEquals("Mirage", night.selectedItem)
                assertEquals(baseline, fixture.stored())

                if (!originallyFollowing) follow.doClick()
                night.selectedItem = "Dark"
                with(assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document) {
                    val after =
                        shared.system.records
                            .associateBy { it.key.name }
                    assertEquals(
                        RawValue.Text(remembered.replace("Mirage", "Dark")),
                        after.getValue("lastDarkAppearanceTheme").value,
                    )
                    assertEquals(RawValue.BooleanValue(true), after.getValue("followSystemAppearance").value)
                    val changed = setOf("lastDarkAppearanceTheme", "followSystemAppearance")
                    assertEquals(
                        baseline.shared.system.records
                            .filterNot { it.key.name in changed },
                        after
                            .filterKeys { it !in changed }
                            .values
                            .toList(),
                    )
                    assertEquals(baseline.currents, currents)
                }
                val reopened = fixture.host(fixture.reopen(), systemAppearanceAvailable = true)
                assertTrue(reopened.button(label).isSelected)
                assertEquals("Dark", reopened.nightThemeCombo().selectedItem)
            }
        }

    fun editSystemAccentRule() =
        exercise(systemExpanded = true) { fixture, portableHost ->
            val label = "Follow system accent color"
            assertTrue(components(portableHost.panel).filterIsInstance<AbstractButton>().none { it.text == label })
            val before = fixture.stored()
            assertEquals(SystemAccentPolicy.FORCE_OFF, before.shared.systemAccentPolicy)
            val host = fixture.host(before, systemAppearanceAvailable = true, observeRotation = true)
            val rule = host.systemAccentRule()
            val follow = host.button(label)
            val notice =
                components(
                    host.panel,
                ).filterIsInstance<JLabel>().single { it.text == "Following system accent" }
            assertEquals("Off for all profiles", rule.selectedItem)
            assertFalse(follow.isSelected)
            assertFalse(notice.isVisible)

            rule.selectedItem = "On for all profiles"
            assertFalse(follow.isSelected)
            assertTrue(follow.isEnabled)
            assertTrue(notice.isVisible)
            host.button("Current").doClick()
            assertFalse(notice.isVisible)
            host.button("Draft").doClick()
            assertTrue(notice.isVisible)
            follow.doClick()
            assertTrue(follow.isSelected)
            rule.selectedItem = "Off for all profiles"
            assertTrue(follow.isSelected)
            assertFalse(notice.isVisible)
            assertTrue(host.isModified)
            assertEquals(before, fixture.stored())
            host.cancel()
            assertEquals("Off for all profiles", rule.selectedItem)
            assertFalse(follow.isSelected)
            assertFalse(host.isModified)
            assertEquals(before, fixture.stored())

            follow.doClick()
            rule.selectedItem = "By profile"
            assertTrue(notice.isVisible)
            with(assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document) {
                assertEquals(before.shared.copy(systemAccentPolicy = SystemAccentPolicy.BY_PROFILE), shared)
                val accent = currents.global.appearance.accent.records
                assertEquals(RawValue.BooleanValue(true), accent.single { it.key.name == "followSystemAccent" }.value)
                assertEquals(
                    before.currents.global.appearance.accent.records
                        .filterNot { it.key.name == "followSystemAccent" },
                    accent.filterNot { it.key.name == "followSystemAccent" },
                )
            }
            val reopened = fixture.host(fixture.reopen(), systemAppearanceAvailable = true)
            assertEquals("By profile", reopened.systemAccentRule().selectedItem)
            assertTrue(reopened.button(label).isSelected)
        }

    fun previewChangedSystemRule() =
        exercise(systemExpanded = true) { fixture, _ ->
            val before = fixture.closePinnedProject()
            val host = fixture.host(before, systemAppearanceAvailable = true)
            val rule = host.systemAccentRule()
            assertEquals(PINNED_ACCENT, previewHex(host))

            rule.selectedItem = "By profile"
            assertEquals(MIGRATED_ACCENT, previewHex(host))
            rule.selectedItem = "Off for all profiles"
            assertEquals(PINNED_ACCENT, previewHex(host))
            rule.selectedItem = "By profile"
            host.button("Current").doClick()
            assertEquals(PINNED_ACCENT, previewHex(host))

            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertNull(requireNotNull(accepted.runtime.effectiveContinuation).accent)
            assertEquals(MIGRATED_ACCENT, previewHex(host))
        }

    fun restoreSystemDisclosure() =
        exercise { fixture, _ ->
            val before = fixture.stored()
            val (key, value) =
                before.auxiliary.ui.records
                    .single { it.key.name == "systemGroupExpanded" }
            assertEquals(RawValue.BooleanValue(false), value)
            val host = fixture.host(before, systemAppearanceAvailable = true)
            val follow = host.button("Follow system appearance (Light / Dark)")
            assertFalse(host.shows(follow))
            val profileFollow = host.button("Follow system accent color")
            assertFalse(host.shows(profileFollow))
            assertEquals(before, fixture.stored())

            components(host.panel)
                .filterIsInstance<ActionLink>()
                .single { it.text == "System accent rule · Off for all profiles" }
                .doClick()
            assertTrue(host.shows(follow))
            assertTrue(host.shows(profileFollow))
            assertFalse(host.isModified)
            profileFollow.doClick()
            assertTrue(host.isModified)
            val saved = fixture.stored()
            val ui = saved.auxiliary.ui.records
            assertEquals(RawValue.BooleanValue(true), ui.single { it.key == key }.value)
            val otherUi =
                before.auxiliary.ui.records
                    .filterNot { it.key == key }
            assertEquals(otherUi, ui.filterNot { it.key == key })
            val expected =
                before.copy(
                    header = saved.header,
                    auxiliary = before.auxiliary.copy(ui = saved.auxiliary.ui),
                )
            assertEquals(expected, saved)

            host.cancel()
            assertFalse(host.isModified)
            assertTrue(host.shows(follow))
            assertEquals(saved, fixture.stored())
            val reopened = fixture.host(fixture.reopen(), systemAppearanceAvailable = true)
            assertTrue(reopened.shows(reopened.button("Follow system appearance (Light / Dark)")))

            reopened.toggleDisclosure("Theme and system")
            assertFalse(reopened.shows(reopened.button("Follow system appearance (Light / Dark)")))
            val collapsed = fixture.reopen()
            val collapsedRecords = collapsed.auxiliary.ui.records
            assertEquals(RawValue.BooleanValue(false), collapsedRecords.single { it.key == key }.value)
            assertEquals(otherUi, collapsedRecords.filterNot { it.key == key })
            assertEquals(before.copy(header = collapsed.header, auxiliary = collapsed.auxiliary), collapsed)
            val restored = fixture.host(collapsed, systemAppearanceAvailable = true)
            assertFalse(restored.shows(restored.button("Follow system appearance (Light / Dark)")))
        }

    fun applyAfterSystemDisclosure() =
        exercise { fixture, _ ->
            val before = fixture.stored()
            val host = fixture.host(before, systemAppearanceAvailable = true)
            host.toggleDisclosure("Theme and system")
            host.schemeSyncButton().doClick()
            assertTrue(host.isModified)
            host.toggleDisclosure("Theme and system")
            host.toggleDisclosure("Theme and system")
            assertFalse(host.schemeSyncButton().isSelected)
            val afterDisclosure = fixture.stored()
            assertNotEquals(before.auxiliary.ui, afterDisclosure.auxiliary.ui)
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(afterDisclosure.auxiliary, accepted.auxiliary)
            val reopened = fixture.host(fixture.reopen(), systemAppearanceAvailable = true)
            assertFalse(reopened.schemeSyncButton().isSelected)
            assertTrue(reopened.shows(reopened.button("Follow system appearance (Light / Dark)")))
        }

    fun reportUnconfirmedSystemDisclosure() =
        exercise { fixture, _ ->
            val before = fixture.stored()
            val host = fixture.host(before, systemAppearanceAvailable = true)
            val follow = host.button("Follow system appearance (Light / Dark)")
            val accent = host.button("Follow system accent color")
            accent.doClick()
            fixture.failNextMetadataCommit()
            host.toggleDisclosure("Theme and system")
            assertFalse(host.shows(follow))
            assertTrue(host.hasVisibleText("Couldn't save System expansion"))
            assertTrue(accent.isSelected)
            assertTrue(host.isModified)
            assertEquals(before, fixture.stored())

            fixture.failNextMetadataCleanup()
            host.toggleDisclosure("Theme and system")
            assertTrue(host.shows(follow))
            assertTrue(host.hasVisibleText("System expansion save pending"))
            assertTrue(accent.isSelected)
            assertTrue(host.isModified)

            fixture.failNextMetadataCommit()
            host.toggleDisclosure("Theme and system")
            assertTrue(host.hasVisibleText("Couldn't save System expansion"))
            assertTrue(host.shows(follow))
            assertTrue(host.isModified)
            val restored = fixture.host(fixture.reopen(), systemAppearanceAvailable = true)
            assertTrue(restored.shows(restored.button("Follow system appearance (Light / Dark)")))
        }

    private fun StudioSettingsHost.toggleDisclosure(title: String) {
        val group = components(panel).filterIsInstance<TitledSeparator>().single { it.label.text == title }
        assertTrue(shows(group), "$title must be visible before it can be toggled")
        val heading = group.parent
        if (heading is JToggleButton) return heading.doClick(0)
        group.dispatchEvent(MouseEvent(group, MouseEvent.MOUSE_RELEASED, 0, 0, 1, 1, 1, false, MouseEvent.BUTTON1))
    }

    private fun StudioSettingsHost.hasVisibleText(text: String): Boolean =
        components(panel).filterIsInstance<JLabel>().any { it.text == text && shows(it) }

    private fun StudioSettingsHost.sourceShows(text: String): Boolean {
        val source = components(panel).filterIsInstance<StudioAccentSource>().single()
        return components(source).filterIsInstance<JLabel>().any { text in it.text.orEmpty() && shows(it) }
    }

    fun editOverridePins(project: Project) =
        exercise(systemExpanded = true) { fixture, _ ->
            val legacy = StudioPinTable(StudioPinKind.PROJECT)
            val savedPath = "archive${File.separator}old${File.separator}"
            legacy.render(listOf(StudioPinRow(savedPath, null, "#FFCD66")))
            assertEquals("old", legacy.getValueAt(0, 1))

            val projectKey = requireNotNull(AccentResolver.projectKey(project))
            val systemAccent = "#73D0FF"
            var licensed = true
            val context =
                StudioOverrideContext(
                    project,
                    MappingPrompts(
                        projectMapping = { _, excluded ->
                            assertEquals(setOf("/work/z", "/work/a"), excluded)
                            ProjectMapping("/work/extra", "<html>Extra</html>", "#FFA659")
                        },
                        languageMapping = { _, excluded ->
                            assertTrue(excluded.isEmpty())
                            LanguageMapping("kotlin", "Kotlin", "#DFBFFF")
                        },
                        accentHex = { _, hex, _ ->
                            assertEquals("#FFA659", hex)
                            "#F07178"
                        },
                    ),
                    isLicensed = { licensed },
                    readSystemAccent = { systemAccent },
                )
            val state = fixture.stored()
            val host =
                fixture.host(state, systemAppearanceAvailable = true, observeRotation = true, overrideContext = context)
            host.systemAccentRule().selectedItem = "On for all profiles"
            assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement)
            host.cancel()
            host.toggleDisclosure("Overrides")
            val disclosed = fixture.stored()
            val projects = host.visiblePinTable()
            val original = listOf("/work/z", "/work/a")
            assertEquals(original, projects.projectKeys())

            host.pinAction("Add")
            assertEquals(original + "/work/extra", projects.projectKeys())
            assertEquals("<html>Extra</html>", projects.getValueAt(2, 1))
            host.pinAction("Edit Color")
            assertEquals("#F07178", projects.getValueAt(2, 0))
            host.pinAction("Remove")
            assertEquals(original, projects.projectKeys())
            host.systemAccentRule().selectedItem = "Off for all profiles"
            host.pinAction("Pin Current Project")
            assertEquals(original + projectKey, projects.projectKeys())
            assertEquals(systemAccent, projects.getValueAt(2, 0))
            host.button("Languages").doClick()
            host.pinAction("Add")
            assertEquals("#DFBFFF", host.visiblePinTable().getValueAt(0, 0))
            host.assertSummary("Overrides", "3 projects · 1 language")
            assertEquals(disclosed, fixture.stored())

            host.cancel()
            assertEquals(0, host.visiblePinTable().rowCount)
            host.button("Projects").doClick()
            assertEquals(original, projects.projectKeys())
            host.pinAction("Pin Current Project")
            licensed = false
            assertEquals(
                Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED),
                host.apply(UUID.randomUUID()),
            )
            assertEquals(disclosed, fixture.stored())
            assertTrue(host.isModified)
            licensed = true
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(disclosed.currents, accepted.currents)
            val reopened = fixture.host(fixture.reopen(), overrideContext = context)
            assertEquals(original + projectKey, reopened.visiblePinTable().projectKeys())
            assertEquals(systemAccent, reopened.visiblePinTable().getValueAt(2, 0))
        }

    fun editProjectIconAccent(project: Project) =
        exercise { fixture, _ ->
            var licensed = true
            val context = StudioOverrideContext(project, isLicensed = { licensed })
            val host = fixture.host(fixture.stored(), overrideContext = context)
            host.toggleDisclosure("Overrides")
            val disclosed = fixture.stored()
            val label = "Automatically pin an accent from the project icon"
            val useProjectIcon = host.button(label)
            assertFalse(useProjectIcon.isSelected)
            useProjectIcon.doClick()
            assertTrue(host.isModified)
            assertEquals(disclosed, fixture.stored())
            host.cancel()
            assertFalse(useProjectIcon.isSelected)

            useProjectIcon.doClick()
            licensed = false
            assertEquals(
                Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED),
                host.apply(UUID.randomUUID()),
            )
            assertEquals(disclosed, fixture.stored())
            licensed = true
            with(assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document) {
                assertEquals(disclosed.shared.mappings, shared.mappings)
                assertEquals(disclosed.currents, currents)
            }
            host.close()

            val saved = fixture.reopen()
            licensed = false
            fixture.host(saved, overrideContext = context).use { locked ->
                assertTrue(locked.button(label).isSelected)
                assertFalse(locked.button(label).isEnabled)
            }
            licensed = true
            fixture.host(saved, overrideContext = context).use { editable ->
                editable.button(label).doClick()
                licensed = false
                assertIs<ApplySettlement.Accepted>(editable.applyDraft().settlement)
            }
            fixture.host(fixture.reopen(), overrideContext = context).use { reopened ->
                assertFalse(reopened.button(label).isSelected)
            }
        }

    fun pinGlobalAccentFromProjectSettings(project: Project) =
        exercise { fixture, _ ->
            val key = checkNotNull(AccentResolver.projectKey(project))
            val target = StudioTarget.Project(StudioProjectKey(key))
            val projectAccent = AYU_ACCENT_PRESETS.first().hex
            val accepted = fixture.saveProjectAppearance(projectAccent, target.key)
            val overrides = StudioOverrideContext(project, isLicensed = { true }, readSystemAccent = { null })
            fixture.observedTarget = target
            fixture.host(accepted, systemAppearanceAvailable = true, overrideContext = overrides).use { host ->
                assertEquals(projectAccent, previewHex(host))
                val source = host.button("View color source").accessibleContext
                val initial = "${project.name} has $projectAccent in its profile palette."
                assertEquals(initial, source.accessibleDescription)
                host.clickSwatch("#5CCFE6")
                assertTrue(host.sourceShows("Global palette · #5CCFE6"))
                host.systemAccentRule().selectedItem = "On for all profiles"
                assertEquals("${project.name} is set to follow the system accent.", source.accessibleDescription)
                host.cancel()
                assertEquals(initial, source.accessibleDescription)
                host.toggleDisclosure("Overrides")
                host.pinAction("Pin Current Project")
                val projects = host.visiblePinTable()
                val pinned = projects.projectKeys().indexOf(key)
                assertTrue(pinned >= 0)
                assertEquals(MIGRATED_ACCENT, projects.getValueAt(pinned, 0))
            }
        }

    fun releaseProjectAccent(project: Project) =
        exercise { fixture, _ ->
            val key = requireNotNull(AccentResolver.projectKey(project))
            val original = fixture.applyRotationInterval()
            val rotation = requireNotNull(original.runtime.rotation?.output)
            val color = AccentHex.require("#5CCFE6")
            val pin = StudioOverrideEdit.PutProject(key, project.name, color)
            val saved =
                fixture.applyGlobal(original, observeRotation = true) { work ->
                    work.copy(shared = StudioOverrideEdits.edit(original.shared.mappings, work.shared, pin))
                }
            var licensed = true
            var systemReads = 0
            val context =
                StudioOverrideContext(
                    project,
                    isLicensed = { licensed },
                    readSystemAccent = {
                        systemReads++
                        null
                    },
                )
            val settings =
                fixture.host(saved, systemAppearanceAvailable = true, observeRotation = true, overrideContext = context)
            settings.use { host ->
                val release = host.button("Use global here")
                val edit = host.button("Edit override")
                assertTrue(host.shows(release))
                assertTrue(host.shows(edit))
                assertEquals(rotation, saved.runtime.rotation?.output)
                assertNotEquals(rotation.hex, currentAccent(saved))
                assertTrue(release.toolTipText.contains(currentAccent(saved)))
                assertTrue(edit.accessibleContext.accessibleDescription.contains(color.value))
                assertTrue(host.sourceShows("This project uses its own accent, Cyan."))
                host.assertSummary("Overrides", "3 projects")
                val overrides = host.accentHeading("Overrides")
                assertTrue(overrides.accessibleContext.accessibleDescription.contains(color.value))
                host.clickSwatch("#F28779")
                assertEquals("#F28779", previewHex(host))
                assertTrue(release.toolTipText.contains("#F28779"))
                host.panel.setSize(833, 500)
                edit.doClick()
                host.button("Languages").doClick()
                edit.doClick()
                repeat(4) { components(host.panel).filterIsInstance<Container>().forEach(Container::doLayout) }
                yield()
                val table = host.visiblePinTable()
                assertEquals(key, table.selectedPin()?.key)
                val cell = table.getCellRect(table.selectedRow, 0, false)
                assertTrue(table.visibleRect.contains(cell), "Project row $cell outside ${table.visibleRect}")
                val originalKeys = listOf("/work/z", "/work/a", key)
                assertEquals(originalKeys, table.projectKeys())
                table.selectKey("/work/z")
                licensed = false
                release.doClick()
                assertEquals(originalKeys, table.projectKeys())
                licensed = true
                release.doClick()
                assertEquals(originalKeys.dropLast(1), table.projectKeys())
                assertEquals("/work/z", table.selectedPin()?.key)
                host.assertSummary("Overrides", "2 projects")
                assertFalse(overrides.accessibleContext.accessibleDescription.contains(color.value))
                assertFalse(host.shows(release))
                assertEquals("#F28779", previewHex(host))
                assertEquals(saved.shared.mappings, fixture.stored().shared.mappings)
                host.cancel()
                assertEquals(originalKeys, table.projectKeys())
                assertTrue(host.shows(release))
                assertFalse(host.isModified)

                host.systemAccentRule().selectedItem = "On for all profiles"
                assertEquals(0, systemReads)
                assertEquals("Remove project pin", release.text)
                assertTrue(release.toolTipText.contains("system accent when available"))
                release.doClick()
                assertEquals(0, systemReads)
                assertEquals(originalKeys.dropLast(1), table.projectKeys())
                assertTrue(host.sourceShows("Follow system accent"))
                host.cancel()
                release.doClick()
                assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement)
            }
            with(fixture.reopen()) {
                // Edited fields no longer carry the original XML lexeme. Their ordered values must round-trip.
                val expected = original.shared.mappings.records
                val actual = shared.mappings.records
                assertEquals(expected.map(StudioField::key), actual.map(StudioField::key))
                assertEquals(expected.map(StudioField::value), actual.map(StudioField::value))
                assertEquals(original.shared.mappings.extensions, shared.mappings.extensions)
                assertEquals(original.currents, currents)
                assertEquals(rotation, runtime.rotation?.output)
            }
        }

    fun editProjectAccentRules(project: Project) =
        exercise { fixture, _ ->
            val key = requireNotNull(AccentResolver.projectKey(project))
            val baseline = fixture.stored()
            val fields = baseline.shared.mappings
            val saved =
                fixture.applyGlobal(baseline) { work ->
                    val edits =
                        listOf(
                            StudioOverrideEdit.PutProject(key, project.name, AccentHex.require("#73D0FF")),
                            StudioOverrideEdit.Put(StudioPinKind.LANGUAGE, "kotlin", AccentHex.require("#FFA659")),
                            StudioOverrideEdit.ForceLanguage(key, "kotlin"),
                            StudioOverrideEdit.FallbackAccent(key, AccentHex.require("#95E6CB")),
                        )
                    val pending =
                        edits.fold(work.shared) { previous, edit ->
                            StudioOverrideEdits.edit(fields, previous, edit)
                        }
                    work.copy(shared = pending)
                }
            val context = StudioOverrideContext(project, isLicensed = { true })
            fixture.host(saved, overrideContext = context).use { host ->
                val source = host.button("Edit override")
                assertTrue(host.shows(source))
                assertEquals(
                    "${project.name} uses #73D0FF from its project override.",
                    source.accessibleContext.accessibleDescription,
                )
                assertTrue(host.sourceShows("This project uses its own accent, Sky."))
                assertTrue(source.toolTipText.contains(project.name))
                assertFalse(host.shows(host.button("Automatically pin an accent from the project icon")))
                assertFalse(StudioDisclosure.OVERRIDES.expanded(fixture.stored().auxiliary.ui))
                source.doClick()
                assertFalse(host.isModified)
                val before = fixture.stored()
                assertFalse(StudioDisclosure.OVERRIDES.expanded(before.auxiliary.ui))
                var pending: ((StudioDisclosureSave) -> Unit)? = null
                fixture.deferExpansion = { pending = it }
                host.toggleDisclosure("Overrides")
                assertFalse(host.shows(host.button("Automatically pin an accent from the project icon")))
                source.doClick()
                assertNotNull(pending)(StudioDisclosureSave.Failed(null))
                assertTrue(host.hasVisibleText("Couldn't save Overrides expansion"))
                val diagnostics = host.visibleDiagnostics()
                assertTrue("Accent source: Project override" in diagnostics.currentSummaryForTest())
                assertTrue("Kotlin (manual)" in diagnostics.currentSummaryForTest())
                assertEquals(key, host.visiblePinTable().selectedPin()?.key)
                val release = host.button("Use language here")
                assertTrue(release.toolTipText.contains("#FFA659"))
                release.doClick()
                assertTrue("Accent source: Language override (Kotlin, manual)" in diagnostics.currentSummaryForTest())
                assertTrue(host.sourceShows("forced language override"))
                assertTrue(host.sourceShows("#FFA659"))
                assertFalse(host.shows(release))
                diagnostics.triggerActionForTest(ProjectLanguageResolutionPanel.CLEAR_FORCED_LANGUAGE_LABEL)
                assertFalse("Kotlin (manual)" in diagnostics.currentSummaryForTest())
                assertEquals(before, fixture.stored())
                host.cancel()
                assertTrue("Accent source: Project override" in diagnostics.currentSummaryForTest())
                assertTrue(host.sourceShows("This project uses its own accent, Sky."))
                assertTrue(host.shows(release))
                assertTrue("Kotlin (manual)" in diagnostics.currentSummaryForTest())

                ProjectLanguageDetector.invalidate(project)
                diagnostics.triggerActionForTest(ProjectLanguageResolutionPanel.CLEAR_FORCED_LANGUAGE_LABEL)
                assertTrue(host.shows(host.button("Remove project pin")))
                diagnostics.triggerActionForTest(ProjectLanguageResolutionPanel.CLEAR_FALLBACK_LABEL)
                val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
                assertEquals(before.currents, accepted.currents)
                val mappings = StudioMappingsSnapshot(fixture.reopen().shared.mappings, emptyList())
                assertFalse(mappings.hasForcedLanguageEntry(key))
                assertFalse(mappings.hasProjectFallbackCandidate(key))
                assertEquals("#73D0FF", mappings.projectAccent(key))
            }
        }

    fun clearBlankLanguageRule(project: Project) =
        exercise { fixture, _ ->
            val key = requireNotNull(AccentResolver.projectKey(project))
            val baseline = fixture.stored()
            val stored =
                fixture.applyGlobal(baseline) { work ->
                    val blank = StudioOverrideEdit.ForceLanguage(key, "  ")
                    work.copy(shared = StudioOverrideEdits.edit(baseline.shared.mappings, work.shared, blank))
                }
            val context = StudioOverrideContext(project, isLicensed = { true })
            fixture.host(stored, overrideContext = context).use { host ->
                host.toggleDisclosure("Overrides")
                val before = fixture.stored().shared.mappings
                assertTrue(StudioMappingsSnapshot(before, emptyList()).hasForcedLanguageEntry(key))
                val diagnostics = host.visibleDiagnostics()
                diagnostics.triggerActionForTest(ProjectLanguageResolutionPanel.CLEAR_FORCED_LANGUAGE_LABEL)
                assertEquals(before, fixture.stored().shared.mappings)
                assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement)
                val reopened = StudioMappingsSnapshot(fixture.reopen().shared.mappings, emptyList())
                assertFalse(reopened.hasForcedLanguageEntry(key))
            }
        }

    fun refreshUnshownDiagnostics(project: Project) =
        exercise { fixture, _ ->
            val context = StudioOverrideContext(project, isLicensed = { true })
            ProjectLanguageDetector.invalidate(project)
            fixture.host(fixture.stored(), overrideContext = context).use { host ->
                host.toggleDisclosure("Overrides")
                val diagnostics = host.visibleDiagnostics()
                assertFalse(diagnostics.isDisplayable)
                assertTrue("Detection pending" in diagnostics.currentSummaryForTest())
                val completed = CompletableDeferred<Unit>()
                val connection = project.messageBus.connect()
                connection.subscribe(
                    ProjectLanguageDetectionListener.TOPIC,
                    ProjectLanguageDetectionListener { completed.complete(Unit) },
                )
                try {
                    diagnostics.triggerActionForTest(ProjectLanguageResolutionPanel.RESCAN_LABEL)
                    withTimeout(15.seconds) { completed.await() }
                    yield()
                    assertNotEquals(ProjectLanguageVerdict.Cold, ProjectLanguageDetector.verdict(project))
                    assertFalse("Detection pending" in diagnostics.currentSummaryForTest())
                } finally {
                    connection.disconnect()
                    ProjectLanguageDetector.invalidate(project)
                }
            }
        }

    private fun StudioSettingsHost.visibleDiagnostics(): ProjectLanguageResolutionPanel =
        components(panel).filterIsInstance<ProjectLanguageResolutionPanel>().single { shows(it) }

    private fun StudioSettingsHost.visiblePinTable(): StudioPinTable =
        components(panel).filterIsInstance<StudioPinTable>().single { shows(it) }

    private fun StudioPinTable.projectKeys(): List<String> = (0 until rowCount).map { getValueAt(it, 2) as String }

    private fun StudioSettingsHost.pinAction(name: String) {
        val action =
            components(panel)
                .filterIsInstance<ActionToolbar>()
                .filter { shows(it.component) }
                .flatMap { (it.actionGroup as DefaultActionGroup).childActionsOrStubs.asList() }
                .single { it.templatePresentation.text == name }
        ActionUtil.performActionDumbAwareWithCallbacks(action, TestActionEvent.createTestEvent(action))
    }

    private fun StudioSettingsHost.shows(component: Component): Boolean =
        generateSequence(component) { it.parent }.takeWhile { it !== panel }.all { it.isVisible }

    private fun StudioSettingsHost.systemAccentRule(): JComboBox<*> =
        components(panel).filterIsInstance<JComboBox<*>>().single {
            it.itemCount == 3 && it.getItemAt(0) == "By profile"
        }

    private fun StudioSettingsHost.schemeSyncButton(): AbstractButton = button("Sync editor scheme with Ayu theme")

    private fun StudioSettingsHost.resetButton(): AbstractButton {
        val reset = button("Reset to default")
        assertTrue(shows(reset))
        return reset
    }

    private fun StudioSettingsHost.button(label: String): AbstractButton =
        components(panel).filterIsInstance<AbstractButton>().single { it.text == label }

    private fun StudioSettingsHost.nightThemeCombo(): JComboBox<*> =
        components(panel).filterIsInstance<JComboBox<*>>().single {
            it.itemCount == 2 && it.getItemAt(0) == "Mirage"
        }

    fun reviewOpenSettings() =
        exercise { fixture, host ->
            val before = fixture.document
            val coral = AYU_ACCENT_PRESETS.first().hex
            host.clickSwatch(coral)
            assertEquals(coral, previewHex(host))
            assertEquals(before, fixture.stored())

            val cyan = "#5CCFE6"
            val request = fixture.popupAccent(before, cyan)
            val blocked = assertIs<Submission.Review>(fixture.submitPopup(request))
            val open = assertIs<AcceptanceReview.LiveSession>(blocked.items.single()).session
            assertEquals(before.currents, fixture.stored().currents)
            assertEquals(fixture.originalUnderline.rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertTrue(host.isModified)

            assertIs<DraftWriteResult.Saved>(host.cancel())
            host.clickSwatch(coral)
            val reopened = assertIs<Submission.Review>(fixture.submitPopup(request))
            val renewed = assertIs<AcceptanceReview.LiveSession>(reopened.items.single()).session
            assertNotEquals(open, renewed)

            host.close()
            val admission = assertIs<Submission.Admitted<ApplyExecution>>(fixture.submitPopup(request))
            val accepted = assertIs<ApplySettlement.Accepted>(admission.result.settlement).document
            assertEquals(cyan, currentAccent(accepted))
            assertEquals(Color.decode(cyan).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
        }

    fun reviewPopupProfile() =
        exercise { fixture, host ->
            coroutineScope {
                val before = fixture.document
                var review = StudioList<AcceptanceReview>(emptyList())
                val section = QuickSwitcherProfilesSection(fixture.openProfilePopup(), this) { review = it }
                assertEquals(before, fixture.stored())

                val coral = AYU_ACCENT_PRESETS.first().hex
                host.clickSwatch(coral)
                assertEquals("Review required", activateAndReadStatus(section))
                val buttons = components(section.component).filterIsInstance<JButton>()
                buttons.single { it.text == "Review changes" }.doClick()
                assertIs<AcceptanceReview.LiveSession>(review.single())
                assertEquals(before, fixture.stored())
                assertEquals(coral, previewHex(host))
                assertEquals(fixture.originalUnderline.rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            }
        }

    fun activateFreePopupProfile() =
        exercise { fixture, _ ->
            coroutineScope {
                val initial = fixture.document
                val popup = fixture.openFreeProfilePopup()
                val profile = popup.profiles.first()
                val section = QuickSwitcherProfilesSection(popup, this) { error("No settings navigation requested") }
                assertEquals(initial, fixture.stored())
                assertEquals("Active · Glow requires Pro · other effects unavailable", activateAndReadStatus(section))

                val accepted = fixture.stored()
                with(accepted.currents.global) {
                    val expectedGlowValues = profile.appearance.glow.orderedValues()
                    val savedGlowValues = appearance.glow.orderedValues()
                    assertEquals(profile.id, source?.id)
                    assertEquals(profile.appearance.font, appearance.font)
                    assertEquals(expectedGlowValues, savedGlowValues)
                    assertEquals(profile.appearance.glow.extensions, appearance.glow.extensions)
                }
                assertEquals(initial.catalog, accepted.catalog)
                assertEquals(initial.shared, accepted.shared)
                val hex = currentAccent(accepted)
                assertNotEquals(MIGRATED_ACCENT, hex)
                assertEquals(Color.decode(hex).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
                assertEquals(initial.sessions, accepted.sessions)
                assertEquals(
                    "Active · Glow requires Pro · other effects unavailable",
                    activateAndReadStatus(section, 1),
                )
                with(fixture.reopen()) {
                    assertEquals(popup.profiles[1].id, currents.global.source?.id)
                    assertEquals(initial.sessions, sessions)
                }
                assertContentEquals(fixture.legacy, fixture.readLegacy())
            }
        }

    fun rejectChangedPopupProfile() =
        exercise { fixture, _ ->
            coroutineScope {
                val popup = fixture.openFreeProfilePopup()
                val profile = popup.profiles.filterIsInstance<ProfileDefinition.User>().single()
                val section = QuickSwitcherProfilesSection(popup, this) {}
                val latest =
                    fixture.applyGlobal(fixture.document) { work ->
                        val rename = CatalogIntent.Rename(profile, "Renamed in Settings")
                        work.copy(catalog = StudioList(listOf(rename)))
                    }
                val index = popup.profiles.indexOf(profile)
                assertEquals("Reopen the switcher to refresh profiles", activateAndReadStatus(section, index))
                assertEquals(latest, fixture.stored())
            }
        }

    fun rejectStaleProfileTarget() =
        exercise { fixture, _ ->
            coroutineScope {
                val section = QuickSwitcherProfilesSection(fixture.openProfilePopup(), this) {}
                fixture.observedTargetGeneration++
                assertEquals("Project changed. Reopen the switcher", activateAndReadStatus(section))
                assertEquals(fixture.document.currents, fixture.stored().currents)
                assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))

                val key = StudioProjectKey("/work/closed")
                val projectDocument = fixture.saveProjectAppearance(MIGRATED_ACCENT, key)
                val removedProject = StudioTarget.Project(key)
                val unavailable =
                    TargetObservation(removedProject, fixture.observedTargetGeneration, TargetPresence.UNAVAILABLE)
                val reopened =
                    QuickSwitcherProfilesSection(fixture.openProfilePopup(unavailable, projectDocument), this) {}
                val buttons = components(reopened.component).filterIsInstance<JButton>()
                assertFalse(buttons.single { it.text == "Activate" }.isEnabled)
                assertTrue(buttons.single { it.text == "Open settings…" }.isEnabled)
            }
        }

    fun explainUnavailableProfileFont() =
        exercise { fixture, _ ->
            coroutineScope {
                val section = QuickSwitcherProfilesSection(fixture.openProfilePopup(), this) {}
                val statuses =
                    mapOf(
                        FontAvailability.MISSING_CURATED to "Install the profile font in Settings",
                        FontAvailability.MISSING_CUSTOM to "Choose an available font in Settings",
                        FontAvailability.CORRUPTED to "Reinstall the profile font in Settings",
                        FontAvailability.RESTART_REQUIRED to "Restart to use the profile font",
                        FontAvailability.UNCONFIRMED to "Profile could not be activated",
                    )
                for (availability in statuses.keys) {
                    fixture.fontAvailability = availability
                    assertEquals(statuses.getValue(availability), activateAndReadStatus(section))
                    assertEquals(fixture.document.currents, fixture.stored().currents)
                    assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))
                }
            }
        }

    fun settleClosedProfilePopup() =
        exercise { fixture, _ ->
            val popup = fixture.openFreeProfilePopup()
            val section =
                coroutineScope {
                    val view = QuickSwitcherProfilesSection(popup, this) {}
                    fixture.afterCapture = view::close
                    clickActivate(view)
                    view
                }
            yield()
            val status = components(section.component).filterIsInstance<JLabel>().single()
            assertEquals("Applying profile…", status.text)
            val accepted = fixture.stored()
            val current = accepted.currents.global
            assertEquals(popup.profiles.first().id, current.source?.id)
            assertEquals(Color.decode(currentAccent(accepted)).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
        }

    fun retryFailedPopupProfile() =
        exercise { fixture, _ ->
            coroutineScope {
                val popup = fixture.openFreeProfilePopup()
                val section = QuickSwitcherProfilesSection(popup, this) {}
                fixture.beforeObservation = { error("Native target observation failed") }
                assertEquals("Profile activation could not be confirmed", activateAndReadStatus(section))
                assertEquals(fixture.document, fixture.stored())
                fixture.beforeObservation = {}
                fixture.afterEffects = { error("Native apply failed") }
                assertEquals("Profile could not be activated", activateAndReadStatus(section))
                assertEquals(fixture.document.currents, fixture.stored().currents)
                assertEquals(fixture.originalUnderline.rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)

                fixture.afterEffects = {}
                fixture.afterRelease = { error("The native lease could not be released") }
                assertEquals("Active · cleanup needs attention", activateAndReadStatus(section))
                val current = fixture.storedDuringCleanup().currents.global
                assertEquals(popup.profiles.first().id, current.source?.id)
            }
        }

    fun chooseRetainedAccentFromPopup() =
        exercise { fixture, _ ->
            val before = fixture.closePinnedProject()
            val popup = fixture.openProfilePopup(captured = before)
            val chosen = AccentHex.unsafeOf(MIGRATED_ACCENT)
            val settlement = popup.chooseAccent(AccentContext.Ayu(AyuVariant.MIRAGE), chosen).settlement()
            val accepted = assertIs<ApplySettlement.Accepted>(settlement).document
            assertEquals(before.currents, accepted.currents)
            assertEquals(before.catalog, accepted.catalog)
            assertEquals(before.shared, accepted.shared)
            assertEquals(before.sessions, accepted.sessions)
            assertNull(StudioAccentContinuationPolicy.retainedColor(accepted, StudioTarget.Global, AyuVariant.MIRAGE))
            assertEquals(Color.decode(chosen.value).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertEquals(accepted, fixture.reopen())
        }

    fun chooseExternalAccentFromPopup() =
        exercise { fixture, _ ->
            val before = fixture.document
            val chosen = AccentHex.unsafeOf("#5CCFE6")
            val popup = fixture.openProfilePopup()
            val accepted =
                assertIs<ApplySettlement.Accepted>(
                    popup.chooseAccent(AccentContext.External, chosen).settlement(),
                ).document
            with(before) {
                val expected = StudioPluginsEditing.settings(shared.plugins)
                val actual = StudioPluginsEditing.settings(accepted.shared.plugins)
                assertEquals(
                    expected.copy(
                        externalAccentSource = ExternalAccentSource.MANUAL.name,
                        externalAccent = chosen.value,
                    ),
                    actual,
                )
                assertEquals(currents, accepted.currents)
                assertEquals(shared.copy(plugins = accepted.shared.plugins), accepted.shared)
                assertEquals(sessions, accepted.sessions)
            }
            assertEquals(accepted, fixture.reopen())
        }

    fun rememberPopupThemes() =
        exercise { fixture, _ ->
            val initial = fixture.document
            val popup = fixture.openProfilePopup()
            val darkTheme = "Ayu Dark (Islands UI)"
            val lightTheme = "Ayu Light"
            val dark =
                assertIs<ApplySettlement.Accepted>(
                    popup.chooseTheme(fixture.themeChoice(darkTheme)).settlement(),
                ).document
            val light =
                assertIs<ApplySettlement.Accepted>(
                    popup.chooseTheme(fixture.themeChoice(lightTheme)).settlement(),
                ).document
            with(initial) {
                val original = shared.system.records.toSet()
                val changed = light.shared.system.records - original
                assertEquals(
                    mapOf(
                        "lastDarkAppearanceTheme" to RawValue.Text(darkTheme),
                        "lastLightAppearanceTheme" to RawValue.Text(lightTheme),
                    ),
                    changed.associate { (key, value) -> key.name to value },
                )
                assertEquals(currents, light.currents)
                assertEquals(catalog, light.catalog)
                assertEquals(shared.copy(system = light.shared.system), light.shared)
                assertEquals(sessions, light.sessions)
            }
            assertEquals(dark.runtime, light.runtime)

            val newer = fixture.openProfilePopup(captured = light).chooseTheme(fixture.themeChoice("Ayu Mirage"))
            val latestDocument = assertIs<ApplySettlement.Accepted>(newer.settlement()).document
            val retry = assertIs<Submission.Review>(popup.chooseTheme(fixture.themeChoice(darkTheme)))
            with(assertIs<AcceptanceReview.Field>(retry.items.single()).conflict) {
                assertEquals("lastDarkAppearanceTheme", address.field.name)
                assertEquals(FieldValue.Present(RawValue.Text("Ayu Mirage")), latest)
                assertEquals(FieldValue.Present(RawValue.Text(darkTheme)), mine)
            }
            assertEquals(latestDocument, fixture.reopen())
            assertContentEquals(fixture.legacy, fixture.readLegacy())
        }

    fun applyPopupThemeAndScheme() =
        exercise { fixture, _ ->
            val host = fixture.themeHost
            val mirageScheme = host.scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE))
            val lightScheme = host.scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.LIGHT))
            val lightAccent = StudioAccentEditing.sample(fixture.document.currents.global.appearance, AyuVariant.LIGHT)
            host.selectScheme(mirageScheme)
            val popup = fixture.openProfilePopup()
            val choice = fixture.themeChoice(host.light.name)
            host.acceptsSwitch = false
            assertEquals(ApplySettlement.NotAccepted, popup.chooseTheme(choice).settlement())
            assertEquals(host.mirage, host.observe().theme)
            assertEquals(mirageScheme, host.active())
            assertEquals(fixture.document, fixture.stored())

            host.acceptsSwitch = true
            val first = assertIs<ApplySettlement.Accepted>(popup.chooseTheme(choice).settlement())
            assertEquals(host.light, host.observe().theme)
            assertEquals(lightScheme, host.active())
            assertEquals(Color.decode(lightAccent.value).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)

            host.switchTo(host.mirage)
            host.selectScheme(mirageScheme)
            UIManager.put(AccentUiKeys.TAB_UNDERLINE, fixture.originalUnderline)
            fixture.afterEffects = { error("Another IDE effect failed before saving") }
            assertEquals(ApplySettlement.NotAccepted, popup.chooseTheme(choice).settlement())
            assertEquals(host.mirage, host.observe().theme)
            assertEquals(mirageScheme, host.active())
            assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))
            assertEquals(first.document, fixture.stored())

            fixture.afterEffects = {}
            val retry = assertIs<ApplySettlement.Accepted>(popup.chooseTheme(choice).settlement())
            assertEquals(first.document.shared, retry.document.shared)
            assertEquals(host.light, host.observe().theme)
            assertEquals(lightScheme, host.active())
            assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))

            val stale = StudioThemeChoice(host.mirage.name, host.dark.name)
            assertEquals(ApplySettlement.NotAccepted, popup.chooseTheme(stale).settlement())
            assertEquals(host.light, host.observe().theme)
            assertEquals(lightScheme, host.active())
            assertEquals(retry.document, fixture.reopen())
        }

    fun reviewPopupTheme() =
        exercise { fixture, host ->
            val popup = fixture.openProfilePopup()
            val coral = AYU_ACCENT_PRESETS.first().hex
            host.clickSwatch(coral)

            val rejected = assertIs<Submission.Review>(popup.chooseTheme(fixture.themeChoice("Ayu Dark")))
            assertIs<AcceptanceReview.LiveSession>(rejected.items.single())
            assertEquals(fixture.document, fixture.stored())
            assertEquals(coral, previewHex(host))
        }

    fun pinAccentFromPopup() =
        exercise { fixture, _ ->
            val key = StudioProjectKey("/work/new")
            val chosen = "#D4BFFF"
            val before = fixture.saveProjectAppearance(chosen, key)
            val target = StudioTarget.Project(key)
            val observation = TargetObservation(target, GENERATION, TargetPresence.ACTIVE)
            val context = AccentContext.Ayu(AyuVariant.MIRAGE)
            fixture.observedTarget = target
            val popup =
                fixture.openProfilePopup(observation, before) { accepted ->
                    val mappings = StudioMappingsSnapshot(accepted.shared.mappings, emptyList())
                    val pin = mappings.projectAccent(key.value)
                    val source =
                        if (pin == null) AccentResolver.Source.GLOBAL else AccentResolver.Source.PROJECT_OVERRIDE
                    val winner = AccentResolutionStep(source, pin ?: chosen, StepOutcome.WON, "Confirmed accent")
                    AccentResolutionChain(listOf(winner), winner, null)
                }

            val openedTheme = checkNotNull(fixture.themeHost.observe().theme)
            val qualifyPin = { fixture.themeHost.observe().theme == openedTheme }
            fixture.beforeObservation = { fixture.themeHost.switchTo(fixture.themeHost.dark) }
            assertEquals(ApplySettlement.NotAccepted, popup.pinProjectAccent(context, qualifyPin).settlement())
            assertEquals(before, fixture.stored())
            assertEquals(fixture.themeHost.dark, fixture.themeHost.observe().theme)
            fixture.beforeObservation = {}
            fixture.themeHost.switchTo(openedTheme)

            fixture.afterEffects = { fixture.themeHost.switchTo(fixture.themeHost.dark) }
            assertEquals(ApplySettlement.NotAccepted, popup.pinProjectAccent(context, qualifyPin).settlement())
            assertEquals(before, fixture.stored())
            assertEquals(fixture.themeHost.dark, fixture.themeHost.observe().theme)
            fixture.themeHost.switchTo(openedTheme)

            fixture.afterEffects = { error("Native pin failed") }
            assertEquals(ApplySettlement.NotAccepted, popup.pinProjectAccent(context).settlement())
            assertEquals(before, fixture.stored())
            fixture.afterEffects = {}

            val pinned = assertIs<ApplySettlement.Accepted>(popup.toggleProjectPin(context).settlement()).document
            val mappings = StudioMappingsSnapshot(pinned.shared.mappings, emptyList())
            assertEquals(listOf("/work/z", "/work/a", key.value), mappings.keys(StudioPinKind.PROJECT).toList())
            assertEquals(chosen, mappings.projectAccent(key.value))
            assertEquals("Project", mappings.projectDisplayName(key.value))
            assertEquals(Submission.NoChanges, popup.pinProjectAccent(context))
            assertEquals(pinned, fixture.stored())

            fixture.afterEffects = { error("Native unpin failed") }
            assertEquals(ApplySettlement.NotAccepted, popup.toggleProjectPin(context).settlement())
            assertEquals(pinned, fixture.stored())
            fixture.afterEffects = {}
            val unpinned = assertIs<ApplySettlement.Accepted>(popup.toggleProjectPin(context).settlement()).document
            assertEquals(before.shared.mappings.orderedValues(), unpinned.shared.mappings.orderedValues())
            assertEquals(before.shared.copy(mappings = unpinned.shared.mappings), unpinned.shared)
            assertEquals(before.currents, unpinned.currents)
            assertEquals(before.catalog, unpinned.catalog)
            assertEquals(before.sessions, unpinned.sessions)
            assertEquals(unpinned, fixture.reopen())
        }

    fun toggleSystemAccentFromPopup() =
        exercise { fixture, host ->
            val before = fixture.document
            val popup = fixture.openProfilePopup()
            assertFalse(popup.toggleSelected(StudioQuickToggle.FOLLOW_SYSTEM))
            host.clickSwatch(AYU_ACCENT_PRESETS.first().hex)
            assertIs<Submission.Review>(popup.setToggle(StudioQuickToggle.FOLLOW_SYSTEM, true))
            assertEquals(before.currents, fixture.stored().currents)
            assertIs<DraftWriteResult.Saved>(host.cancel())
            host.close()

            fixture.afterEffects = { error("Native appearance change failed") }
            assertEquals(
                ApplySettlement.NotAccepted,
                popup.setToggle(StudioQuickToggle.FOLLOW_SYSTEM, true).settlement(),
            )
            assertFalse(popup.toggleSelected(StudioQuickToggle.FOLLOW_SYSTEM))
            assertEquals(before, fixture.stored())

            fixture.afterEffects = {}
            val settlement = popup.setToggle(StudioQuickToggle.FOLLOW_SYSTEM, true).settlement()
            val accepted = assertIs<ApplySettlement.Accepted>(settlement).document
            assertTrue(popup.toggleSelected(StudioQuickToggle.FOLLOW_SYSTEM))
            assertFalse(popup.rotationPausedBySystemAccent)
            assertEquals(before.currents.global.appearance.glow, accepted.currents.global.appearance.glow)
            assertEquals(before.shared, accepted.shared)
            assertEquals(accepted, fixture.reopen())
        }

    private fun Submission<ApplyExecution>.settlement() =
        assertIs<Submission.Admitted<ApplyExecution>>(this).result.settlement

    private suspend fun activateAndReadStatus(
        section: QuickSwitcherProfilesSection,
        profileIndex: Int = 0,
    ): String {
        val controls = components(section.component)
        val status = controls.filterIsInstance<JLabel>().single()
        val completed = CompletableDeferred<String>()
        val listener =
            PropertyChangeListener { change ->
                val text = change.newValue as String
                if (text != "Applying profile…") completed.complete(text)
            }
        status.addPropertyChangeListener("text", listener)
        try {
            clickActivate(section, profileIndex)
            return withTimeout(5.seconds) { completed.await() }
        } finally {
            status.removePropertyChangeListener("text", listener)
        }
    }

    private fun clickActivate(
        section: QuickSwitcherProfilesSection,
        profileIndex: Int = 0,
    ) {
        val controls = components(section.component)
        controls.filterIsInstance<JComboBox<*>>().single().selectedIndex = profileIndex
        val activate = controls.filterIsInstance<JButton>().single { it.text == "Activate" }
        assertTrue(activate.isEnabled)
        activate.doClick()
    }

    fun applyRetainedAccentToSwing() =
        exercise { fixture, _ ->
            val before = fixture.closePinnedProject()
            val held = requireNotNull(before.runtime.effectiveContinuation)
            assertEquals(PINNED_ACCENT, previewHex(fixture.host(before)))
            assertEquals(MIGRATED_ACCENT, currentAccent(before))

            val refreshed = fixture.editPin(before, "/work/z", "#D5FF80")
            assertEquals(held, refreshed.runtime.effectiveContinuation)
            assertEquals(Color.decode(PINNED_ACCENT).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertEquals(MIGRATED_ACCENT, currentAccent(refreshed))

            val sourceContext = StudioOverrideContext(project = null, isLicensed = { true })
            val host = fixture.host(refreshed, overrideContext = sourceContext)
            val selected = AYU_ACCENT_PRESETS.first().hex
            assertEquals(PINNED_ACCENT, previewHex(host))
            val source = host.button("View color source").accessibleContext
            assertEquals("Retained accent · $PINNED_ACCENT", source.accessibleDescription)
            host.clickSwatch(selected)
            assertEquals(selected, previewHex(host))
            assertEquals("Global palette · $selected", source.accessibleDescription)
            fixture.afterEffects = { error("Accent publication failed") }
            assertEquals(ApplySettlement.NotAccepted, host.applyDraft().settlement)
            assertEquals(held, fixture.stored().runtime.effectiveContinuation)
            assertEquals(Color.decode(PINNED_ACCENT).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)

            fixture.afterEffects = {}
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertNull(requireNotNull(accepted.runtime.effectiveContinuation).accent)
            assertEquals(selected, currentAccent(accepted))
            assertEquals(selected, previewHex(host))
            assertEquals(Color.decode(selected).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertEquals(accepted, fixture.reopen())
        }

    fun chooseSavedSwatch() =
        exercise { fixture, _ ->
            val before = fixture.closePinnedProject(rotatedColor = "#5CCFE6")
            val host = fixture.host(before)
            val rotation = requireNotNull(before.runtime.rotation)
            assertEquals(PINNED_ACCENT, previewHex(host))
            assertEquals(MIGRATED_ACCENT, currentAccent(before))
            assertEquals("#5CCFE6", rotation.output?.hex)

            host.clickSwatch(MIGRATED_ACCENT)
            assertEquals(MIGRATED_ACCENT, previewHex(host))
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document

            assertNull(requireNotNull(accepted.runtime.effectiveContinuation).accent)
            assertEquals(rotation.copy(output = null), accepted.runtime.rotation)
            assertEquals(MIGRATED_ACCENT, currentAccent(accepted))
            assertEquals(Color.decode(MIGRATED_ACCENT).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertEquals(accepted, fixture.reopen())
        }

    fun reviewSavedSwatch() =
        exercise { fixture, _ ->
            fixture.conflictPrompt = { _, _ -> null }
            val before = fixture.closePinnedProject()
            val original = fixture.host(before)
            val concurrent = fixture.host(before)
            val coral = AYU_ACCENT_PRESETS.first().hex
            concurrent.clickSwatch(coral)
            val latestDocument = assertIs<ApplySettlement.Accepted>(concurrent.applyDraft().settlement).document
            assertEquals(coral, currentAccent(latestDocument))

            original.clickSwatch(MIGRATED_ACCENT)
            assertEquals(MIGRATED_ACCENT, previewHex(original))
            val reviewed = assertIs<Submission.Review>(original.apply(UUID.randomUUID()))
            with(assertIs<AcceptanceReview.Field>(reviewed.items.single()).conflict) {
                assertEquals(FieldAddress(LegacyFieldKey(LegacyStore.SETTINGS, "mirageAccent")), address)
                assertEquals(FieldValue.Present(RawValue.Text(coral)), latest)
                assertEquals(FieldValue.Present(RawValue.Text(MIGRATED_ACCENT)), mine)
            }
            assertEquals(coral, currentAccent(fixture.stored()))
            assertEquals(Color.decode(coral).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertTrue(original.isModified)
        }

    fun reviewPersistedConflict(keepLatest: Boolean) =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, original ->
            original.use {
                val before = fixture.document
                val latestColor = AYU_ACCENT_PRESETS.first().hex
                val myColor = "#5CCFE6"
                fixture.host(before).use { concurrent ->
                    original.clickSwatch(myColor)
                    concurrent.clickSwatch(latestColor)
                    val latest = assertIs<ApplySettlement.Accepted>(concurrent.applyDraft().settlement).document
                    var confirm = false
                    var opened = false
                    fixture.conflictPrompt = { parent, rows ->
                        opened = true
                        assertEquals(listOf(PersistedConflictRow("Mirage accent", latestColor, myColor)), rows)
                        val dialog = StudioConflictDialog(parent, rows)
                        try {
                            assertEquals(listOf(ConflictChoice.KEEP_LATEST), dialog.choices)
                            if (!keepLatest) {
                                val useMine =
                                    components(dialog.content).filterIsInstance<JRadioButton>().single { button ->
                                        button.text == "Use my change"
                                    }
                                useMine.doClick()
                                assertEquals(listOf(ConflictChoice.USE_MINE), dialog.choices)
                            }
                            dialog.choices.takeIf { confirm }
                        } finally {
                            if (!dialog.isDisposed) dialog.close(DialogWrapper.CANCEL_EXIT_CODE)
                        }
                    }

                    assertIs<Submission.Review>(original.apply(UUID.randomUUID()))
                    assertTrue(opened)
                    assertTrue(original.isModified)
                    with(latest) {
                        assertEquals(currents, fixture.stored().currents)
                        assertEquals(runtime, fixture.stored().runtime)
                    }

                    confirm = true
                    val applied = assertIs<ApplySettlement.Accepted>(original.applyDraft().settlement).document
                    val expected = if (keepLatest) latestColor else myColor
                    assertEquals(expected, currentAccent(applied))
                    assertEquals(Color.decode(expected).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
                    assertEquals(latest.catalog, applied.catalog)
                    assertFalse(original.isModified)
                    assertEquals(applied, fixture.reopen())
                }
            }
        }

    fun reviewMixedConflicts() =
        exercise(
            systemExpanded = true,
            legacyAccent = LegacyAccentOptions(rotationEnabled = false),
        ) { fixture, initial ->
            initial.close()
            val before = fixture.document
            val latestColor = AYU_ACCENT_PRESETS.first().hex
            val myColor = "#5CCFE6"
            fixture.host(before, systemAppearanceAvailable = true).use { original ->
                fixture.host(before, systemAppearanceAvailable = true).use { concurrent ->
                    original.clickSwatch(myColor)
                    original.systemAccentRule().selectedItem = "By profile"
                    concurrent.clickSwatch(latestColor)
                    concurrent.systemAccentRule().selectedItem = "On for all profiles"
                    val latest = assertIs<ApplySettlement.Accepted>(concurrent.applyDraft().settlement).document
                    fixture.conflictPrompt = { parent, rows ->
                        assertEquals(
                            listOf(
                                PersistedConflictRow("Mirage accent", latestColor, myColor),
                                PersistedConflictRow("System accent rule", "On for all profiles", "By profile"),
                            ),
                            rows,
                        )
                        val dialog = StudioConflictDialog(parent, rows)
                        try {
                            val settings = assertIs<JList<*>>(dialog.preferredFocusedComponent)
                            val buttons = components(dialog.content).filterIsInstance<JRadioButton>()
                            val useMine = buttons.single { it.text == "Use my change" }
                            val keepLatest = buttons.single { it.text == "Keep latest" }
                            useMine.doClick()
                            settings.selectedIndex = 1
                            assertTrue(keepLatest.isSelected)
                            settings.selectedIndex = 0
                            assertTrue(useMine.isSelected)
                            dialog.choices
                        } finally {
                            if (!dialog.isDisposed) dialog.close(DialogWrapper.CANCEL_EXIT_CODE)
                        }
                    }
                    val accepted = assertIs<ApplySettlement.Accepted>(original.applyDraft().settlement).document
                    assertEquals(myColor, currentAccent(accepted))
                    with(latest) {
                        assertEquals(shared, accepted.shared)
                        assertEquals(catalog, accepted.catalog)
                    }
                    assertFalse(original.isModified)
                    assertEquals(accepted, fixture.reopen())
                }
            }
        }

    fun reviewCaptureBeforeConflict() =
        exercise(legacyAccent = LegacyAccentOptions(rotationEnabled = false)) { fixture, original ->
            original.use {
                val before = fixture.document
                val profileId = requireNotNull(before.currents.global.source).id
                val profile = before.catalog.single { definition -> definition.id == profileId }
                val latestColor = AYU_ACCENT_PRESETS.first().hex
                val myColor = "#5CCFE6"
                fixture.host(before).use { concurrent ->
                    original.profileAction("Update profile").doClick()
                    original.clickSwatch(myColor)
                    concurrent.clickSwatch(latestColor)
                    val latest = assertIs<ApplySettlement.Accepted>(concurrent.applyDraft().settlement).document
                    val reviewed = mutableListOf<String>()
                    fixture.conflictPrompt = { _, rows ->
                        assertEquals(listOf("snapshot"), reviewed)
                        assertEquals(listOf(PersistedConflictRow("Mirage accent", latestColor, myColor)), rows)
                        reviewed.add("setting")
                        listOf(ConflictChoice.USE_MINE)
                    }
                    val previous =
                        TestDialogManager.setTestDialog { message ->
                            assertTrue(profile.name in message)
                            reviewed.add("snapshot")
                            0
                        }
                    val accepted =
                        try {
                            assertIs<ApplySettlement.Accepted>(original.applyDraft().settlement).document
                        } finally {
                            TestDialogManager.setTestDialog(previous)
                        }
                    assertEquals(listOf("snapshot", "setting"), reviewed)
                    assertEquals(myColor, currentAccent(accepted))
                    val updated = accepted.catalog.single { definition -> definition.id == profile.id }
                    assertEquals(myColor, StudioAccentEditing.sample(updated.appearance, AyuVariant.MIRAGE).value)
                    assertEquals(latest.catalog.map(ProfileDefinition::id), accepted.catalog.map(ProfileDefinition::id))
                    assertFalse(original.isModified)
                }
            }
        }

    fun previewRetainedPin() =
        exercise { fixture, _ ->
            val before = fixture.closePinnedProject()
            val context = StudioOverrideContext(project = null, isLicensed = { true })
            fixture.host(before, overrideContext = context).use { host ->
                val source = host.button("View color source")
                source.doClick()
                host.visiblePinTable().selectKey("/work/z")
                host.pinAction("Remove")
                assertEquals(PINNED_ACCENT, previewHex(host))
                assertEquals("Retained accent · $PINNED_ACCENT", source.accessibleContext.accessibleDescription)

                host.visiblePinTable().selectKey("/work/a")
                host.pinAction("Remove")
                assertEquals("Global palette · $MIGRATED_ACCENT", source.accessibleContext.accessibleDescription)
                assertEquals(MIGRATED_ACCENT, previewHex(host))
                host.button("Current").doClick()
                assertEquals(PINNED_ACCENT, previewHex(host))
                host.cancel()
                assertEquals("Retained accent · $PINNED_ACCENT", source.accessibleContext.accessibleDescription)
                assertEquals(PINNED_ACCENT, previewHex(host))
                assertEquals(before, fixture.stored())
            }
        }

    fun replaceRetainedPin() =
        exercise { fixture, _ ->
            val before = fixture.closePinnedProject()
            val accepted = fixture.editPin(before, "/work/a", "#D5FF80")
            val held = requireNotNull(before.runtime.effectiveContinuation)
            assertEquals(held.copy(accent = null), accepted.runtime.effectiveContinuation)
            assertEquals(MIGRATED_ACCENT, currentAccent(accepted))
            assertEquals(Color.decode(MIGRATED_ACCENT).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
        }

    fun replaceRetainedExternalAccent() =
        exercise { fixture, _ ->
            val before = fixture.closePinnedProject(variant = null)
            val accepted =
                fixture.applyGlobal(before) { work ->
                    val edit = StudioPluginsEdit.Accent(AccentHex.unsafeOf("#73D0FF"))
                    val fields = StudioPluginsEditing.edits(before.shared.plugins, edit)
                    work.copy(shared = StudioList(fields))
                }
            assertNull(requireNotNull(accepted.runtime.effectiveContinuation).accent)
        }

    fun replaceOnSystemPolicyChange() =
        exercise { fixture, _ ->
            val before = fixture.closePinnedProject()
            assertEquals(SystemAccentPolicy.FORCE_OFF, before.shared.systemAccentPolicy)
            val masked =
                fixture.applyGlobal(before) { work ->
                    val address = FieldAddress(LegacyFieldKey(LegacyStore.SETTINGS, "followSystemAccent"))
                    val value = FieldValue.Present(RawValue.BooleanValue(true))
                    val draft = StudioDraftPolicy.edit(work.drafts.single(), address, value)
                    work.copy(drafts = StudioList(listOf(draft)))
                }
            assertEquals(before.runtime.effectiveContinuation, masked.runtime.effectiveContinuation)
            assertEquals(Color.decode(PINNED_ACCENT).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)

            val policy = SharedIntent.SystemPolicy(masked.shared.systemAccentPolicy, SystemAccentPolicy.BY_PROFILE)
            val accepted =
                fixture.applyGlobal(masked, observeRotation = true) { work ->
                    work.copy(shared = StudioList(listOf(policy)))
                }
            assertNull(requireNotNull(accepted.runtime.effectiveContinuation).accent)
            assertEquals(SystemAccentPolicy.BY_PROFILE, accepted.shared.systemAccentPolicy)
            assertEquals(MIGRATED_ACCENT, currentAccent(accepted))
        }

    fun applyRotationToSwing() =
        exercise { fixture, _ ->
            val initial = fixture.document
            fixture.afterEffects = {
                assertNotEquals(fixture.originalUnderline.rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            }
            val accepted = fixture.applyRotationInterval()
            val checkpoint = requireNotNull(accepted.runtime.rotation)
            val nextColor =
                with(checkpoint) {
                    val color = requireNotNull(output)
                    assertEquals(Color.decode(color.hex).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
                    assertEquals(currentAccent(initial), currentAccent(accepted))
                    assertEquals(accepted, fixture.stored())
                    nextPresetHex(sequenceCursorRaw).second
                }
            val stepped = fixture.runScheduledRotation(accepted)
            with(requireNotNull(stepped.runtime.rotation)) {
                assertEquals(checkpoint.successfulStepSerial + 1, successfulStepSerial)
                assertEquals(nextColor, output?.hex)
            }
            assertEquals(Color.decode(nextColor).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertEquals(currentAccent(initial), currentAccent(stepped))
            val context = StudioOverrideContext(project = null, isLicensed = { true })
            fixture.host(stepped, overrideContext = context).use { host ->
                assertTrue(host.hasVisibleText("Global palette · $MIGRATED_ACCENT"))
            }
        }

    fun applyWithoutAccentWrites() =
        exercise { fixture, host ->
            fixture.uiPolicy =
                accentUiPolicy(
                    external = true,
                    overrideEnabled = false,
                    chromeAllowed = false,
                    tabMode = GlowTabMode.MINIMAL,
                )
            var observations = 0
            fixture.observeProcess = {
                observations++
                Result.failure(UnsupportedOperationException("Process evidence is unavailable"))
            }
            val nextColor = AYU_ACCENT_PRESETS.first().hex
            host.clickSwatch(nextColor)
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(nextColor, currentAccent(accepted))
            assertEquals(accepted, fixture.stored())
            assertEquals(0, observations)
            assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))
        }

    fun applyFocusedAccentToSwing() =
        exercise { fixture, _ ->
            val chosen = AYU_ACCENT_PRESETS.first().hex
            with(fixture.saveProjectAppearance(chosen)) {
                val accepted = fixture.focus(currents.projects.single().key)

                assertEquals(Color.decode(chosen).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
                assertEquals(currents, accepted.currents)
                assertEquals(runtime, accepted.runtime)
                assertEquals(accepted, fixture.stored())
            }
        }

    fun checkFactoryCaption() =
        exercise { fixture, host ->
            fun StudioSettingsHost.selectFactory(): JLabel {
                profilePicker().selectedIndex = 1
                val labels = components(panel).filterIsInstance<JLabel>()
                return labels.single { it.text.orEmpty().startsWith("Factory profile") }
            }

            val caption = host.selectFactory()
            assertEquals("Factory profile · editable draft", caption.text)
            val restored = fixture.reopen()
            assertIs<Submission.StoreUnavailable>(host.apply(UUID.randomUUID()))
            assertEquals("Factory profile", caption.text)
            fixture.host(restored).use { assertEquals("Factory profile · editable draft", it.selectFactory().text) }
        }

    fun previewApplyAndReopen() =
        exercise { fixture, host ->
            val initial = fixture.document
            val picker = host.profilePicker()
            host.assertPreviewAccent(MIGRATED_ACCENT)
            picker.selectedIndex = 1
            assertNotEquals(MIGRATED_ACCENT, previewHex(host))
            assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))
            assertEquals(initial, fixture.stored())

            host.cancel()
            host.assertPreviewAccent(MIGRATED_ACCENT)
            assertFalse(host.isModified)
            assertEquals(initial, fixture.stored())

            val chosen = AYU_ACCENT_PRESETS.first().hex
            host.clickSwatch("#5CCFE6")
            host.assertPreviewAccent("#5CCFE6")
            host.clickSwatch(chosen)
            host.assertPreviewAccent(chosen)
            val previewButtons = components(host.panel).filterIsInstance<JToggleButton>().associateBy { it.text }
            previewButtons.getValue("Current").doClick()
            host.assertPreviewAccent(MIGRATED_ACCENT)
            previewButtons.getValue("Draft").doClick()
            host.assertPreviewAccent(chosen)
            assertTrue(host.isModified)
            assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))
            assertEquals(initial, fixture.stored())

            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertFalse(host.isModified)
            assertEquals(chosen, currentAccent(accepted))
            assertEquals(Color.decode(chosen).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            assertEquals(initial.currents.global.appearance.glow, accepted.currents.global.appearance.glow)
            assertEquals(initial.shared, accepted.shared)
            val rotation = requireNotNull(initial.runtime.rotation)
            val owner = RuntimeOwner(StudioTarget.Global, accepted.currents.global.revision)
            assertEquals(rotation.copy(owner = owner), accepted.runtime.rotation)
            val reopened = fixture.host(fixture.reopen())
            reopened.assertPreviewAccent(chosen)
            assertContentEquals(fixture.legacy, fixture.readLegacy())
        }

    private fun StudioSettingsHost.assertPreviewAccent(expected: String) {
        assertEquals(expected, previewHex(this))
        val stripe = components(panel).filterIsInstance<AccentStripe>().single()
        assertTrue(shows(stripe))
        assertEquals(Color.decode(expected).rgb, paintedPixels(stripe, 402).first(), "Header stripe for $expected")
    }

    fun restoreOwnedValues() =
        exercise { fixture, host ->
            val foreign = Color(0x825741)
            fixture.afterEffects = {
                UIManager.put(AccentUiKeys.TAB_BACKGROUND, foreign)
                error("The runtime projection failed")
            }
            host.clickSwatch(AYU_ACCENT_PRESETS.first().hex)
            assertEquals(ApplySettlement.NotAccepted, host.applyDraft().settlement)
            assertSame(expected = fixture.originalUnderline, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))
            assertSame(expected = foreign, actual = UIManager.get(AccentUiKeys.TAB_BACKGROUND))
            assertEquals(MIGRATED_ACCENT, currentAccent(fixture.stored()))
            assertTrue(host.isModified)
            host.cancel()
            assertEquals(MIGRATED_ACCENT, previewHex(host))
            assertFalse(host.isModified)
        }

    fun rejectStalePreparation() =
        exercise { fixture, host ->
            val foreign = Color(0x967856)
            fixture.afterCapture = { UIManager.put(AccentUiKeys.TAB_UNDERLINE, foreign) }
            host.clickSwatch(AYU_ACCENT_PRESETS.first().hex)
            assertEquals(ApplySettlement.NotAccepted, host.applyDraft().settlement)
            assertSame(expected = foreign, actual = UIManager.get(AccentUiKeys.TAB_UNDERLINE))
            assertEquals(MIGRATED_ACCENT, currentAccent(fixture.stored()))
        }

    fun finishCancelledRetirement() =
        exercise { fixture, host ->
            val chosen = AYU_ACCENT_PRESETS.first().hex
            fixture.afterEffects = { error("The runtime projection failed") }
            host.clickSwatch(chosen)
            assertEquals(ApplySettlement.NotAccepted, host.applyDraft().settlement)
            val pending = fixture.stored().sessions.single()
            assertEquals(SessionAvailability.LIVE, pending.availability)

            coroutineScope {
                val cancelCaller = launch(start = CoroutineStart.LAZY) { host.cancel() }
                fixture.afterRetirement = { cancelCaller.cancel() }
                cancelCaller.start()
                cancelCaller.join()
                assertTrue(cancelCaller.isCancelled)
            }

            val retired = fixture.stored().sessions.single()
            assertEquals(SessionAvailability.RETIRED, retired.availability)
            assertEquals(MIGRATED_ACCENT, previewHex(host))
            assertFalse(host.isModified)

            fixture.afterEffects = {}
            host.clickSwatch(chosen)
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(chosen, currentAccent(accepted))
        }

    fun nativeDialogApplyAndCancel() =
        exercise { fixture, host ->
            val settings = StudioNativeSettings(createHost = { host })
            verifyDialogLifecycle(fixture, host, settings) { action -> action() }
        }

    fun keepSettingsProject(key: StudioProjectKey = StudioProjectKey("/workspace/settings")) =
        exercise { fixture, _ ->
            val target = StudioTarget.Project(key)
            val openingAccent = AYU_ACCENT_PRESETS.first().hex
            val document = fixture.saveProjectAppearance(openingAccent, target.key)
            fixture.observedTarget = target
            fixture.host(document).use { settings ->
                assertEquals(openingAccent, previewHex(settings))
                val chosen = AYU_ACCENT_PRESETS[1].hex
                settings.clickSwatch(chosen)
                settings.schemeSyncButton().doClick()
                fixture.observedTargetPresence = TargetPresence.INACTIVE
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.ACTIVATE_TARGET),
                    settings.apply(UUID.randomUUID()),
                )
                with(fixture.stored()) {
                    assertEquals(document.currents, currents)
                    assertEquals(document.shared, shared)
                }
                assertEquals(chosen, previewHex(settings))

                fixture.observedTargetPresence = TargetPresence.ACTIVE
                val accepted = assertIs<ApplySettlement.Accepted>(settings.applyDraft().settlement).document
                assertEquals(chosen, currentAccent(accepted, target))
                assertEquals(document.currents.global, accepted.currents.global)

                val visibleAccent = UIManager.get(AccentUiKeys.TAB_UNDERLINE)
                fixture.observedTargetPresence = TargetPresence.INACTIVE
                settings.clickSwatch(openingAccent)
                val projectOnly = assertIs<ApplySettlement.Accepted>(settings.applyDraft().settlement).document
                assertEquals(openingAccent, currentAccent(projectOnly, target))
                assertEquals(accepted.currents.global, projectOnly.currents.global)
                assertEquals(accepted.shared, projectOnly.shared)
                assertSame(visibleAccent, UIManager.get(AccentUiKeys.TAB_UNDERLINE))

                fixture.observedTargetPresence = TargetPresence.ACTIVE
                settings.clickSwatch(chosen)
                fixture.observedTargetGeneration++
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                    settings.apply(UUID.randomUUID()),
                )
                with(fixture.stored()) {
                    assertEquals(projectOnly.currents, currents)
                    assertEquals(projectOnly.shared, shared)
                }
                assertEquals(chosen, previewHex(settings))
                assertTrue(settings.isModified)
            }
        }

    fun settingsDialogLifecycle() =
        exercise { fixture, host ->
            var created = 0
            val settings =
                StudioNativeSettings(
                    createHost = { host.also { created++ } },
                    modal = TestModal(),
                )
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { caller ->
                verifyDialogLifecycle(fixture, host, settings) { action -> withContext(caller) { action() } }
            }
            assertEquals(1, created)
        }

    fun settingsDialogCancellation() =
        exercise { fixture, host ->
            val modal = TestModal()
            val notifications = SettingsNotifications()
            val settings =
                StudioNativeSettings(
                    createHost = { host },
                    modal = modal,
                )
            try {
                settings.createComponent()
                settings.reset()
                val initial = fixture.stored()
                val chosen = AYU_ACCENT_PRESETS.first().hex
                host.clickSwatch(chosen)
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { caller ->
                    modal.beforeAction = { cancellation ->
                        assertIs<TaskCancellation.Cancellable>(cancellation)
                        throw ProcessCanceledException()
                    }
                    val early = assertFailsWith<ConfigurationException> { withContext(caller) { settings.apply() } }
                    assertEquals("Apply was canceled. Your draft remains available.", early.messageHtml.toString())
                    assertEquals(initial, fixture.stored())
                    assertEquals(chosen, previewHex(host))
                    assertTrue(settings.isModified())

                    modal.beforeAction = {}
                    modal.afterAction = { throw ProcessCanceledException() }
                    withContext(caller) { settings.apply() }
                    val accepted = fixture.stored()
                    assertEquals(chosen, currentAccent(accepted))
                    assertFalse(settings.isModified())

                    val operation = UUID.randomUUID()
                    val execution = ApplyExecution(ApplySettlement.Accepted(accepted), failure = null)
                    val receipt = Submission.Retained(operation, execution)
                    assertSame(receipt, receipt.forCancelledModal(operation, hasPendingEdits = true))
                    val nextOperation = UUID.randomUUID()
                    assertSame(receipt, receipt.forCancelledModal(nextOperation, hasPendingEdits = false))
                    assertNull(receipt.forCancelledModal(nextOperation, hasPendingEdits = true))
                    val unsettled = ApplySettlement.AcceptedCleanupPending(accepted, SettlementProblem.Unconfirmed)
                    val pending = receipt.copy(execution = execution.copy(settlement = unsettled))
                    assertSame(pending, pending.forCancelledModal(nextOperation, hasPendingEdits = true))

                    modal.afterAction = {}
                    host.clickSwatch(AYU_ACCENT_PRESETS[1].hex)
                    fixture.afterEffects = { error("The runtime projection failed") }
                    assertFailsWith<ConfigurationException> { withContext(caller) { settings.apply() } }
                    fixture.failRetirementReadback()
                    modal.beforeAction = { assertIs<TaskCancellation.NonCancellable>(it) }
                    withContext(caller) { settings.cancel() }
                    notifications.verifyPublished(
                        "Could not discard the saved draft. Reopen Settings to review recovered work." to
                            NotificationType.WARNING,
                    )
                    assertEquals(chosen, previewHex(host))
                }
            } finally {
                settings.disposeUIResources()
                notifications.close()
            }
        }

    fun settingsDialogLimitations() =
        exercise { fixture, host ->
            SettingsNotifications().use { notifications ->
                val settings = StudioNativeSettings(createHost = { host }, modal = TestModal())
                try {
                    settings.createComponent()
                    settings.reset()
                    val tabs = components(host.panel).filterIsInstance<JTabbedPane>().single()
                    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { caller ->
                        withContext(caller) { settings.apply() }
                        notifications.verifyPublished()

                        val glow = EffectLimitation(EffectOwner.GLOW, LimitationReason.EXTERNAL_THEME)
                        fixture.settingsLimitations = StudioList(listOf(glow))
                        tabs.selectedIndex = StudioSettingsSection.GLOW.ordinal
                        host.button("Enable glow").doClick()
                        withContext(caller) { settings.apply() }
                        val accepted =
                            fixture
                                .stored()
                                .currents.global.appearance
                        assertTrue(StudioGlowProjection.settings(accepted).enabled)
                        assertFalse(settings.isModified())

                        val accent = EffectLimitation(EffectOwner.ACCENT, LimitationReason.UNSUPPORTED_PLATFORM)
                        fixture.settingsLimitations = StudioList(listOf(accent))
                        tabs.selectedIndex = StudioSettingsSection.ACCENT.ordinal
                        val chosen = AYU_ACCENT_PRESETS.first().hex
                        host.clickSwatch(chosen)
                        withContext(caller) { settings.apply() }
                        assertEquals(chosen, currentAccent(fixture.stored()))
                        assertFalse(settings.isModified())
                    }
                    notifications.verifyPublished(
                        "Applied · Glow unavailable on this theme" to NotificationType.INFORMATION,
                        "Applied · some effects unavailable" to NotificationType.INFORMATION,
                    )
                } finally {
                    settings.disposeUIResources()
                }
            }
        }

    private class SettingsNotifications : AutoCloseable {
        private val messages = mutableListOf<Pair<String, NotificationType>>()
        private val notification = mockk<Notification>(relaxed = true)

        init {
            val group = mockk<NotificationGroup>()
            val manager = mockk<NotificationGroupManager>()
            every { group.createNotification(any<String>(), any<NotificationType>()) } answers {
                messages += firstArg<String>() to secondArg<NotificationType>()
                notification
            }
            every { manager.getNotificationGroup("Ayu Islands") } returns group
            mockkStatic(NotificationGroupManager::class)
            every { NotificationGroupManager.getInstance() } returns manager
        }

        fun verifyPublished(vararg expected: Pair<String, NotificationType>) {
            assertEquals(expected.toList(), messages)
            verify(exactly = expected.size) { notification.notify(null) }
        }

        override fun close() = unmockkStatic(NotificationGroupManager::class)
    }

    private class TestModal : StudioSettingsModal {
        var beforeAction: (TaskCancellation) -> Unit = {}
        var afterAction: () -> Unit = {}

        override fun <T> run(
            panel: JComponent,
            title: String,
            cancellation: TaskCancellation,
            action: suspend () -> T,
        ): T {
            beforeAction(cancellation)
            return runBlocking(edt) { action() }.also { afterAction() }
        }
    }

    private suspend fun verifyDialogLifecycle(
        fixture: Fixture,
        host: StudioSettingsHost,
        settings: StudioNativeSettings,
        invoke: suspend (() -> Unit) -> Unit,
    ) {
        try {
            assertFalse(settings.isModified())
            val panel = settings.createComponent()
            assertSame(host.panel, panel)
            assertSame(panel, settings.createComponent())
            settings.reset()
            assertFalse(settings.isModified())
            val before = fixture.stored()
            val chosen = AYU_ACCENT_PRESETS.first().hex
            host.clickSwatch(chosen)
            assertEquals(chosen, previewHex(host))
            assertEquals(before, fixture.stored())

            fixture.afterEffects = { throw ProcessCanceledException() }
            val cancelled = assertFailsWith<ConfigurationException> { invoke(settings::apply) }
            assertEquals(
                "Changes could not be applied. Your draft remains available.",
                cancelled.messageHtml.toString(),
            )
            assertEquals(before.currents, fixture.stored().currents)
            assertEquals(chosen, previewHex(host))
            assertTrue(settings.isModified())

            fixture.afterEffects = {}
            fixture.afterRelease = { error("The native lease could not be released") }
            val failure = assertFailsWith<ConfigurationException> { invoke(settings::apply) }
            assertEquals("Applied; cleanup needs attention", failure.messageHtml.toString())
            assertTrue(settings.isModified())
            invoke(settings::cancel)
            assertTrue(settings.isModified())
            assertEquals(chosen, previewHex(host))

            fixture.afterRelease = {}
            invoke(settings::apply)
            val accepted = fixture.stored()
            assertEquals(chosen, currentAccent(accepted))
            assertFalse(settings.isModified())

            host.clickSwatch(AYU_ACCENT_PRESETS[1].hex)
            assertTrue(settings.isModified())
            invoke(settings::cancel)
            assertFalse(settings.isModified())
            assertEquals(chosen, previewHex(host))

            host.clickSwatch(AYU_ACCENT_PRESETS[1].hex)
            invoke(settings::reset)
            assertFalse(settings.isModified())
            assertEquals(accepted.currents, fixture.stored().currents)
        } finally {
            settings.disposeUIResources()
        }
    }

    fun resumeAcceptedCleanup() =
        exercise { fixture, host ->
            val chosen = AYU_ACCENT_PRESETS.first().hex
            fixture.afterRelease = { error("The native lease could not be released") }
            host.clickSwatch(chosen)
            val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(host.applyDraft().settlement)
            assertEquals(chosen, previewHex(host))
            assertTrue(host.isModified)
            val status = components(host.panel).filterIsInstance<JLabel>()
            assertTrue(status.any { it.text == "Applied; cleanup needs attention" })

            coroutineScope {
                val section = QuickSwitcherProfilesSection(fixture.openProfilePopup(), this) {}
                assertEquals("Previous change needs attention", activateAndReadStatus(section))
                val buttons = components(section.component).filterIsInstance<JButton>()
                assertTrue(buttons.single { it.text == "Activate" }.isEnabled)
                assertEquals(chosen, previewHex(host))
                assertEquals(Color.decode(chosen).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            }

            assertIs<DraftWriteResult.Saved>(host.cancel())
            assertTrue(host.isModified)
            assertEquals(Color.decode(chosen).rgb, UIManager.getColor(AccentUiKeys.TAB_UNDERLINE).rgb)
            fixture.afterRelease = {}
            val settled = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement)
            assertEquals(pending.document, settled.document)
            assertFalse(host.isModified)
            assertEquals(chosen, previewHex(host))
            assertEquals(pending.document, fixture.stored())
        }

    fun quarantineUnconfirmedRetirement() =
        exercise { fixture, host ->
            fixture.afterEffects = { error("The runtime projection failed") }
            host.clickSwatch(AYU_ACCENT_PRESETS.first().hex)
            assertEquals(ApplySettlement.NotAccepted, host.applyDraft().settlement)
            val abandoned = fixture.stored().sessions.single()

            fixture.failRetirementReadback()
            assertEquals(DraftWriteResult.Failed("save-unconfirmed"), host.cancel())
            assertEquals(MIGRATED_ACCENT, previewHex(host))
            assertFalse(host.isModified)

            fixture.afterEffects = {}
            val nextColor = AYU_ACCENT_PRESETS[1].hex
            host.clickSwatch(nextColor)
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(nextColor, currentAccent(accepted))
            assertEquals(SessionAvailability.RETIRED, accepted.sessions.single { it.id == abandoned.id }.availability)
        }

    fun applyNewDraftAfterCleanup() =
        exercise { fixture, host ->
            fixture.afterRelease = { error("The native lease could not be released") }
            host.clickSwatch(AYU_ACCENT_PRESETS.first().hex)
            assertIs<ApplySettlement.AcceptedCleanupPending>(host.applyDraft().settlement)

            fixture.afterRelease = {}
            val nextColor = AYU_ACCENT_PRESETS[1].hex
            host.clickSwatch(nextColor)
            assertEquals(nextColor, previewHex(host))
            val accepted = assertIs<ApplySettlement.Accepted>(host.applyDraft().settlement).document
            assertEquals(nextColor, currentAccent(accepted))
            assertEquals(accepted, fixture.stored())
            assertFalse(host.isModified)
        }

    private data class LegacyAccentOptions(
        val rotationEnabled: Boolean = true,
        val color: String = MIGRATED_ACCENT,
    )

    private data class LegacyNavigationOptions(
        val section: StudioSettingsSection? = null,
        val version: String? = null,
    )

    private data class LegacyEffects(
        val chromeIntensity: Int? = null,
        val glowWidth: Int? = null,
    )

    private fun exercise(
        systemExpanded: Boolean? = null,
        legacyEffects: LegacyEffects = LegacyEffects(),
        legacyAccent: LegacyAccentOptions = LegacyAccentOptions(),
        legacyNavigation: LegacyNavigationOptions = LegacyNavigationOptions(),
        action: suspend (Fixture, StudioSettingsHost) -> Unit,
    ) {
        runBlocking {
            val root = createTempDirectory("studio-accent")
            try {
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                    Fixture(
                        root,
                        dispatcher,
                        systemExpanded,
                        legacyEffects,
                        legacyAccent,
                        legacyNavigation,
                    ).use { fixture ->
                        withContext(edt) {
                            val defaults = UIManager.getDefaults()
                            val snapshots = AccentUiKeys.colors.associateWith { readRawUiDefault(defaults, it) }
                            UIManager.put(AccentUiKeys.TAB_UNDERLINE, fixture.originalUnderline)
                            try {
                                action(fixture, fixture.host(fixture.document))
                            } finally {
                                for (key in snapshots.keys) UIManager.put(key, snapshots.getValue(key))
                            }
                        }
                    }
                }
            } finally {
                root.toFile().deleteRecursively()
            }
        }
    }

    private class Fixture(
        private val root: Path,
        private val ioDispatcher: CoroutineDispatcher,
        systemExpanded: Boolean?,
        legacyEffects: LegacyEffects,
        legacyAccent: LegacyAccentOptions,
        legacyNavigation: LegacyNavigationOptions,
    ) : AutoCloseable {
        private val queue = Mutex()
        private val defaultsOwner = UiDefaultsOwnership()
        val themeHost = StudioTestThemeHost()
        private var files = openFiles()
        private var store = StudioAppearanceStore(files)
        private var drafts = StudioDraftStore(store)
        private val options = root.resolve("options")
        private val settings: Path = options.resolve("ayuIslands.xml")
        val originalUnderline: Color = Color.decode(legacyAccent.color.ifEmpty { AyuVariant.MIRAGE.defaultAccent })
        private val disclosureOption =
            systemExpanded?.let { """<option name="systemGroupExpanded" value="$it" />""" }.orEmpty()
        private val glowWidthOption =
            legacyEffects.glowWidth?.let { """<option name="softWidth" value="$it" />""" }.orEmpty()
        private val selectedTabOption =
            legacyNavigation.section
                ?.let { """<option name="settingsSelectedTab" value="${it.ordinal}" />""" }
                .orEmpty()
        private val installedVersionOption =
            legacyNavigation.version?.let { """<option name="lastSeenVersion" value="$it" />""" }.orEmpty()
        private val chromeOptions =
            if (legacyEffects.chromeIntensity != null) {
                """
                <option name="chromeTintingGroupExpanded" value="true" />
                <option name="chromeTintingEnabled" value="false" />
                <option name="chromeStatusBar" value="true" />
                <option name="chromeMainToolbar" value="true" />
                <option name="chromeTintIntensity" value="${legacyEffects.chromeIntensity}" />
                """.trimIndent()
            } else {
                ""
            }
        val legacy =
            """
            <application><component name="AyuIslandsSettings">
                <option name="mirageAccent" value="${legacyAccent.color}" />
                <option name="glowEnabled" value="${legacyEffects.glowWidth != null}" />
                <option name="glowShape" value="WAVEFORM" />
                <option name="accentRotationEnabled" value="${legacyAccent.rotationEnabled}" />
                <option name="accentRotationIntervalHours" value="6" />
                <option name="accentRotationLastSwitchMs" value="1234" />
                $disclosureOption
                $glowWidthOption
                $chromeOptions
                $selectedTabOption
                $installedVersionOption
            </component></application>
            """.trimIndent().encodeToByteArray()
        val document: StudioDocument
        private val rotationAvailability =
            RotationAvailabilityObservation(
                current =
                    RotationAvailability(
                        entitlement = LicenseEntitlement.LICENSED,
                        effectiveFollowSystem = false,
                        variant = AyuVariant.MIRAGE,
                        targetValid = true,
                        recoveryPending = false,
                    ),
                lastConfirmedEntitlement = LicenseEntitlement.LICENSED,
            )
        var afterCapture: () -> Unit = {}
        var afterEffects: () -> Unit = {}
        var afterRetirement: () -> Unit = {}
        var afterRelease: () -> Unit = {}
        var appearanceLicensed = true
        var islandsUi = false
        var beforeObservation: () -> Unit = {}
        var uiPolicy: AccentUiPolicy? = null
        var observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() }
        var observedTarget: StudioTarget = StudioTarget.Global
        var observedTargetGeneration = GENERATION
        var observedTargetPresence = TargetPresence.ACTIVE
        var readDraftTarget: suspend (StudioTarget) -> TargetObservation = { observeTarget() }
        var fontAvailability: FontAvailability? = null
        var enteredProfileName: String? = null
        var hiddenDraftPrompt: HiddenDraftPrompt? = null
        var deferExpansion: (((StudioDisclosureSave) -> Unit) -> Unit)? = null
        var shuffleColor: (AyuVariant) -> AccentHex = { error("Shuffle was not requested") }
        var conflictPrompt: PersistedConflictPrompt? = null

        init {
            Files.createDirectories(options)
            Files.write(settings, legacy)
            Files.writeString(options.resolve("ayuIslandsAccentMappings.xml"), MAPPINGS_XML.trimIndent())
            document = assertIs<StudioBootstrapResult.Ready>(bootstrap(store).load("migration")).document
        }

        var settingsLimitations = StudioList<EffectLimitation>(emptyList())
        private var settingsCoordinator = coordinator()

        private fun observeTarget() =
            TargetObservation(observedTarget, observedTargetGeneration, observedTargetPresence)

        private fun coordinator(
            rotation: RotationAvailabilityObservation? = null,
            limitations: StudioList<EffectLimitation>? = null,
        ): StudioApplyCoordinator =
            StudioApplyCoordinator(
                store,
                queue,
                ioDispatcher,
                flush = { record -> write { drafts.save(record, UUID.randomUUID().toString()) } },
                observe = { request, _ ->
                    beforeObservation()
                    val font =
                        fontAvailability?.let { availability ->
                            val (drafts, selected) = request.session.work
                            val draft = drafts.single { it.id == selected }
                            FontObservation(draft.appearance.font, availability)
                        }
                    ApplyInputs(
                        ApplyContext(
                            AcceptanceObservation(
                                AuthorityStatus.READY,
                                observeTarget(),
                            ),
                            StudioList(emptyList()),
                        ),
                        EffectObservation(
                            GENERATION,
                            font = font,
                            limitations = limitations ?: settingsLimitations,
                            rotationAvailability = rotation,
                        ),
                    )
                },
                leases = settingsLeases(),
            )

        private fun settingsLeases(): StudioApplyLeases {
            val bound =
                StudioApplyLeases(
                    acquire = { (target, document) -> lease(document, target = target) },
                    recover = { _, _ -> error("The open fixture owns its native handles") },
                ).withAccent(
                    nativeDispatcher = edt,
                    observeInput = { (target, document) ->
                        val activeTheme = checkNotNull(themeHost.observe().theme)
                        val variant = checkNotNull(AyuVariant.fromThemeName(activeTheme.name))
                        val input = accentInput(document, target, variant)
                        val policy = uiPolicy
                        StudioAccentObservation(if (policy == null) input else input.copy(policy = policy))
                    },
                    defaultsOwner = defaultsOwner,
                    observeProcess = { observeProcess() },
                ).withSystemAppearance({ edt }, { null }, themeHost, themeHost) { observeProcess() }
            return StudioApplyLeases(
                acquire = { plan ->
                    val attached = bound.acquire(plan)
                    object : StudioApplyLease by attached {
                        override suspend fun capture(owner: EffectOwner) =
                            withContext(edt) {
                                attached.capture(owner).also {
                                    if (owner == EffectOwner.ACCENT) afterCapture()
                                }
                            }
                    }
                },
                recover = bound::recover,
            )
        }

        fun popupAccent(
            document: StudioDocument,
            hex: String,
        ): ApplyRequest {
            val target = StudioTarget.Global
            val id = UUID.randomUUID().toString()
            val session = requireNotNull(StudioSessionRecords.current(document, target, id, DraftId("current")))
            val draft =
                StudioAccentEditing.choose(
                    session.work.drafts.single(),
                    AyuVariant.MIRAGE,
                    AccentHex.unsafeOf(hex),
                )
            val work = session.work.copy(drafts = StudioList(listOf(draft)))
            return ApplyRequest(session.copy(generation = 1, work = work), GENERATION, ApplyOrigin.QUICK_SWITCHER)
        }

        suspend fun submitPopup(request: ApplyRequest): Submission<ApplyExecution> =
            settingsCoordinator.submit(request, UUID.randomUUID())

        fun themeChoice(name: String): StudioThemeChoice =
            StudioThemeChoice(checkNotNull(themeHost.observe().theme).name, name)

        fun openProfilePopup(
            target: TargetObservation = TargetObservation(StudioTarget.Global, GENERATION, TargetPresence.ACTIVE),
            captured: StudioDocument = document,
            readAccent: (StudioDocument) -> AccentResolutionChain? = { null },
        ) = StudioQuickSwitcherSession(captured, target, settingsCoordinator) { accepted, _, _ -> readAccent(accepted) }

        fun openFreeProfilePopup(): StudioQuickSwitcherSession {
            val rotation =
                RotationAvailabilityObservation(
                    rotationAvailability.current.copy(entitlement = LicenseEntitlement.UNLICENSED),
                    LicenseEntitlement.UNLICENSED,
                )
            val limitations =
                StudioList(
                    listOf(EffectOwner.FONT, EffectOwner.GLOW, EffectOwner.VCS)
                        .map { EffectLimitation(it, LimitationReason.PRO_REQUIRED) },
                )
            return StudioQuickSwitcherSession(
                document,
                TargetObservation(StudioTarget.Global, GENERATION, TargetPresence.ACTIVE),
                coordinator(rotation, limitations),
                readAccent = { _, _, _ -> null },
            )
        }

        suspend fun closePinnedProject(
            rotatedColor: String? = null,
            variant: AyuVariant? = AyuVariant.MIRAGE,
        ): StudioDocument {
            val key = StudioProjectKey("/work/a")
            val before = saveProjectAppearance(null, key, rotatedColor)
            val target = StudioTarget.Project(key)
            val current = requireNotNull(StudioTargets.current(before, target))
            val observation =
                StudioLastProjectObservation(
                    TargetObservation(target, 2, TargetPresence.UNAVAILABLE),
                    TargetObservation(StudioTarget.Global, GENERATION, TargetPresence.ACTIVE),
                )
            val source = FieldAddress(pinField(before).key, FieldPart.MapEntry(key.value))
            val accepted =
                StudioAccentContinuation(
                    variant,
                    ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, PINNED_ACCENT),
                    StudioList(listOf(StudioAcceptedInput(source, FieldValue.Present(RawValue.Text(PINNED_ACCENT))))),
                )
            val owner = RuntimeOwner(target, current.revision)
            val close = StudioLastProjectClose(owner, observation, before, accepted)
            val result = coordinator().projects.closeLast(close, UUID.randomUUID(), StudioTargetLifetime(observation))
            return assertIs<Submission.Admitted<StudioDocument>>(result).result
        }

        suspend fun editPin(
            document: StudioDocument,
            key: String,
            color: String,
        ): StudioDocument {
            val before = pinField(document)
            val entries = assertIs<RawValue.OrderedMap>(before.value).entries
            val updated = entries.map { if (it.key == key) it.copy(value = RawValue.Text(color)) else it }
            val desired = before.copy(value = RawValue.OrderedMap(StudioList(updated)))
            val intent = SharedIntent.Field(before, desired)
            return applyGlobal(document) { work -> work.copy(shared = StudioList(listOf(intent))) }
        }

        suspend fun applyGlobal(
            document: StudioDocument,
            observeRotation: Boolean = false,
            change: (SessionWork) -> SessionWork,
        ): StudioDocument {
            val sessionId = UUID.randomUUID().toString()
            val session =
                requireNotNull(
                    StudioSessionRecords.current(document, StudioTarget.Global, sessionId, DraftId("global")),
                )
            val work = change(session.work)
            val request = ApplyRequest(session.copy(generation = 1, work = work), GENERATION)
            val rotation = rotationAvailability.takeIf { observeRotation }
            val result = coordinator(rotation).submit(request, UUID.randomUUID())
            val execution = assertIs<Submission.Admitted<ApplyExecution>>(result).result
            return assertIs<ApplySettlement.Accepted>(execution.settlement).document
        }

        private fun pinField(document: StudioDocument) =
            document.shared.mappings.records
                .single { it.key.name == "projectAccents" }

        suspend fun saveProjectAppearance(
            color: String?,
            key: StudioProjectKey = StudioProjectKey("/workspace/project"),
            rotatedColor: String? = null,
        ): StudioDocument =
            write {
                val draft = journalRecord(document).work.drafts.single()
                val appearance =
                    if (color == null) {
                        draft.appearance
                    } else {
                        StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, AccentHex.unsafeOf(color)).appearance
                    }
                val project =
                    StudioProjectRecord(key, "Project", document.currents.global.copy(appearance = appearance))
                val owner = RuntimeOwner(StudioTarget.Project(key), project.current.revision)
                val rotation =
                    rotatedColor?.let {
                        RotationRuntimeCheckpoint(owner, 2, 1, 1000, RotationOutput(owner, AyuVariant.MIRAGE, it))
                    }
                val candidate =
                    document.copy(
                        header =
                            document.header.copy(
                                revision = document.header.revision + 1,
                                transactionId = "saved-project",
                            ),
                        currents = document.currents.copy(projects = StudioList(listOf(project))),
                        runtime = document.runtime.copy(rotation = rotation),
                    )
                val plan = RecoveryPlan(StudioTarget.Project(key), StudioList(emptyList()))
                val token =
                    assertIs<PrepareResult.Prepared>(
                        store.prepare(document.header.revision, candidate, plan),
                    ).token
                assertIs<CommitResult.Committed>(store.commit(token, candidate.runtime))
                assertEquals(JournalResult.Acknowledged, store.finishAccepted(token))
                candidate
            }

        suspend fun focus(key: StudioProjectKey): StudioDocument {
            val before =
                RotationReadbackContext(
                    TargetObservation(StudioTarget.Global, GENERATION, TargetPresence.ACTIVE),
                    GENERATION,
                    rotationAvailability,
                    GENERATION,
                )
            val incoming = before.copy(target = TargetObservation(StudioTarget.Project(key), 2, TargetPresence.ACTIVE))
            val result = coordinator().submitFocus(before, incoming, UUID.randomUUID()) { incoming }
            val execution = assertIs<Submission.Admitted<ApplyExecution>>(result).result
            return assertIs<ApplySettlement.Accepted>(execution.settlement).document
        }

        suspend fun applyRotationInterval(): StudioDocument {
            val session = journalRecord(document)
            val draft =
                StudioDraftPolicy.edit(
                    session.work.drafts.single(),
                    FieldAddress(LegacyFieldKey(LegacyStore.SETTINGS, "accentRotationIntervalHours")),
                    FieldValue.Present(RawValue.Integer(1)),
                    RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT,
                )
            val work = session.work.copy(drafts = StudioList(listOf(draft)))
            val request = ApplyRequest(session.copy(generation = session.generation + 1, work = work), GENERATION)
            val applied = coordinator(rotationAvailability).submit(request, UUID.randomUUID())
            val result = assertIs<Submission.Admitted<ApplyExecution>>(applied).result
            return assertIs<ApplySettlement.Accepted>(result.settlement).document
        }

        suspend fun runScheduledRotation(accepted: StudioDocument): StudioDocument =
            coroutineScope {
                val checkpoint = requireNotNull(accepted.runtime.rotation)
                val deadline = requireNotNull(checkpoint.schedule).deadlineEpochMillis
                val armed = CompletableDeferred<Unit>()
                val scheduler =
                    object : ScheduledThreadPoolExecutor(1) {
                        override fun schedule(
                            command: Runnable,
                            delay: Long,
                            unit: TimeUnit,
                        ): ScheduledFuture<*> = super.schedule(command, delay, unit).also { armed.complete(Unit) }
                    }
                val context =
                    RotationReadbackContext(
                        target = TargetObservation(StudioTarget.Global, GENERATION, TargetPresence.ACTIVE),
                        capabilityRevision = GENERATION,
                        availability = rotationAvailability,
                        serviceGeneration = GENERATION,
                    )
                val bindings =
                    StudioRotationBindings(
                        scope = this,
                        clock = { ClockSample(deadline, 0) },
                        scheduler = scheduler,
                        readContext = { context },
                        reportFault = { fault -> armed.completeExceptionally(AssertionError(fault)) },
                    )
                val runtime = coordinator().bindRotation(bindings)
                try {
                    runtime.refreshRotation()
                    withTimeout(5.seconds) { armed.await() }
                } finally {
                    runtime.disposeRotation()
                    scheduler.shutdownNow()
                }
                stored()
            }

        private fun lease(
            candidate: StudioDocument,
            target: StudioTarget = StudioTarget.Global,
        ): StudioApplyLease =
            object : StudioApplyLease {
                override suspend fun qualifies(): Boolean = true

                override suspend fun capture(owner: EffectOwner) =
                    withContext(edt) {
                        val appearance = requireNotNull(StudioTargets.current(candidate, target)).appearance
                        if (owner == EffectOwner.GLOW) {
                            assertFalse(StudioGlowProjection.settings(appearance).enabled)
                        }
                        if (owner != EffectOwner.ACCENT) return@withContext null
                        val prepared =
                            StudioAccentUiOperation.capture(
                                selection = StudioAccentUiSelection(accentInput(candidate, target)),
                                observeProcess = { observeProcess().getOrThrow() },
                                transactionId = candidate.header.transactionId,
                                nativeDispatcher = edt,
                                owner = StudioAccentUiOwner(defaultsOwner),
                            )
                        afterCapture()
                        prepared
                    }

                override suspend fun settledRuntime(candidate: StudioDocument) =
                    withContext(edt) {
                        afterEffects()
                        candidate.runtime
                    }

                override suspend fun release(accepted: StudioDocument?) = afterRelease()
            }

        fun host(
            document: StudioDocument,
            systemAppearanceAvailable: Boolean = false,
            observeRotation: Boolean = false,
            overrideContext: StudioOverrideContext? = null,
            fontContext: StudioFontContext = StudioFontContext.availabilityOnly(),
        ): StudioSettingsHost =
            StudioSettingsHost(
                document,
                AyuVariant.MIRAGE,
                observeTarget(),
                if (observeRotation) coordinator(rotationAvailability) else settingsCoordinator,
                StudioSettingsBindings(
                    retireDraft = { id ->
                        write {
                            val result = drafts.finish(id, SessionAvailability.RETIRED, UUID.randomUUID().toString())
                            afterRetirement()
                            result
                        }
                    },
                    rememberExpanded = { disclosure, expanded, completed ->
                        val defer = deferExpansion
                        if (defer == null) {
                            val preferences = StudioUiPreferenceStore(store, queue, ioDispatcher)
                            completed(runBlocking { preferences.setExpanded(disclosure, expanded, UUID.randomUUID()) })
                        } else {
                            defer(completed)
                        }
                    },
                    recordSettingsVisit = { section, seen, completed ->
                        val preferences = StudioUiPreferenceStore(store, queue, ioDispatcher)
                        completed(runBlocking { preferences.recordSettingsVisit(section, seen, UUID.randomUUID()) })
                    },
                    overrides = overrideContext,
                    chromeSupport = { ChromeSupport.Unsupported.NativeMacTitleBar },
                    isAppearanceLicensed = { appearanceLicensed },
                    accentElements =
                        StudioElementContext(
                            isIslandsUi = { islandsUi },
                            blockedElements = { emptyMap() },
                        ),
                    fonts = fontContext,
                    profileNamePrompt = { _, _, _, _ -> enteredProfileName },
                    hiddenDraftPrompt = { parent, rows -> (hiddenDraftPrompt ?: ::askHiddenDraft)(parent, rows) },
                    conflictPrompt = { parent, rows -> (conflictPrompt ?: ::askPersistedConflicts)(parent, rows) },
                    draftRecovery =
                        StudioDraftRecoveryBinding(
                            scope = CoroutineScope(edt),
                            observeTarget = readDraftTarget,
                            restore = { request, attached -> write { drafts.restoreWithReadback(request, attached) } },
                            discard = { request, attached -> write { drafts.discardWithReadback(request, attached) } },
                        ),
                ),
                createAccentSection = { editAccent, revealSystemRule ->
                    StudioAccentSection(
                        editAccent,
                        chooseCustom = { null },
                        shuffleColor = shuffleColor,
                        systemAppearanceAvailable = systemAppearanceAvailable,
                        revealSystemRule = revealSystemRule,
                    )
                },
                version = "3.0",
                openCommunityLink = { error("Community link was not requested") },
            )

        suspend fun readLegacy(): ByteArray = withContext(ioDispatcher) { Files.readAllBytes(settings) }

        suspend fun stored(): StudioDocument =
            withContext(ioDispatcher) { assertIs<StoreLoad.Ready>(store.load()).document }

        suspend fun saveRecoverableDraft(
            color: String,
            id: String = "session",
            baseline: StudioDocument = document,
            target: StudioTarget = StudioTarget.Global,
        ): StudioDocument =
            write {
                val session =
                    assertNotNull(StudioSessionRecords.current(baseline, target, id, DraftId("journal-draft")))
                val draft = session.work.drafts.single()
                val selected = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, AccentHex.unsafeOf(color))
                val saved =
                    session.copy(
                        generation = session.generation + 1,
                        availability = SessionAvailability.RECOVERED,
                        work = session.work.copy(drafts = StudioList(listOf(selected))),
                    )
                assertIs<DraftWriteResult.Saved>(drafts.save(saved, UUID.randomUUID().toString()))
                assertIs<StoreLoad.Ready>(store.load()).document
            }

        suspend fun storedDuringCleanup(): StudioDocument =
            withContext(ioDispatcher) {
                requireNotNull(assertIs<StoreLoad.Recovering>(store.load()).document)
            }

        suspend fun failRetirementReadback() =
            withContext(ioDispatcher) {
                files.arm(
                    IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                    IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                )
            }

        suspend fun failRestoreAcknowledgements() =
            withContext(ioDispatcher) {
                files.arm(
                    IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                    IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                    IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.AFTER),
                )
            }

        suspend fun failNextMetadataCommit() =
            withContext(ioDispatcher) { files.arm(IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.BEFORE)) }

        suspend fun failNextMetadataCleanup() =
            withContext(ioDispatcher) { files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE)) }

        suspend fun reopen(): StudioDocument =
            withContext(ioDispatcher) {
                store.close()
                files = openFiles()
                store = StudioAppearanceStore(files)
                drafts = StudioDraftStore(store)
                settingsCoordinator = coordinator()
                assertIs<StudioBootstrapResult.Ready>(bootstrap(store).load("reopen")).document
            }

        private suspend fun <T> write(action: () -> T): T = queue.withLock { withContext(ioDispatcher) { action() } }

        private fun bootstrap(store: StudioAppearanceStore) = StudioBootstrap(store, options, "/home/ayu")

        private fun openFiles() = FaultingStudioFiles(openStudioFiles(root.resolve("studio")))

        override fun close() = store.close()
    }

    private const val GENERATION = 1L
    private const val MIGRATED_ACCENT = "#FFCD66"
    private const val PINNED_ACCENT = "#F07178"
    private const val MAPPINGS_XML =
        """
        <application><component name="AyuIslandsAccentMappings">
            <option name="projectAccents"><map>
                <entry key="/work/z" value="#5CCFE6" />
                <entry key="/work/a" value="#F07178" />
            </map></option>
        </component></application>
        """

    private fun currentAccent(
        document: StudioDocument,
        target: StudioTarget = StudioTarget.Global,
    ): String {
        val current = assertNotNull(StudioTargets.current(document, target))
        return StudioAccentEditing.sample(current.appearance, AyuVariant.MIRAGE).value
    }

    private fun accentInput(
        document: StudioDocument,
        target: StudioTarget,
        variant: AyuVariant = AyuVariant.MIRAGE,
    ): AccentUiInput {
        val output = document.runtime.rotation?.output
        val current = requireNotNull(StudioTargets.current(document, target))
        val manual = StudioAccentEditing.sample(current.appearance, variant).value
        val retained = StudioAccentContinuationPolicy.retainedColor(document, target, variant)?.value
        return AccentUiInput(
            Color.decode(retained ?: output?.hex ?: manual),
            Color.decode(variant.neutralGray),
            GlowTabMode.MINIMAL,
            Color.WHITE.rgb,
            accentUiPolicy(
                external = false,
                overrideEnabled = false,
                chromeAllowed = false,
                tabMode = GlowTabMode.MINIMAL,
            ),
        )
    }

    private fun components(root: Component): List<Component> =
        listOf(root) + if (root is Container) root.components.flatMap(::components) else emptyList()

    private fun previewHex(host: StudioSettingsHost): String {
        val sample =
            components(host.panel).filterIsInstance<JComponent>().single {
                it.accessibleContext?.accessibleName == "Global accent sample"
            }
        return sample.accessibleContext.accessibleDescription.substringAfterLast(' ')
    }

    private suspend fun StudioSettingsHost.applyDraft(): ApplyExecution {
        val result = apply(UUID.randomUUID())
        val reason = (result as? Submission.Blocked)?.reason?.name
        return assertIs<Submission.Admitted<ApplyExecution>>(result, reason).result
    }

    private fun StudioSettingsHost.clickSwatch(hex: String) {
        components(panel)
            .filterIsInstance<JToggleButton>()
            .single { shows(it) && it.accessibleContext.accessibleName.endsWith("($hex)") }
            .doClick()
    }
}
