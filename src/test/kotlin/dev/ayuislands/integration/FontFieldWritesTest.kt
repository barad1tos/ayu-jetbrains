package dev.ayuislands.integration

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.FontPreferences
import com.intellij.openapi.editor.colors.ModifiableFontPreferences
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.replaceService
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontDetector
import dev.ayuislands.font.FontFamily
import dev.ayuislands.font.FontFieldChange
import dev.ayuislands.font.FontFieldCheckpoint
import dev.ayuislands.font.FontFieldRollback
import dev.ayuislands.font.FontInstallConsent
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontOwnershipPolicy
import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontOwnershipStatus
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontPreset
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSettings
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontStatus
import dev.ayuislands.font.FontSurface
import dev.ayuislands.font.captureFontRemoval
import dev.ayuislands.glow.GlowPreset
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.onboarding.OnboardingAppearance
import dev.ayuislands.onboarding.OnboardingFontActions
import dev.ayuislands.onboarding.clickAmbientPresetCard
import dev.ayuislands.onboarding.clickMapleMonoCard
import dev.ayuislands.onboarding.renderPremiumOnboarding
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.settings.acceptedTestView
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.createStudioPlatformFontContext
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.ConflictChoice
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldOrigin
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.FontAvailability
import dev.ayuislands.studio.model.FontObservation
import dev.ayuislands.studio.model.NativeResolution
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.SourcePresence
import dev.ayuislands.studio.model.StudioApplyCommand
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioOnboardingChoice
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioDraftStore
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.RotationReadbackContext
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.GLOW_MEMBERSHIP_FIELD
import dev.ayuislands.studio.session.OwnerAcceptance
import dev.ayuislands.studio.session.OwnerApply
import dev.ayuislands.studio.session.OwnerRollback
import dev.ayuislands.studio.session.ProjectMetadataPlan
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioDraftPolicy
import dev.ayuislands.studio.session.StudioFontCommand
import dev.ayuislands.studio.session.StudioFontFieldOperation
import dev.ayuislands.studio.session.StudioFontFieldReceipts
import dev.ayuislands.studio.session.StudioFontFieldTarget
import dev.ayuislands.studio.session.StudioFontFields
import dev.ayuislands.studio.session.StudioFontInheritance
import dev.ayuislands.studio.session.StudioFontInheritanceRelease
import dev.ayuislands.studio.session.StudioFontModeChange
import dev.ayuislands.studio.session.StudioFontOwner
import dev.ayuislands.studio.session.StudioFontOwnership
import dev.ayuislands.studio.session.StudioFontProjection
import dev.ayuislands.studio.session.StudioFontRecovery
import dev.ayuislands.studio.session.StudioFontSchemeEnrollment
import dev.ayuislands.studio.session.StudioFontSchemeTarget
import dev.ayuislands.studio.session.StudioGlowEditing
import dev.ayuislands.studio.session.StudioNativeEvidence
import dev.ayuislands.studio.session.StudioOwnerJournal
import dev.ayuislands.studio.session.StudioOwnerOperations
import dev.ayuislands.studio.session.StudioOwnerWork
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.glowMembershipReceiptId
import dev.ayuislands.studio.session.observeStudioFontConflicts
import dev.ayuislands.studio.session.observeStudioProcess
import dev.ayuislands.studio.session.onboardingRequest
import dev.ayuislands.studio.session.planFocusHandoff
import dev.ayuislands.studio.session.planFontRemoval
import dev.ayuislands.studio.session.planProjectOpen
import dev.ayuislands.studio.session.withFont
import dev.ayuislands.studio.session.withGlow
import dev.ayuislands.studio.ui.StudioFontAction
import dev.ayuislands.studio.ui.StudioFontAvailability
import dev.ayuislands.studio.ui.StudioFontOperation
import dev.ayuislands.studio.ui.StudioReviewDialogs
import dev.ayuislands.studio.ui.submitWithReview
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.GraphicsEnvironment
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class FontFieldWritesTest {
    @get:Rule
    val application = ApplicationRule()

    @get:Rule
    val directory = TemporaryFolder()

    private val fontEdt = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()

    @Test
    fun platformApplySetsEditorFontAndKeepsConsole() = verifyPlatformFontApply(shouldCommit = true)

    @Test
    fun platformApplyRefreshesRestoredEditorFont() = verifyPlatformFontApply(shouldCommit = false)

    @Test
    fun platformFontReviewKeepsTheLatestEditorFont() = verifyManagedFontReview(ConflictChoice.KEEP_LATEST)

    @Test
    fun platformFontReviewAppliesTheExplicitEditorChoice() = verifyManagedFontReview(ConflictChoice.USE_MINE)

    @Test
    fun platformFontReviewReopensWhenTheConsoleFontChanges() =
        verifyManagedFontReview(ConflictChoice.USE_MINE, FontSurface.CONSOLE, listOf(23.5f, 24.5f))

    @Test
    fun platformFontReviewCanKeepAnEditedOnboardingFont() = verifyOneShotFontReview(ConflictChoice.KEEP_LATEST)

    @Test
    fun platformFontReviewCanReplaceAnEditedOnboardingFont() = verifyOneShotFontReview(ConflictChoice.USE_MINE)

    @Test
    fun studioApplyRejectsAFontChangeAfterReviewWasAccepted() =
        runBlocking {
            val scheme = studioScheme()
            val first = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = false)
            val managed = assertIs<ApplySettlement.Accepted>(first.settlement).document
            val editor = FontSurface.EDITOR
            withContext(fontEdt) { editor.setManualFontSize(scheme, 23.5f) }
            val request = studioPresetRequest(managed, applyToConsole = false, fontSize = 20f)
            val laterSize = 24.5f
            val result =
                submitStudioPreset(
                    managed,
                    request,
                    observeActive = { scheme },
                    observeSchemes = { FontSchemeCensus(arrayOf(scheme)) },
                    review =
                        NativeFontTestReview(ConflictChoice.USE_MINE) { plan ->
                            assertEquals(ConflictChoice.USE_MINE, plan.native.single().choice)
                            withContext(fontEdt) { editor.setManualFontSize(scheme, laterSize) }
                        },
                )
            assertIs<ApplySettlement.NotAccepted>(result.settlement)
            val failure = assertIs<ApplyFailure.Native>(result.failure)
            assertEquals("The native Font preferences changed after preflight", failure.cause.message)
            withContext(fontEdt) { assertEquals(laterSize, editor.read(scheme).templateSize) }
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val saved = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(managed.currents, saved.currents)
                assertEquals(request.session, saved.sessions.single { it.id == request.session.id })
            }
        }

    @Test
    fun onboardingSelectionRecordsOwnershipWithoutAcceptingTheDraft() =
        verifyOnboardingFont(FontOwnershipStatus.ONE_SHOT)

    @Test
    fun onboardingSelectionUsesTheRecordedAliasAndKeepsTheManagedPresetChoice() =
        verifyOnboardingFont(FontOwnershipStatus.OWNED, family = "Maple Mono NF")

    @Test
    fun onboardingSelectionRestoresTheEditorWhenAcceptanceFails() = verifyOnboardingFont(null)

    @Test
    fun onboardingInstallRecordsTheFontAndAppliesTheAvailableFamily() =
        verifyOnboardingFont(FontOwnershipStatus.ONE_SHOT, install = OnboardingInstall.AVAILABLE)

    @Test
    fun onboardingInstallRecordsTheFontWithoutApplyingUntilItIsAvailable() =
        verifyOnboardingFont(null, install = OnboardingInstall.RESTART_REQUIRED)

    @Test
    fun onboardingPresetRecordsGlowAndFontTogether() = verifyOnboardingPreset(PresetResult.ACCEPTED)

    @Test
    fun onboardingPresetUsesTheAppearanceAcceptedByAnEarlierApply() = verifyOnboardingPreset(PresetResult.QUEUED)

    @Test
    fun cancelledOnboardingScopeCompletesTheCardWithFailure() =
        runBlocking {
            val scope = CoroutineScope(Job().apply { cancel() })
            val completed = mutableListOf<Boolean>()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                val platform = discoveryPlatform(StudioPlatformStorage(io, directory.newFolder().toPath()))
                try {
                    val appearance = platform.onboardingAppearance(null, scope)
                    clickOnboardingPreset(platform.onboardingFontActions(null, scope)) { glow, font, done ->
                        appearance.apply(glow, font) {
                            completed.add(it)
                            done(it)
                        }
                    }
                    withContext(Dispatchers.EDT) { assertEquals(listOf(false), completed) }
                } finally {
                    platform.close()
                }
            }
        }

    @Test
    fun onboardingPresetRestoresTheEditorAndKeepsTheWizardOnRejectedAcceptance() =
        verifyOnboardingPreset(PresetResult.REJECTED)

    @Test
    fun onboardingPresetOffersTheFontCardWhenTheFontIsMissing() = verifyOnboardingPreset(PresetResult.FONT_MISSING)

    @Test
    fun onboardingPresetOffersRestartForAnUnloadedFont() = verifyOnboardingPreset(PresetResult.FONT_RESTART)

    @Test
    fun onboardingPresetOffersReinstallationForMissingFile() = verifyOnboardingPreset(PresetResult.FONT_REINSTALL)

    @Test
    fun onboardingPresetKeepsTheWizardOpenWhenPreflightFails() = verifyOnboardingPreset(PresetResult.PREFLIGHT_FAILED)

    private enum class PresetResult(
        val help: String? = null,
        val accepts: Boolean = false,
    ) {
        ACCEPTED(accepts = true),
        QUEUED(accepts = true),
        REJECTED,
        FONT_MISSING("Install Maple Mono"),
        FONT_RESTART("Restart the IDE"),
        FONT_REINSTALL("Reinstall Maple Mono"),
        PREFLIGHT_FAILED("Review the current appearance"),
    }

    private fun verifyOnboardingPreset(result: PresetResult) =
        withFontCensus { environment ->
            val preset = FontPreset.AMBIENT
            val currentFamily =
                when (result) {
                    PresetResult.FONT_MISSING, PresetResult.FONT_RESTART, PresetResult.FONT_REINSTALL -> "Monospaced"
                    else -> preset.fontFamily
                }
            every { environment.availableFontFamilyNames } returns arrayOf(currentFamily)
            mockkStatic(Notifications.Bus::class)
            every { Notifications.Bus.notify(any<Notification>(), isNull<Project>()) } answers { }
            runBlocking {
                val config = directory.newFolder().toPath()
                val path = config.resolve("ayu-islands/studio")
                val initial = onboardingPresetBaseline(preset, result)
                val draft = studioPresetRequest(initial, applyToConsole = false, fontSize = 18f).session
                val scheme = withContext(Dispatchers.EDT) { scheme().also { it.name = "Onboarding Preset" } }
                val editorBefore = withContext(Dispatchers.EDT) { FontSurface.EDITOR.captureExact(scheme) }
                val services = Disposer.newDisposable()
                try {
                    withContext(Dispatchers.EDT) {
                        ApplicationManager.getApplication().replaceService(
                            EditorColorsManager::class.java,
                            platformFontSchemes(scheme),
                            services,
                        )
                    }
                    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                        withContext(io) {
                            StudioAppearanceStore(openStudioFiles(path)).use { initializeStudioStore(it, initial) }
                        }
                        val priorAdmitted = CompletableDeferred<Unit>()
                        val releasePrior = CompletableDeferred<Unit>()
                        val platform =
                            discoveryPlatform(
                                StudioPlatformStorage(io, config),
                                shouldCommit = result != PresetResult.REJECTED,
                            ) { _, _ ->
                                if (result == PresetResult.QUEUED && priorAdmitted.complete(Unit)) releasePrior.await()
                                check(result != PresetResult.PREFLIGHT_FAILED) { "Appearance observation unavailable" }
                                EffectObservation(capabilityRevision = 1)
                            }
                        try {
                            val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                            assertIs<DraftWriteResult.Saved>(ready.settings.saveDraft(draft))
                            val before = assertNotNull(ready.document)
                            val live =
                                if (result == PresetResult.ACCEPTED) {
                                    ready.coordinator.liveSettings.track(draft)
                                } else {
                                    null
                                }
                            val files =
                                live.use {
                                    withTimeout(10.seconds) {
                                        val click = {
                                            clickOnboardingPreset(
                                                platform.onboardingFontActions(null, this),
                                                platform.onboardingAppearance(null, this),
                                            )
                                        }
                                        if (result == PresetResult.QUEUED) {
                                            clickQueuedPreset(
                                                ready.coordinator,
                                                before,
                                                priorAdmitted,
                                                releasePrior,
                                                click,
                                            )
                                        } else {
                                            click()
                                        }
                                    }
                                }
                            val accepted = assertNotNull(ready.document)
                            assertEquals(listOf(draft), accepted.sessions)
                            assertEquals(initial.catalog, accepted.catalog)
                            if (result.accepts) {
                                assertAcceptedOnboardingPreset(before, accepted, scheme)
                            } else {
                                assertEquals(before, accepted)
                                withContext(Dispatchers.EDT) {
                                    assertEquals(editorBefore, FontSurface.EDITOR.captureExact(scheme))
                                }
                            }
                            verify(exactly = if (result.accepts) 1 else 0) { files.closeFile(any()) }
                        } finally {
                            platform.close()
                        }
                    }
                    result.help?.let { expected ->
                        verify(exactly = 1) {
                            Notifications.Bus.notify(
                                match<Notification> { expected in it.content },
                                isNull<Project>(),
                            )
                        }
                    }
                } finally {
                    withContext(Dispatchers.EDT) { Disposer.dispose(services) }
                    unmockkStatic(Notifications.Bus::class)
                }
            }
        }

    private suspend fun CoroutineScope.clickQueuedPreset(
        coordinator: StudioApplyCoordinator,
        document: StudioDocument,
        priorAdmitted: CompletableDeferred<Unit>,
        releasePrior: CompletableDeferred<Unit>,
        click: () -> FileEditorManager,
    ): FileEditorManager {
        val prior =
            async {
                val operation = UUID.randomUUID()
                val target = TargetObservation(StudioTarget.Global, 0, TargetPresence.ACTIVE)
                val choice = StudioOnboardingChoice.Preset(GlowPreset.NEON, FontPreset.AMBIENT)
                val command = StudioApplyCommand.Onboarding(target, choice)
                val draft = onboardingRequest(document, operation, command)
                val submitted = coordinator.submit(assertNotNull(draft), operation)
                val applied = assertIs<Submission.Admitted<ApplyExecution>>(submitted)
                assertIs<ApplySettlement.Accepted>(applied.result.settlement)
            }
        priorAdmitted.await()
        val files = click()
        withContext(Dispatchers.EDT) { releasePrior.complete(Unit) }
        prior.await()
        return files
    }

    private fun onboardingPresetBaseline(
        preset: FontPreset,
        result: PresetResult,
    ): StudioDocument {
        val base = catalogTestDocument()
        val initial =
            when (result) {
                PresetResult.FONT_RESTART -> recordInstalledFont(base, preset, directory.newFile("installed-font.otf"))
                PresetResult.FONT_REINSTALL -> {
                    val file = directory.root.resolve("missing.otf")
                    recordInstalledFont(base, preset, file)
                }
                else -> base
            }
        val font = FontSettings.fromPreset(preset).copy(fontSize = 24f)
        val request = studioPresetRequest(initial, applyToConsole = true, fontSize = 24f, enabled = false, font = font)
        val work = request.session.work
        val draft =
            StudioDraftPolicy.edit(
                work.drafts.single(),
                FieldAddress(StudioFontFields.customizations, FieldPart.MapEntry(preset.name)),
                FieldValue.Present(RawValue.Text("${font.encode()}|Imported Font")),
            )
        val appearance =
            if (result == PresetResult.QUEUED) {
                StudioGlowEditing.edit(draft, StudioGlowEdit.Preset(GlowPreset.AMBIENT)).appearance
            } else {
                draft.appearance
            }
        val current = initial.currents.global
        val global = current.copy(appearance = appearance)
        return initial.copy(currents = initial.currents.copy(global = global))
    }

    private suspend fun assertAcceptedOnboardingPreset(
        before: StudioDocument,
        after: StudioDocument,
        scheme: EditorColorsScheme,
    ) {
        val preset = FontPreset.AMBIENT
        val old = assertNotNull(StudioLegacyProjection.project(before, StudioTarget.Global)).settings
        val settings = assertNotNull(StudioLegacyProjection.project(after, StudioTarget.Global)).settings
        assertEquals(GlowPreset.AMBIENT.name, settings.glowPreset)
        assertTrue(settings.glowEnabled)
        assertEquals(preset.name, settings.fontPresetName)
        assertTrue(settings.fontPresetEnabled)
        assertEquals(old.fontApplyToConsole, settings.fontApplyToConsole)
        assertEquals(old.fontPresetCustomizations, settings.fontPresetCustomizations)
        val expected = FontFamily(preset.fontFamily, preset.fontSize)
        withContext(Dispatchers.EDT) {
            val editor = FontSurface.EDITOR.read(scheme)
            val console = FontSurface.CONSOLE.read(scheme)
            assertEquals(expected, editor.families.first())
            assertEquals(expected, console.families.first())
        }
    }

    private fun clickOnboardingPreset(
        fonts: OnboardingFontActions,
        appearance: OnboardingAppearance,
    ): FileEditorManager {
        val project = mockk<Project>(relaxed = true)
        val files = mockk<FileEditorManager>(relaxed = true)
        mockkObject(AyuVariant.Companion)
        try {
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE
            every { project.getService(FileEditorManager::class.java) } returns files
            clickAmbientPresetCard(renderPremiumOnboarding(project, fonts, appearance))
        } finally {
            unmockkObject(AyuVariant.Companion)
        }
        return files
    }

    private data class OnboardingFonts(
        val fontBefore: FontSnapshot,
        val ownerBefore: String?,
        val console: FontSnapshot,
    )

    private enum class OnboardingInstall {
        AVAILABLE,
        RESTART_REQUIRED,
    }

    private fun verifyOnboardingFont(
        expectedStatus: FontOwnershipStatus?,
        family: String = FontPreset.AMBIENT.fontFamily,
        install: OnboardingInstall? = null,
    ) {
        withFontCensus { environment ->
            val preset = FontPreset.AMBIENT
            val shouldCommit = expectedStatus != null || install != null
            val availableFamilies =
                if (install == OnboardingInstall.RESTART_REQUIRED) arrayOf("Monospaced") else arrayOf(family)
            every { environment.availableFontFamilyNames } returns availableFamilies
            runBlocking {
                val config = directory.newFolder().toPath()
                val path = config.resolve("ayu-islands/studio")
                val file = directory.newFile("onboarding.otf")
                val base = catalogTestDocument()
                val installed = recordInstalledFont(base, preset, file, family = family)
                val inventory = if (install == null) installed else base
                val registration =
                    install?.let { FontInstaller.Registration(family, listOf(file), it == OnboardingInstall.AVAILABLE) }
                val current = inventory.currents.global
                val managed = expectedStatus == FontOwnershipStatus.OWNED
                val appearance =
                    studioPresetRequest(
                        inventory,
                        applyToConsole = false,
                        fontSize = 19f,
                        enabled = managed,
                        font = FontSettings.fromPreset(FontPreset.WHISPER),
                    ).session.work.drafts.single().appearance
                val initial =
                    inventory.copy(currents = inventory.currents.copy(global = current.copy(appearance = appearance)))
                val draft = studioPresetRequest(initial, applyToConsole = false, fontSize = 18f).session
                val scheme = withContext(Dispatchers.EDT) { scheme().also { it.name = "Onboarding Font" } }
                val (fontBefore, ownerBefore, console) =
                    withContext(Dispatchers.EDT) {
                        OnboardingFonts(
                            FontSurface.EDITOR.captureExact(scheme),
                            scheme.metaProperties.getProperty(FONT_OWNERSHIP_ID_KEY),
                            FontSurface.CONSOLE.captureExact(scheme),
                        )
                    }
                val services = Disposer.newDisposable()
                val legacy =
                    mockk<AyuIslandsSettings> {
                        every { state } returns
                            AyuIslandsState().apply { fontPresetEnabled = !managed }.acceptedTestView()
                    }
                mockkObject(AyuIslandsSettings.Companion)
                mockkStatic(Notifications.Bus::class)
                try {
                    every { AyuIslandsSettings.getInstance() } returns legacy
                    every { Notifications.Bus.notify(any<Notification>(), isNull<Project>()) } answers { }
                    withContext(Dispatchers.EDT) {
                        val manager = ApplicationManager.getApplication()
                        manager.replaceService(EditorColorsManager::class.java, platformFontSchemes(scheme), services)
                    }
                    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                        withContext(io) {
                            StudioAppearanceStore(openStudioFiles(path)).use { initializeStudioStore(it, initial) }
                        }
                        val platform = discoveryPlatform(StudioPlatformStorage(io, config), shouldCommit)
                        val accepted =
                            try {
                                val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                                assertIs<DraftWriteResult.Saved>(ready.settings.saveDraft(draft))
                                val documentBefore = assertNotNull(ready.document)
                                withTimeout(10.seconds) {
                                    coroutineScope {
                                        val actions = platform.onboardingFontActions(null, this)
                                        useOnboardingFont(actions, preset, registration)
                                    }
                                }
                                verify(exactly = 0) { AyuIslandsSettings.getInstance() }
                                assertNotNull(ready.document).also {
                                    if (!shouldCommit) assertEquals(documentBefore, it)
                                }
                            } finally {
                                platform.close()
                            }
                        withContext(Dispatchers.EDT) {
                            assertEquals(console, FontSurface.CONSOLE.captureExact(scheme))
                            if (expectedStatus != null) {
                                val editor = FontSurface.EDITOR.read(scheme)
                                assertEquals(family, editor.families.first().name)
                                val id = UUID.fromString(scheme.metaProperties.getProperty(FONT_OWNERSHIP_ID_KEY))
                                val owner = StudioFontOwner(id, FontSurface.EDITOR)
                                assertEquals(expectedStatus, StudioFontOwnership(accepted.runtime).read(owner)?.status)
                            } else {
                                assertEquals(fontBefore, FontSurface.EDITOR.captureExact(scheme))
                                assertEquals(ownerBefore, scheme.metaProperties.getProperty(FONT_OWNERSHIP_ID_KEY))
                            }
                        }
                        verify(exactly = if (shouldCommit) 0 else 1) {
                            Notifications.Bus.notify(
                                match<Notification> { it.type == NotificationType.WARNING },
                                isNull<Project>(),
                            )
                        }
                        assertEquals(initial.currents, accepted.currents)
                        assertEquals(listOf(draft), accepted.sessions)
                        assertEquals(installed.auxiliary.resources, accepted.auxiliary.resources)
                        withContext(io) {
                            StudioAppearanceStore(openStudioFiles(path)).use { store ->
                                assertEquals(StoreLoad.Ready(accepted), store.load())
                            }
                        }
                    }
                } finally {
                    withContext(Dispatchers.EDT) { Disposer.dispose(services) }
                    unmockkStatic(Notifications.Bus::class)
                    unmockkObject(AyuIslandsSettings.Companion)
                }
            }
        }
    }

    private fun useOnboardingFont(
        actions: OnboardingFontActions,
        preset: FontPreset,
        registration: FontInstaller.Registration?,
    ) {
        assertFalse(actions.isInstalled(FontPreset.WHISPER))
        if (registration == null) {
            assertTrue(actions.isInstalled(preset))
            actions.select(preset)
            return
        }
        assertFalse(actions.isInstalled(preset))
        val entry = FontCatalog.requirePreset(preset)
        val project = mockk<Project>(relaxed = true)
        val consent = mockk<FontInstallConsent.InstallConsent>()
        mockkObject(AyuVariant.Companion, FontInstaller, FontInstallConsent, LicenseChecker)
        try {
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE
            every { LicenseChecker.isLicensedOrGrace() } returns true
            every { FontInstallConsent.confirmInstall(entry, project, compact = false) } returns consent
            every { FontInstaller.installForInventory(entry, consent, null, any(), any()) } answers {
                val record = arg<(FontInstaller.Registration, (Boolean) -> Unit) -> Unit>(3)
                val complete = lastArg<(FontInstaller.InstallResult) -> Unit>()
                record(registration) { saved ->
                    assertTrue(saved)
                    assertTrue(actions.isInstalled(entry.preset))
                    complete(FontInstaller.InstallResult.Success(registration.family))
                }
            }
            val panel = renderPremiumOnboarding(project, actions)
            clickMapleMonoCard(panel)
            verify(exactly = 1) { FontInstallConsent.confirmInstall(entry, project, compact = false) }
            verify(exactly = 1) { FontInstaller.installForInventory(entry, consent, null, any(), any()) }
        } finally {
            unmockkObject(AyuVariant.Companion, FontInstaller, FontInstallConsent, LicenseChecker)
        }
    }

    @Test
    fun firstPlatformOpenRecordsExistingFontsOnlyOnce() =
        verifyPlatformFontDiscovery(
            arrayOf("Victor Mono", "Maple Mono", "Monaspace Xenon", "MONASPACE NEON", "Unrelated font"),
        )

    @Test
    fun unavailableFontCensusPreservesExistingRecords() = verifyPlatformFontDiscovery(null)

    @Test
    fun reopeningPlatformRetriesRejectedFontDiscovery() =
        withFontCensus { environment ->
            runBlocking {
                val config = directory.newFolder().toPath()
                val storePath = config.resolve("ayu-islands/studio")
                val blocked = storePath.resolve("state.previous.xml")
                val initial = catalogTestDocument()
                every { environment.availableFontFamilyNames } answers {
                    if (!Files.exists(blocked)) Files.createDirectory(blocked)
                    arrayOf("Maple Mono")
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    withContext(io) {
                        StudioAppearanceStore(openStudioFiles(storePath)).use { initializeStudioStore(it, initial) }
                    }
                    val platform = discoveryPlatform(StudioPlatformStorage(io, config))
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.open(this))
                        assertEquals(initial, ready.document)
                        withContext(io) { Files.delete(blocked) }
                        every { environment.availableFontFamilyNames } returns arrayOf("Maple Mono")
                        assertEquals(ready, platform.open(this))
                        val document = assertNotNull(ready.document)
                        val view = assertNotNull(StudioLegacyProjection.project(document, StudioTarget.Global))
                        assertTrue(view.settings.installedFontsSeeded)
                        assertEquals(setOf("Maple Mono"), view.settings.installedFonts)
                    } finally {
                        platform.close()
                    }
                }
            }
        }

    private fun verifyPlatformFontDiscovery(census: Array<String>?) =
        withFontCensus { environment ->
            if (census == null) {
                every { environment.availableFontFamilyNames } throws
                    IllegalStateException("Font inventory unavailable")
            } else {
                every { environment.availableFontFamilyNames } returns census
            }
            runBlocking {
                val config = directory.newFolder().toPath()
                val storePath = config.resolve("ayu-islands/studio")
                val existing = directory.newFile("existing-font.otf")
                val installed = recordInstalledFont(catalogTestDocument(), FontPreset.WHISPER, existing)
                val initial = withRemovedAmbientFont(installed)
                val expected = if (census == null) listOf("Victor Mono") else listOf("Victor Mono", "Monaspace Xenon")
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    withContext(io) {
                        StudioAppearanceStore(openStudioFiles(storePath)).use { initializeStudioStore(it, initial) }
                    }
                    repeat(2) { attempt ->
                        val platform = discoveryPlatform(StudioPlatformStorage(io, config))
                        try {
                            val ready = assertIs<StudioApplicationState.Ready>(platform.open(this))
                            val accepted = assertNotNull(ready.document)
                            val view = StudioLegacyProjection.project(accepted, StudioTarget.Global)
                            val settings = assertNotNull(view).settings
                            assertTrue(settings.installedFontsSeeded)
                            assertEquals(expected, settings.installedFonts.toList())
                            assertEquals(mapOf("Victor Mono" to encodeFontFile(existing)), settings.installedFontFiles)
                            assertEquals(setOf("Maple Mono"), settings.explicitlyUninstalledFonts)
                            assertEquals(initial.currents, accepted.currents)
                            if (census != null && attempt == 0) {
                                val after = submitFontDelete(this, ready, directory.root, io, FontPreset.CYBERPUNK)
                                assertEquals(accepted, after)
                            }
                            if (census != null && attempt == 1) {
                                verify(exactly = 1) { environment.availableFontFamilyNames }
                                verifyDiscoveredFontControls(this, ready)
                            }
                        } finally {
                            platform.close()
                        }
                    }
                }
                if (census == null) verify(exactly = 1) { environment.availableFontFamilyNames }
            }
        }

    private suspend fun verifyDiscoveredFontControls(
        scope: CoroutineScope,
        ready: StudioApplicationState.Ready,
    ) {
        val observed = CompletableDeferred<StudioFontAvailability?>()
        val context = createStudioPlatformFontContext(null, ready, scope)
        context.requestAvailability { observed.complete(it) }
        val fonts = assertNotNull(withTimeout(10.seconds) { observed.await() }).curated
        assertTrue(fonts.getValue(FontPreset.WHISPER).canDelete)
        assertFalse(fonts.getValue(FontPreset.CYBERPUNK).canDelete)
    }

    private fun discoveryPlatform(
        storage: StudioPlatformStorage,
        shouldCommit: Boolean = true,
        observeEffects: suspend (ApplyRequest, StudioDocument) -> EffectObservation = { _, _ -> EffectObservation(1) },
    ) = createStudioPlatformApplication(
        storage = storage,
        observeEffects = observeEffects,
        observeEntitlement = { LicenseEntitlement.UNKNOWN },
        applyLeases = platformFontLeases(shouldCommit),
    )

    private fun withRemovedAmbientFont(document: StudioDocument): StudioDocument {
        val resources = document.auxiliary.resources
        val family = FontPreset.AMBIENT.fontAliases.first()
        val guarded =
            StudioList(
                resources.records.map { field ->
                    if (field.key.name != "explicitlyUninstalledFonts") return@map field
                    field.copy(
                        value = RawValue.OrderedSet(StudioList(listOf(family))),
                        origin = FieldOrigin(SourcePresence.VALUE),
                    )
                },
            )
        return document.copy(auxiliary = document.auxiliary.copy(resources = resources.copy(records = guarded)))
    }

    @Test
    fun platformFontResourcesUseAcceptedInventoryWithoutAcceptingTheDraft(): Unit =
        runBlocking {
            val config = directory.newFolder().toPath()
            val studioPath = config.resolve("ayu-islands/studio")
            val existingFile = directory.newFile("existing-font.otf")
            val installedFile = directory.newFile("installed-font.otf")
            val replacement = directory.newFile("replacement-font.otf")
            val existing = FontPreset.WHISPER
            val initial = recordInstalledFont(catalogTestDocument(), existing, existingFile)
            val draft = studioPresetRequest(initial, applyToConsole = false, fontSize = 18f).session
            val installedFamily = FontPreset.AMBIENT.fontAliases.first()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                withContext(io) {
                    StudioAppearanceStore(openStudioFiles(studioPath)).use { initializeStudioStore(it, initial) }
                }
                val platform =
                    createStudioPlatformApplication(
                        storage = StudioPlatformStorage(io, config),
                        observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                        observeEntitlement = { LicenseEntitlement.UNKNOWN },
                        applyLeases = StudioApplyLeases(acquire = { noNativeFontLease }, recover = { _, _ -> null }),
                    ).studio
                val accepted: StudioDocument
                val removed: StudioDocument
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(platform.start())
                    assertIs<DraftWriteResult.Saved>(ready.settings.saveDraft(draft))
                    val installed = recordThroughSettings(this, ready, installedFile, StudioFontOperation.INSTALL)
                    val view = StudioLegacyProjection.project(installed, StudioTarget.Global)
                    val files = assertNotNull(view).settings.installedFontFiles
                    assertEquals(encodeFontFile(installedFile), files[installedFamily])
                    accepted = recordThroughSettings(this, ready, replacement, StudioFontOperation.REINSTALL)
                    removed = deleteThroughSettings(this, ready, replacement, io)
                } finally {
                    platform.close()
                }
                val settings = assertNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global)).settings
                val existingFamily = existing.fontAliases.first()
                assertEquals(listOf(existingFamily, installedFamily), settings.installedFonts.toList())
                assertEquals(encodeFontFile(existingFile), settings.installedFontFiles[existingFamily])
                assertEquals(encodeFontFile(replacement), settings.installedFontFiles[installedFamily])
                assertEquals(initial.currents, accepted.currents)
                assertEquals(listOf(draft), accepted.sessions)
                val remaining = assertNotNull(StudioLegacyProjection.project(removed, StudioTarget.Global)).settings
                assertEquals(setOf(existingFamily), remaining.installedFonts)
                assertEquals(mapOf(existingFamily to encodeFontFile(existingFile)), remaining.installedFontFiles)
                assertTrue(installedFamily in remaining.explicitlyUninstalledFonts)
                assertEquals(accepted.currents, removed.currents)
                assertEquals(accepted.sessions, removed.sessions)
                withContext(io) {
                    StudioAppearanceStore(openStudioFiles(studioPath)).use { store ->
                        assertEquals(StoreLoad.Ready(removed), store.load())
                    }
                }
            }
        }

    private suspend fun deleteThroughSettings(
        scope: CoroutineScope,
        authority: StudioApplicationState.Ready,
        file: File,
        io: CoroutineDispatcher,
        expectFileRemoved: Boolean = true,
    ): StudioDocument {
        val document = submitFontDelete(scope, authority, file.parentFile, io, FontPreset.AMBIENT)
        assertEquals(!expectFileRemoved, file.exists())
        return document
    }

    private suspend fun submitFontDelete(
        scope: CoroutineScope,
        authority: StudioApplicationState.Ready,
        root: File,
        io: CoroutineDispatcher,
        preset: FontPreset,
    ): StudioDocument {
        val entry = FontCatalog.requirePreset(preset)
        val task = CompletableDeferred<Task.Backgroundable>()
        val refreshed = CompletableDeferred<Unit>()
        val legacy = AyuIslandsState()
        mockkStatic(ProgressManager::class)
        mockkObject(FontInstaller, FontInstallConsent, AyuIslandsSettings.Companion)
        try {
            val progress = mockk<ProgressManager>()
            val settings = mockk<AyuIslandsSettings>()
            every { ProgressManager.getInstance() } returns progress
            every { progress.run(any<Task.Backgroundable>()) } answers { task.complete(firstArg()) }
            every { AyuIslandsSettings.getInstance() } returns settings
            every { settings.state } answers { legacy.acceptedTestView() }
            every { FontInstaller.platformFontDir() } returns root
            every { FontInstallConsent.confirmUninstall(entry, null, root.absolutePath) } returns true
            withContext(Dispatchers.EDT) {
                val fonts = createStudioPlatformFontContext(null, authority, scope)
                fonts.handleResource(StudioFontAction.ManageFont(entry.preset, StudioFontOperation.DELETE)) {
                    refreshed.complete(Unit)
                }
            }
            withContext(io) { withTimeout(10.seconds) { task.await() }.run(mockk(relaxed = true)) }
            withTimeout(10.seconds) { refreshed.await() }
            assertTrue(legacy.explicitlyUninstalledFonts.isEmpty())
            return assertNotNull(authority.document)
        } finally {
            unmockkObject(FontInstaller, FontInstallConsent, AyuIslandsSettings.Companion)
            unmockkStatic(ProgressManager::class)
        }
    }

    @Test
    fun deletingInstalledFontRestoresOnlyItsManagedPreferences() = verifyManagedFontDeletion(shouldCommit = true)

    @Test
    fun failedFontDeletionAcceptanceRestoresItsPreviousPreferences() = verifyManagedFontDeletion(shouldCommit = false)

    @Test
    fun committedFontRemovalReportsSuccessWhileJournalCleanupIsPending() =
        verifyManagedFontDeletion(shouldCommit = true, leaveCleanupPending = true)

    @Test
    fun reopeningCommittedFontRemovalKeepsAReplacementFile(): Unit =
        runBlocking {
            val config = directory.newFolder().toPath()
            val path = config.resolve("ayu-islands/studio")
            val removed = directory.newFile("managed-font.otf")
            val replaced = directory.newFile("replaced-font.otf")
            val preset = FontPreset.AMBIENT
            val paths = listOf(removed.absolutePath, replaced.absolutePath)
            val captured = captureFontRemoval(preset.fontAliases.first(), paths)
            val change = StudioNativeChange.FontRemoval(captured)
            val initial = recordInstalledFont(catalogTestDocument(), preset, removed, replaced)
            val operation = UUID.randomUUID()
            val plan = planFontRemoval(initial, change, operation)
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                withContext(io) {
                    StudioAppearanceStore(openStudioFiles(path)).use { store ->
                        initializeStudioStore(store, initial)
                        val recovered = RecoveryPurpose.NativeChange(operation, change)
                        val prepared = assertIs<PrepareResult.Prepared>(store.prepare(plan, recovered))
                        assertIs<CommitResult.Committed>(store.commit(prepared.token, plan.document.runtime))
                    }
                }
                assertTrue(removed.exists())
                replaced.writeText("User-installed replacement")
                mockkObject(FontInstaller)
                try {
                    every { FontInstaller.platformFontDir() } returns directory.root
                    val platform =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                            observeEntitlement = { LicenseEntitlement.UNKNOWN },
                            applyLeases = platformFontLeases(shouldCommit = true),
                        ).studio
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.start())
                        assertEquals(plan.document, ready.document)
                        assertFalse(removed.exists())
                        assertEquals("User-installed replacement", replaced.readText())
                    } finally {
                        platform.close()
                    }
                } finally {
                    unmockkObject(FontInstaller)
                }
            }
        }

    private fun verifyManagedFontDeletion(
        shouldCommit: Boolean,
        leaveCleanupPending: Boolean = false,
    ): Unit =
        runBlocking {
            val config = directory.newFolder().toPath()
            val path = config.resolve("ayu-islands/studio")
            val file = directory.newFile("managed-font.otf")
            val preset = FontPreset.AMBIENT
            val family = preset.fontAliases.first()
            val scheme = studioScheme()
            val editor = StudioFontOwner(SCHEME_ID, FontSurface.EDITOR)
            val console = StudioFontOwner(SCHEME_ID, FontSurface.CONSOLE)
            val (removed, retained) =
                withContext(Dispatchers.EDT) {
                    val editorRecord = captureManagedFont(scheme, editor.surface, family)
                    val consoleRecord = captureManagedFont(scheme, console.surface, "Monospaced")
                    UninstallRecords(editorRecord, consoleRecord.copy(status = FontOwnershipStatus.OWNED))
                }
            val installed = recordInstalledFont(catalogTestDocument(), preset, file)
            val runtime = StudioFontOwnership(installed.runtime).replace(mapOf(editor to removed, console to retained))
            val initial = installed.copy(runtime = runtime)
            val manager = ApplicationManager.getApplication()
            val services = Disposer.newDisposable()
            val notifications = mutableListOf<NotificationType>()
            mockkStatic(Notifications.Bus::class)
            try {
                every { Notifications.Bus.notify(any<Notification>(), isNull<Project>()) } answers {
                    notifications.add(firstArg<Notification>().type)
                }
                withContext(Dispatchers.EDT) {
                    scheme.name = "Studio removable font"
                    manager.replaceService(EditorColorsManager::class.java, platformFontSchemes(scheme), services)
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    withContext(io) {
                        StudioAppearanceStore(openStudioFiles(path)).use { initializeStudioStore(it, initial) }
                    }
                    val platform =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                            observeEntitlement = { LicenseEntitlement.UNKNOWN },
                            applyLeases = platformFontLeases(shouldCommit, leaveCleanupPending),
                        ).studio
                    val accepted =
                        try {
                            val ready = assertIs<StudioApplicationState.Ready>(platform.start())
                            deleteThroughSettings(this, ready, file, io, expectFileRemoved = shouldCommit)
                        } finally {
                            platform.close()
                        }
                    withContext(Dispatchers.EDT) {
                        val expected = if (shouldCommit) removed.baseline else removed.applied
                        assertEquals(expected, editor.surface.captureExact(scheme))
                        assertEquals(retained.applied, console.surface.captureExact(scheme))
                    }
                    val owners = StudioFontOwnership(accepted.runtime)
                    assertEquals(removed.takeUnless { shouldCommit }, owners.read(editor))
                    assertEquals(retained, owners.read(console))
                    assertEquals(initial.currents, accepted.currents)
                    if (shouldCommit) {
                        val inventory = assertNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
                        assertFalse(family in inventory.settings.installedFonts)
                        assertFalse(family in inventory.settings.installedFontFiles)
                        assertTrue(family in inventory.settings.explicitlyUninstalledFonts)
                        assertEquals(listOf(NotificationType.INFORMATION), notifications)
                    } else {
                        assertEquals(initial.auxiliary.resources, accepted.auxiliary.resources)
                        assertEquals(listOf(NotificationType.ERROR), notifications)
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) { Disposer.dispose(services) }
                unmockkStatic(Notifications.Bus::class)
            }
        }

    private data class UninstallRecords(
        val removed: FontOwnershipRecord,
        val retained: FontOwnershipRecord,
    )

    private fun captureManagedFont(
        scheme: EditorColorsScheme,
        surface: FontSurface,
        family: String,
    ): FontOwnershipRecord {
        val before = surface.read(scheme)
        val changed =
            before.copy(
                families = listOf(FontFamily(family, 18f)),
                effectiveFamilies = listOf(family),
            )
        surface.write(scheme, FontSnapshot.Explicit(changed))
        return FontOwnershipRecord(
            FontOwnershipStatus.ONE_SHOT,
            FontSnapshot.Explicit(before),
            surface.captureExact(scheme),
        )
    }

    private suspend fun recordThroughSettings(
        scope: CoroutineScope,
        authority: StudioApplicationState.Ready,
        file: File,
        operation: StudioFontOperation,
    ): StudioDocument {
        val preset = FontPreset.AMBIENT
        val entry = FontCatalog.requirePreset(preset)
        val registration = FontInstaller.Registration(preset.fontAliases.first(), listOf(file), availableInJvm = true)
        val consent = mockk<FontInstallConsent.InstallConsent>()
        val refreshed = CompletableDeferred<Unit>()
        mockkObject(FontDetector, FontInstaller, FontInstallConsent, LicenseChecker)
        try {
            every { LicenseChecker.isLicensedOrGrace() } returns true
            every { FontInstallConsent.confirmInstall(entry, null, compact = true) } returns consent
            every { FontDetector.resolveFamily(any()) } returns null
            every { FontDetector.listMonospaceFonts() } returns listOf("Monospaced")
            every { FontInstaller.installForInventory(entry, consent, null, any(), any()) } answers {
                val record = arg<(FontInstaller.Registration, (Boolean) -> Unit) -> Unit>(3)
                val complete = lastArg<(FontInstaller.InstallResult) -> Unit>()
                record(registration) { saved ->
                    assertTrue(saved)
                    complete(FontInstaller.InstallResult.Success(registration.family))
                }
            }
            val fonts = withContext(Dispatchers.EDT) { createStudioPlatformFontContext(null, authority, scope) }
            withContext(Dispatchers.EDT) {
                fonts.handleResource(StudioFontAction.ManageFont(preset, operation)) { refreshed.complete(Unit) }
            }
            withTimeout(10.seconds) { refreshed.await() }
            val observed = CompletableDeferred<StudioFontAvailability?>()
            withContext(Dispatchers.EDT) { fonts.requestAvailability { observed.complete(it) } }
            val inventory = assertNotNull(withTimeout(10.seconds) { observed.await() })
            assertEquals(FontStatus.HEALTHY, inventory.curated.getValue(preset).status)
            assertEquals(FontStatus.NOT_INSTALLED, inventory.curated.getValue(FontPreset.NEON).status)
            return assertNotNull(authority.document)
        } finally {
            unmockkObject(FontDetector, FontInstaller, FontInstallConsent, LicenseChecker)
        }
    }

    private fun encodeFontFile(file: File): String = AyuIslandsState.encodeFontPaths(listOf(file))

    @Test
    fun platformApplyAsksToSelectAnAvailableCustomFont() =
        withFontCensus { environment ->
            every { environment.availableFontFamilyNames } returns arrayOf("Monospaced")
            verifyPlatformFontUnavailable(FontPreset.CUSTOM, AcceptanceBlock.FONT_SELECT)
        }

    @Test
    fun platformApplyRechecksTheJVMFontCensus() =
        withFontCensus { environment ->
            every { environment.availableFontFamilyNames } returns arrayOf(REQUESTED_CUSTOM_FAMILY)
            assertTrue(FontDetector.isFamilyInstalled(REQUESTED_CUSTOM_FAMILY))
            every { environment.availableFontFamilyNames } returns arrayOf("Monospaced")
            verifyPlatformFontUnavailable(FontPreset.CUSTOM, AcceptanceBlock.FONT_SELECT)
        }

    @Test
    fun platformApplyRequestsAnotherCheckWhenTheFontCensusFails() =
        withFontCensus { environment ->
            every { environment.availableFontFamilyNames } throws IllegalStateException("Font census unavailable")
            verifyPlatformFontUnavailable(FontPreset.CUSTOM, AcceptanceBlock.FONT_REFRESH)
        }

    @Test
    fun platformApplyOffersToInstallAnUnavailableCuratedFont() =
        verifyPlatformCuratedFontUnavailable(AcceptanceBlock.FONT_INSTALL)

    @Test
    fun platformApplyAsksToRestartWhenTheInstalledFontIsNotVisibleYet() =
        verifyPlatformCuratedFontUnavailable(AcceptanceBlock.FONT_RESTART, directory.newFile("recorded-font.otf"))

    @Test
    fun platformApplyOffersToReinstallWhenTheRecordedFontFileIsMissing() {
        val missingFile = directory.newFolder().resolve("missing-font.otf")
        verifyPlatformCuratedFontUnavailable(AcceptanceBlock.FONT_REINSTALL, missingFile)
    }

    private fun verifyPlatformCuratedFontUnavailable(
        requiredAction: AcceptanceBlock,
        recordedFile: File? = null,
    ) {
        val preset = FontPreset.AMBIENT
        val initial = catalogTestDocument()
        val document = recordedFile?.let { recordInstalledFont(initial, preset, it) } ?: initial
        withFontCensus { environment ->
            every { environment.availableFontFamilyNames } returns arrayOf("Monospaced")
            verifyPlatformFontUnavailable(preset, requiredAction, document)
        }
    }

    private fun withFontCensus(verify: (GraphicsEnvironment) -> Unit) {
        val localEnvironment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val environment = mockk<GraphicsEnvironment>()
        mockkStatic(GraphicsEnvironment::class)
        try {
            every { GraphicsEnvironment.getLocalGraphicsEnvironment() } returns environment
            every { environment.createGraphics(any()) } answers { localEnvironment.createGraphics(firstArg()) }
            FontDetector.invalidateCache()
            verify(environment)
        } finally {
            FontDetector.invalidateCache()
            unmockkStatic(GraphicsEnvironment::class)
        }
    }

    private fun recordInstalledFont(
        document: StudioDocument,
        preset: FontPreset,
        vararg files: File,
        family: String = preset.fontAliases.first(),
    ): StudioDocument {
        val installation = RawValue.Entry(family, RawValue.Text(AyuIslandsState.encodeFontPaths(files.asList())))
        val values =
            mapOf(
                "installedFonts" to RawValue.OrderedSet(StudioList(listOf(family))),
                "installedFontFiles" to RawValue.OrderedMap(StudioList(listOf(installation))),
            )
        val resources = document.auxiliary.resources
        val records =
            resources.records.map { field ->
                val value = values[field.key.name] ?: return@map field
                field.copy(value = value, origin = FieldOrigin(SourcePresence.VALUE))
            }
        val auxiliary = document.auxiliary.copy(resources = resources.copy(records = StudioList(records)))
        return document.copy(auxiliary = auxiliary)
    }

    private fun verifyPlatformFontUnavailable(
        preset: FontPreset,
        requiredAction: AcceptanceBlock,
        initial: StudioDocument = catalogTestDocument(),
    ): Unit =
        runBlocking {
            val config = directory.newFolder().toPath()
            val settings = FontSettings.fromPreset(preset).copy(fontFamily = REQUESTED_CUSTOM_FAMILY)
            val request = studioPresetRequest(initial, false, 18f, font = settings)
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                withContext(io) {
                    val files = openStudioFiles(config.resolve("ayu-islands/studio"))
                    StudioAppearanceStore(files).use { initializeStudioStore(it, initial) }
                }
                val platform =
                    createStudioPlatformApplication(
                        storage = StudioPlatformStorage(io, config),
                        observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                        observeEntitlement = { LicenseEntitlement.UNKNOWN },
                        applyLeases = StudioApplyLeases(acquire = { noNativeFontLease }, recover = { _, _ -> null }),
                    ).studio
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(platform.start())
                    val submission = ready.coordinator.submit(request.copy(targetGeneration = 0), UUID.randomUUID())
                    assertEquals(Submission.Blocked(requiredAction), submission)
                    assertEquals(initial.currents, ready.document?.currents)
                } finally {
                    platform.close()
                }
            }
        }

    private fun verifyOneShotFontReview(choice: ConflictChoice) {
        withFontCensus { environment ->
            val preset = FontPreset.AMBIENT
            every { environment.availableFontFamilyNames } returns arrayOf(preset.fontFamily, "Monospaced")
            verifyManagedFontReview(choice, onboardingPreset = preset)
        }
    }

    private fun verifyManagedFontReview(
        choice: ConflictChoice,
        surface: FontSurface = FontSurface.EDITOR,
        observedSizes: List<Float> = listOf(23.5f),
        onboardingPreset: FontPreset? = null,
    ): Unit =
        runBlocking {
            val config = directory.newFolder().toPath()
            val scheme = withContext(Dispatchers.EDT) { scheme().also { it.name = "Studio Font review" } }
            val application = ApplicationManager.getApplication()
            val services = Disposer.newDisposable()
            try {
                withContext(Dispatchers.EDT) {
                    application.replaceService(EditorColorsManager::class.java, platformFontSchemes(scheme), services)
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    if (onboardingPreset != null) {
                        val inventory = recordInstalledFont(catalogTestDocument(), onboardingPreset)
                        withContext(io) {
                            StudioAppearanceStore(openStudioFiles(config.resolve("ayu-islands/studio"))).use {
                                initializeStudioStore(it, inventory)
                            }
                        }
                    }
                    val platform =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEntitlement = { LicenseEntitlement.UNKNOWN },
                            applyLeases = platformFontLeases(shouldCommit = true),
                        ).studio
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.start())
                        initializeFontReview(ready, surface, onboardingPreset)
                        reviewManagedFont(ready, scheme, choice, surface, observedSizes)
                    } finally {
                        platform.close()
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) { Disposer.dispose(services) }
            }
        }

    private suspend fun initializeFontReview(
        ready: StudioApplicationState.Ready,
        surface: FontSurface,
        onboardingPreset: FontPreset?,
    ) {
        val initial = checkNotNull(ready.document)
        val operation = UUID.randomUUID()
        val result =
            if (onboardingPreset == null) {
                val request = studioPresetRequest(initial, surface == FontSurface.CONSOLE, 18f)
                ready.coordinator.submit(request.copy(targetGeneration = 0), operation)
            } else {
                val target = TargetObservation(StudioTarget.Global, 0, TargetPresence.ACTIVE)
                ready.coordinator.submitFont(StudioFontCommand.Select(onboardingPreset, target), operation)
            }
        val execution = assertIs<Submission.Admitted<ApplyExecution>>(result).result
        val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
        if (onboardingPreset != null) assertEquals(initial.currents, accepted.currents)
    }

    private suspend fun reviewManagedFont(
        ready: StudioApplicationState.Ready,
        scheme: EditorColorsScheme,
        choice: ConflictChoice,
        surface: FontSurface,
        observedSizes: List<Float>,
    ) {
        val includesConsole = surface == FontSurface.CONSOLE
        val managed = checkNotNull(ready.document)
        val console = withContext(Dispatchers.EDT) { FontSurface.CONSOLE.captureExact(scheme) }
        val requestedSize = 20f
        var manual = withContext(Dispatchers.EDT) { surface.setManualFontSize(scheme, observedSizes.first()) }
        val request =
            studioPresetRequest(managed, includesConsole, requestedSize).copy(targetGeneration = 0)
        val operation = UUID.randomUUID()
        var reviewCount = 0
        val result =
            withContext(Dispatchers.EDT) {
                val dialogs =
                    StudioReviewDialogs(
                        JPanel(),
                        chooseDraft = { _, _ -> error("No hidden draft was reported") },
                        nameProfile = { _, _, _, _ -> error("No profile name was requested") },
                        chooseConflicts = { _, rows ->
                            val row = rows.single()
                            assertEquals(if (includesConsole) "Console font" else "Editor font", row.name)
                            val family =
                                assertIs<FontSnapshot.Explicit>(manual)
                                    .preferences.families
                                    .first()
                                    .name
                            assertContains(row.latest, "$family · ${observedSizes[reviewCount]} pt")
                            assertContains(row.draft, "Monospaced · $requestedSize pt")
                            assertEquals(managed.currents, ready.document?.currents)
                            assertEquals(manual, surface.captureExact(scheme))
                            reviewCount++
                            observedSizes.getOrNull(reviewCount)?.let { nextSize ->
                                manual = surface.setManualFontSize(scheme, nextSize)
                            }
                            listOf(choice)
                        },
                    )
                submitWithReview(dialogs, managed, request, restage = { error("No restaging was required") }) {
                    ready.coordinator.submit(it, operation)
                }
            }
        val resolved = assertIs<Submission.Admitted<ApplyExecution>>(result)
        val accepted = assertIs<ApplySettlement.Accepted>(resolved.result.settlement).document
        assertEquals(observedSizes.size, reviewCount)
        val selected =
            request.session.work.drafts
                .single()
                .appearance.font
        assertEquals(selected, accepted.currents.global.appearance.font)
        val owner =
            StudioFontOwner(
                UUID.fromString(scheme.metaProperties.getProperty(FONT_OWNERSHIP_ID_KEY)),
                surface,
            )
        val record = checkNotNull(StudioFontOwnership(accepted.runtime).read(owner))
        if (choice == ConflictChoice.KEEP_LATEST) {
            assertEquals(FontOwnershipStatus.SUSPENDED, record.status)
            val previous = checkNotNull(StudioFontOwnership(managed.runtime).read(owner))
            assertEquals(previous.baseline, record.baseline)
        } else {
            assertEquals(FontOwnershipStatus.OWNED, record.status)
            assertEquals(manual, record.baseline)
        }
        withContext(Dispatchers.EDT) {
            val expected = if (choice == ConflictChoice.KEEP_LATEST) observedSizes.last() else requestedSize
            assertEquals(expected, surface.read(scheme).templateSize)
            if (!includesConsole) assertEquals(console, FontSurface.CONSOLE.captureExact(scheme))
        }
    }

    private fun FontSurface.setManualFontSize(
        scheme: EditorColorsScheme,
        size: Float,
    ): FontSnapshot {
        val previous = read(scheme)
        val families = previous.families.map { it.copy(size = size) }
        val fonts = previous.copy(families = families, templateSize = size)
        write(scheme, FontSnapshot.Explicit(fonts))
        return captureExact(scheme)
    }

    private fun verifyPlatformFontApply(shouldCommit: Boolean): Unit =
        runBlocking {
            val initial = catalogTestDocument()
            val fontSize = 18f
            val request =
                studioPresetRequest(initial, applyToConsole = false, fontSize = fontSize)
                    .copy(targetGeneration = 0)
            val config = directory.newFolder().toPath()
            val scheme = withContext(Dispatchers.EDT) { scheme().also { it.name = "Studio Font" } }
            val initialSize = withContext(Dispatchers.EDT) { scheme.editorFontSize2D }
            val console = withContext(Dispatchers.EDT) { FontSurface.CONSOLE.captureExact(scheme) }
            val manager = ApplicationManager.getApplication()
            val services = Disposer.newDisposable()
            val publishedSizes = mutableListOf<Float>()
            try {
                withContext(Dispatchers.EDT) {
                    manager.replaceService(EditorColorsManager::class.java, platformFontSchemes(scheme), services)
                    manager.messageBus.connect(services).subscribe(
                        EditorColorsManager.TOPIC,
                        EditorColorsListener {
                            assertTrue(manager.isDispatchThread)
                            publishedSizes.add(scheme.editorFontSize2D)
                        },
                    )
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val path = config.resolve("ayu-islands/studio")
                    withContext(io) {
                        assertTrue(FontDetector.isFamilyInstalled("Monospaced"))
                        StudioAppearanceStore(openStudioFiles(path)).use { initializeStudioStore(it, initial) }
                    }
                    var autosaved: StudioDocument? = null
                    val platform =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEffects = { _, document ->
                                autosaved = document
                                EffectObservation(capabilityRevision = 1)
                            },
                            observeEntitlement = { LicenseEntitlement.UNKNOWN },
                            applyLeases = platformFontLeases(shouldCommit),
                        ).studio
                    val execution =
                        try {
                            val ready = assertIs<StudioApplicationState.Ready>(platform.start())
                            val submission = ready.coordinator.submit(request, UUID.randomUUID())
                            assertIs<Submission.Admitted<ApplyExecution>>(submission).result
                        } finally {
                            platform.close()
                        }
                    val expected =
                        if (shouldCommit) {
                            assertIs<ApplySettlement.Accepted>(
                                execution.settlement,
                                execution.failure.toString(),
                            ).document
                        } else {
                            assertIs<ApplySettlement.NotAccepted>(execution.settlement)
                            val failure = assertIs<ApplyFailure.Native>(execution.failure)
                            assertEquals("Stop before durable acceptance", failure.cause.message)
                            assertNotNull(autosaved).also {
                                assertEquals(initial.header.revision + 1, it.header.revision)
                                assertEquals(request.session, it.sessions.single())
                            }
                        }
                    val expectedSize = if (shouldCommit) fontSize else initialSize
                    withContext(Dispatchers.EDT) {
                        assertEquals(if (shouldCommit) "Monospaced" else "Dialog", scheme.editorFontName)
                        assertEquals(expectedSize, scheme.editorFontSize2D)
                        assertEquals(console, FontSurface.CONSOLE.captureExact(scheme))
                        assertEquals(listOf(expectedSize), publishedSizes)
                    }
                    withContext(io) {
                        StudioAppearanceStore(openStudioFiles(path)).use { store ->
                            assertEquals(StoreLoad.Ready(expected), store.load())
                        }
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) { Disposer.dispose(services) }
            }
        }

    private fun platformFontLeases(
        shouldCommit: Boolean,
        leaveCleanupPending: Boolean = false,
    ): StudioApplyLeases =
        StudioApplyLeases(
            acquire = {
                object : StudioApplyLease by noNativeFontLease {
                    override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState {
                        check(shouldCommit) { "Stop before durable acceptance" }
                        return candidate.runtime
                    }

                    override suspend fun release(accepted: StudioDocument?) {
                        check(accepted == null || !leaveCleanupPending) { "Stop before journal cleanup" }
                    }
                }
            },
            recover = { _, _ -> null },
        )

    private fun platformFontSchemes(scheme: EditorColorsScheme): EditorColorsManager =
        mockk {
            every { globalScheme } returns scheme
            every { getScheme(scheme.name) } returns scheme
            every { activeVisibleScheme } answers {
                assertTrue(ApplicationManager.getApplication().isDispatchThread)
                scheme
            }
            every { allSchemes } answers {
                assertTrue(ApplicationManager.getApplication().isDispatchThread)
                arrayOf(scheme)
            }
        }

    @Test
    fun capturesRawFamilySizes() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val original = FontSurface.EDITOR.read(scheme)

            assertEquals(listOf("Dialog", "Unavailable fallback", "Monospaced"), original.effectiveFamilies)
            assertEquals(listOf(16.5f, 0f, null), original.families.map(FontFamily::size))
            assertEquals(13.25f, original.templateSize)
            assertEquals(original, FontData.captureExact(original.toPreferences()))
        }
    }

    @Test
    fun restoresOwnedSpacingAndKeepsForeignLigatures() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            val owner = scheme.fontPreferences
            val before = editor.read(scheme)
            val console = FontSurface.CONSOLE.read(scheme)
            val changed = before.copy(lineSpacing = 1.5f)
            assertTrue(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, changed)))
            scheme.isUseLigatures = true

            assertTrue(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, changed, before)))

            assertEquals(before.copy(ligatures = true), editor.read(scheme))
            assertEquals(console, FontSurface.CONSOLE.read(scheme))
            assertSame(owner, scheme.fontPreferences)
        }
    }

    @Test
    fun restoresOrderedFallbackFamilies() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            val owner = scheme.fontPreferences
            val before = editor.read(scheme)
            val changed =
                before.copy(
                    effectiveFamilies = listOf("Monospaced"),
                    families = listOf(FontFamily("Monospaced", 18f)),
                    templateSize = 18f,
                )
            editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.FAMILIES, before, changed))
            scheme.lineSpacing = 1.8f

            assertTrue(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.FAMILIES, changed, before)))

            assertEquals(before.copy(lineSpacing = 1.8f), editor.read(scheme))
        }
    }

    @Test
    fun writesIndependentConsolePreferences() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR.read(scheme)
            val console = FontSurface.CONSOLE
            val owner = scheme.consoleFontPreferences
            val before = console.read(scheme)
            val changed = before.copy(ligatures = true, regularSubFamily = "Regular", boldSubFamily = "Bold")
            val fields =
                listOf(
                    FontPreferenceField.LIGATURES,
                    FontPreferenceField.REGULAR_SUBFAMILY,
                    FontPreferenceField.BOLD_SUBFAMILY,
                )
            for (field in fields) {
                assertTrue(console.writeField(scheme, owner, FontFieldChange(field, before, changed)))
            }

            assertEquals(changed, console.read(scheme))
            assertEquals(editor, FontSurface.EDITOR.read(scheme))
        }
    }

    @Test
    fun refusesStaleGroupsAndInheritedOwners() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            val owner = scheme.fontPreferences
            val before = editor.read(scheme)
            val changed = before.copy(lineSpacing = 1.5f)
            assertFalse(editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, before)))

            scheme.lineSpacing = 1.8f
            assertFailsWith<IllegalStateException> {
                editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, changed))
            }
            assertEquals(1.8f, editor.read(scheme).lineSpacing)

            scheme.setUseAppFontPreferencesInEditor()
            assertFailsWith<IllegalStateException> {
                editor.writeField(scheme, owner, FontFieldChange(FontPreferenceField.SPACING, before, changed))
            }
            assertEquals(FontSnapshot.Inherited, editor.captureExact(scheme))
        }
    }

    @Test
    fun restoresLastAcceptedSpacing() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val editor = FontSurface.EDITOR
            scheme.lineSpacing = 1.4f
            val accepted = editor.read(scheme)
            val checkpoint = spacingChange(scheme, 1.7f)

            checkpoint.apply()
            scheme.isUseLigatures = true
            assertEquals(FontFieldRollback.RESTORED, checkpoint.restore())

            assertEquals(accepted.copy(ligatures = true), editor.read(scheme))
        }
    }

    @Test
    fun keepsForeignSpacing() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val checkpoint = spacingChange(scheme, 1.5f)
            checkpoint.apply()
            scheme.lineSpacing = 1.8f

            assertEquals(FontFieldRollback.FOREIGN, checkpoint.restore())
            assertEquals(1.8f, scheme.lineSpacing)
            scheme.lineSpacing = 1.5f
            assertEquals(FontFieldRollback.FOREIGN, checkpoint.restore())
            assertEquals(1.5f, scheme.lineSpacing)
        }
    }

    @Test
    fun keepsNewConsoleInheritance() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val console = FontSurface.CONSOLE
            val target = console.read(scheme).copy(lineSpacing = 1.5f)
            val checkpoint =
                checkNotNull(FontFieldCheckpoint.capture(scheme, console, FontPreferenceField.SPACING, target))
            checkpoint.apply()
            scheme.setUseEditorFontPreferencesInConsole()

            assertEquals(FontFieldRollback.FOREIGN, checkpoint.restore())
            assertEquals(FontSnapshot.Inherited, console.captureExact(scheme))
        }
    }

    @Test
    fun restoresAfterSetterThrows() {
        SwingUtilities.invokeAndWait {
            val scheme = failingScheme()
            val accepted = FontSurface.EDITOR.read(scheme)
            val checkpoint = spacingChange(scheme, 1.5f)
            scheme.failAfterCopy = true

            assertFailsWith<IllegalStateException> { checkpoint.apply() }
            assertEquals(1.5f, scheme.lineSpacing)

            assertEquals(FontFieldRollback.RESTORED, checkpoint.restore())
            assertEquals(accepted, FontSurface.EDITOR.read(scheme))
        }
    }

    @Test
    fun retryRecognizesCompletedRestore() {
        SwingUtilities.invokeAndWait {
            val scheme = failingScheme()
            val accepted = FontSurface.EDITOR.read(scheme)
            val checkpoint = spacingChange(scheme, 1.5f)
            checkpoint.apply()
            scheme.failAfterCopy = true
            assertFailsWith<IllegalStateException> { checkpoint.restore() }
            assertEquals(accepted, FontSurface.EDITOR.read(scheme))
            val copies = scheme.copies

            assertEquals(FontFieldRollback.RESTORED, checkpoint.restore())

            assertEquals(copies, scheme.copies)
            assertEquals(accepted, FontSurface.EDITOR.read(scheme))
        }
    }

    @Test
    fun rejectedWriteLeavesNewerValue() {
        SwingUtilities.invokeAndWait {
            val scheme = scheme()
            val checkpoint = spacingChange(scheme, 1.5f)
            scheme.lineSpacing = 1.5f

            assertFailsWith<IllegalStateException> { checkpoint.apply() }
            assertEquals(FontFieldRollback.SKIPPED, checkpoint.restore())
            assertEquals(1.5f, scheme.lineSpacing)
        }
    }

    @Test
    fun studioApplyPersistsFontEvidenceBeforeTheFirstQualifiedWrite() =
        runBlocking {
            val scheme = studioScheme()
            val operation = captureStudioFonts(scheme)
            withFontJournal { store, journal, work ->
                var qualifications = 0
                val result =
                    journal.apply(work, qualifies = {
                        qualifications++
                        if (qualifications == 2) {
                            val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                            assertEquals(2, pending.receipts.size)
                            assertTrue(pending.receipts.all { it.status == RestoreStatus.PENDING })
                            assertFalse(scheme.isUseLigatures)
                        }
                        if (qualifications == 3) {
                            assertTrue(scheme.isUseLigatures)
                            scheme.lineSpacing = 1.8f
                        }
                        qualifications < 3
                    }) { operation }

                assertEquals(OwnerApply.LeaseLost, result)
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                withContext(Dispatchers.EDT) {
                    assertFalse(scheme.isUseLigatures)
                    assertEquals(1.8f, scheme.lineSpacing)
                    assertEquals(1.2f, FontSurface.CONSOLE.read(scheme).lineSpacing)
                }
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.RESTORED })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
        }

    @Test
    fun studioRollbackRestoresFontCopyThatLostItsAcknowledgement() =
        runBlocking {
            val scheme = studioScheme()
            val operation = captureStudioFonts(scheme)
            withFontJournal { store, journal, work ->
                withContext(Dispatchers.EDT) { scheme.failAfterCopy = true }

                assertIs<OwnerApply.OwnerFailed>(journal.apply(work, qualifies = { true }) { operation })
                assertTrue(withContext(Dispatchers.EDT) { scheme.isUseLigatures })
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertFalse(withContext(Dispatchers.EDT) { scheme.isUseLigatures })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
        }

    @Test
    fun studioAcceptsEditorAndConsoleFontChangesAfterDurableCommit() =
        runBlocking {
            val scheme = studioScheme()
            val operation = captureStudioFonts(scheme)
            withFontJournal { store, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { operation })
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.OWNED })
                assertIs<CommitResult.Committed>(store.commit(work.journal.token, work.journal.candidate.runtime))
                assertEquals(OwnerAcceptance.Completed, journal.accept(work))
                assertEquals(JournalResult.Acknowledged, store.finishAccepted(work.journal.token))
                withContext(Dispatchers.EDT) {
                    assertTrue(scheme.isUseLigatures)
                    assertEquals(1.2f, scheme.lineSpacing)
                    assertEquals(1.5f, FontSurface.CONSOLE.read(scheme).lineSpacing)
                }
            }
        }

    @Test
    fun studioRollbackResumesOnlyWhenItsNativeFontSchemeReturns() =
        runBlocking {
            val scheme = studioScheme()
            val replacement = studioScheme()
            var available: EditorColorsScheme = scheme
            val operation = captureStudioFonts(scheme) { FontSchemeCensus(arrayOf(available)) }
            withFontJournal { store, journal, work ->
                val applied = journal.apply(work, qualifies = { true }) { operation }
                assertEquals(OwnerApply.Completed, applied)
                withContext(fontEdt) { available = replacement }

                assertEquals(OwnerRollback.Pending, journal.rollback(work))
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.UNAVAILABLE })
                withContext(fontEdt) {
                    assertTrue(scheme.isUseLigatures)
                    assertFalse(replacement.isUseLigatures)
                    assertEquals(1.2f, FontSurface.CONSOLE.read(replacement).lineSpacing)
                    available = scheme
                    val preferences = FontSurface.CONSOLE.read(scheme)
                    scheme.consoleFontPreferences = preferences.copy(lineSpacing = 1.8f).toPreferences()
                }

                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                val statuses = work.journal.receipts.map { it.status }
                assertEquals(listOf(RestoreStatus.RESTORED, RestoreStatus.FOREIGN), statuses)
                withContext(fontEdt) {
                    assertFalse(scheme.isUseLigatures)
                    assertEquals(1.8f, FontSurface.CONSOLE.read(scheme).lineSpacing)
                }
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
        }

    @Test
    fun studioRestoresExactFontGroupsAfterNativeSchemeReload() =
        runBlocking {
            val scheme = studioScheme()
            val operation = captureStudioFonts(scheme)
            withFontJournal { _, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { operation })
            }
            val reloaded =
                withContext(fontEdt) {
                    scheme.name = "Saved Font scheme"
                    val bytes = JDOMUtil.writeElement(scheme.writeScheme())
                    FailingFontScheme(scheme.parentScheme).apply {
                        readExternal(JDOMUtil.load(bytes))
                        name = "Renamed after restart"
                        lineSpacing = 1.8f
                        assertTrue(isUseLigatures)
                    }
                }
            val original = observeStudioProcess().getOrThrow()
            val restarted = StudioProcess(original.pid + 1, original.startedAt)
            var available = emptyArray<EditorColorsScheme>()
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                val census = { FontSchemeCensus(available) }
                assertNull(StudioFontRecovery.reattach(OPERATION_ID, pending.receipts, original, fontEdt, census))
                val work =
                    StudioOwnerWork(pending) { _, receipts ->
                        StudioFontRecovery.reattach(OPERATION_ID, receipts, restarted, fontEdt, census)
                    }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val journal = StudioOwnerJournal(store, io)
                    assertEquals(OwnerRollback.Pending, journal.rollback(work))
                    assertEquals(pending.receipts, work.journal.receipts)
                    withContext(fontEdt) { available = arrayOf(reloaded) }
                    assertEquals(OwnerRollback.Settled, journal.rollback(work))
                }
                assertEquals(4, work.journal.receipts.size)
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.RESTORED })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertFalse(reloaded.isUseLigatures)
                assertEquals(1.8f, reloaded.lineSpacing)
                assertEquals(1.2f, FontSurface.CONSOLE.read(reloaded).lineSpacing)
            }
        }

    @Test
    fun studioRecoversFontAndGlowInOneApplyAfterRestart() =
        runBlocking {
            val scheme = studioScheme()
            val operation = captureStudioFonts(scheme)
            val origin = observeStudioProcess().getOrThrow()
            val glowOwner = "glow-membership/$OPERATION_ID"
            val glowResource = "$glowOwner/0"
            val installedPane = StudioNativeEvidence.record("id" to RawValue.Text("Terminal"))
            val glow =
                PortableReceipt(
                    glowMembershipReceiptId(glowResource),
                    EffectOwner.GLOW,
                    NativeFieldIdentity(glowResource, GLOW_MEMBERSHIP_FIELD, glowOwner),
                    StudioNativeEvidence.envelope(origin, RawValue.Null),
                    StudioNativeEvidence.envelope(origin, installedPane),
                    RestoreStatus.OWNED,
                )
            withFontJournal(owners = listOf(EffectOwner.FONT, EffectOwner.GLOW)) { store, journal, work ->
                val applied =
                    journal.apply(work, qualifies = { true }) { owner ->
                        operation.takeIf { owner == EffectOwner.FONT }
                    }
                assertEquals(OwnerApply.Completed, applied)
                assertEquals(
                    JournalResult.Acknowledged,
                    store.recordRecovery(work.journal.token, work.journal.receipts + glow),
                )
            }
            val reloaded =
                withContext(fontEdt) {
                    scheme.name = "Saved Font scheme"
                    val bytes = JDOMUtil.writeElement(scheme.writeScheme())
                    FailingFontScheme(scheme.parentScheme).apply {
                        readExternal(JDOMUtil.load(bytes))
                        lineSpacing = 1.8f
                        assertTrue(isUseLigatures)
                    }
                }
            var process = origin
            val leases =
                StudioApplyLeases(acquire = { error("Recovery must not apply Font") }, recover = { _, _ -> null })
                    .withFont(
                        nativeContext = fontEdt,
                        resolveFamily = { error("Recovery must not choose a Font family") },
                        observeActive = { error("Recovery must not select the active scheme") },
                        observeSchemes = { FontSchemeCensus(arrayOf(reloaded)) },
                        observeProcess = { Result.success(process) },
                    ).withGlow(
                        nativeContext = fontEdt,
                        observeTargets = { error("Recovery must not capture live Glow targets") },
                        refresh = { _, _ -> error("Recovery must not refresh a lost widget") },
                        observeProcess = { Result.success(process) },
                    )
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val before = assertIs<StoreLoad.Recovering>(store.load())
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val coordinator =
                        StudioApplyCoordinator(
                            store,
                            Mutex(),
                            io,
                            flush = { error("Recovery must not save a new draft") },
                            observe = { _, _ -> error("Recovery must not observe a new request") },
                            leases = leases,
                        )
                    assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(OPERATION_ID)?.settlement)
                    assertEquals(before.journal.receipts, assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)
                    process = origin.copy(pid = origin.pid + 1)
                    assertEquals(ApplySettlement.NotAccepted, coordinator.retry(OPERATION_ID)?.settlement)
                    assertEquals(StoreLoad.Ready(requireNotNull(before.document)), store.load())
                }
            }
            withContext(fontEdt) {
                assertFalse(reloaded.isUseLigatures)
                assertEquals(1.8f, reloaded.lineSpacing)
                assertEquals(1.2f, FontSurface.CONSOLE.read(reloaded).lineSpacing)
            }
        }

    @Test
    fun studioRetriesColdRestoreOfInterruptedFamilyWrite() =
        runBlocking {
            val scheme = studioScheme()
            val origin = observeStudioProcess().getOrThrow()
            val restarted = StudioProcess(origin.pid + 1, origin.startedAt)
            val change =
                withContext(fontEdt) {
                    val before = FontSurface.EDITOR.read(scheme)
                    val target =
                        before.copy(
                            effectiveFamilies = listOf("Monospaced"),
                            families = listOf(FontFamily("Monospaced", 18f)),
                            templateSize = 18f,
                        )
                    FontFieldChange(FontPreferenceField.FAMILIES, before, target)
                }
            withFontJournal { store, _, work ->
                val familyReceipt =
                    StudioFontFieldReceipts.prepare(SCHEME_ID, FontSurface.EDITOR, OPERATION_ID, change, origin)
                val spacing =
                    FontFieldChange(FontPreferenceField.SPACING, change.before, change.before.copy(lineSpacing = 1.5f))
                val spacingReceipt =
                    StudioFontFieldReceipts.prepare(SCHEME_ID, FontSurface.EDITOR, OPERATION_ID, spacing, origin)
                val token = work.journal.token
                val pending = listOf(familyReceipt, spacingReceipt)
                assertEquals(JournalResult.Acknowledged, store.recordRecovery(token, pending))
                withContext(fontEdt) {
                    val preferences = scheme.fontPreferences as ModifiableFontPreferences
                    preferences.setEffectiveFontFamilies(change.target.effectiveFamilies)
                    scheme.lineSpacing = 1.8f
                    scheme.failAfterCopy = true
                }
            }

            withColdFontJournal(scheme, restarted) { _, journal, work ->
                assertIs<OwnerRollback.OwnerFailed>(journal.rollback(work))
                val expected = listOf(RestoreStatus.PENDING, RestoreStatus.FOREIGN, RestoreStatus.PENDING)
                assertEquals(expected, work.journal.receipts.map { it.status })
            }
            val copies = withContext(fontEdt) { scheme.copies }
            withColdFontJournal(scheme, restarted) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                val expected = listOf(RestoreStatus.RESTORED, RestoreStatus.FOREIGN, RestoreStatus.RESTORED)
                assertEquals(expected, work.journal.receipts.map { it.status })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertEquals(change.before.copy(lineSpacing = 1.8f), FontSurface.EDITOR.read(scheme))
                assertEquals(copies, scheme.copies)
            }
        }

    @Test
    fun studioRestartPreservesNewConsoleFontInheritance() =
        runBlocking {
            val scheme = studioScheme()
            val operation = captureStudioFonts(scheme)
            withFontJournal { _, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { operation })
            }
            withContext(fontEdt) { scheme.setUseEditorFontPreferencesInConsole() }
            val origin = observeStudioProcess().getOrThrow()
            val restarted = StudioProcess(origin.pid + 1, origin.startedAt)

            withColdFontJournal(scheme, restarted) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                val expected = listOf(RestoreStatus.RESTORED, RestoreStatus.FOREIGN, RestoreStatus.RESTORED)
                assertEquals(expected, work.journal.receipts.map { it.status })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertEquals(FontSnapshot.Inherited, FontSurface.CONSOLE.captureExact(scheme))
                assertFalse(scheme.isUseLigatures)
            }
        }

    @Test
    fun studioApplyPersistsManagedEditorAndConsoleFonts() =
        runBlocking {
            val scheme = studioScheme()
            val editor = FontSurface.EDITOR
            val console = FontSurface.CONSOLE
            val baselines = withContext(fontEdt) { listOf(editor, console).associateWith { it.captureExact(scheme) } }
            val result = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)
            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document

            withContext(fontEdt) {
                val editorFont = editor.read(scheme)
                val consoleFont = console.read(scheme)
                assertEquals(listOf(FontFamily("Monospaced", 18f)), editorFont.families)
                assertEquals(listOf(FontFamily("Monospaced", 18f)), consoleFont.families)
                assertEquals(1.6f, editorFont.lineSpacing)
                assertEquals(1.6f, consoleFont.lineSpacing)
                assertTrue(editorFont.ligatures)
                assertFalse(consoleFont.ligatures)
            }
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(accepted, reopened)
                val ownership = StudioFontOwnership(reopened.runtime)
                for (surface in baselines.keys) {
                    val record = checkNotNull(ownership.read(StudioFontOwner(SCHEME_ID, surface)))
                    assertEquals(FontOwnershipStatus.OWNED, record.status)
                    assertEquals(baselines.getValue(surface), record.baseline)
                    assertEquals(withContext(fontEdt) { surface.captureExact(scheme) }, record.applied)
                }
            }
        }

    @Test
    fun studioApplyRollsBackNativeFailureBeforeRecordingFontOwnership() =
        runBlocking {
            val scheme = studioScheme()
            val initial = catalogTestDocument()
            val baseline =
                withContext(fontEdt) {
                    scheme.failAfterCopy = true
                    FontSurface.EDITOR.read(scheme)
                }
            val result = applyStudioPreset(scheme, initial, applyToConsole = true)

            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            val failure = assertIs<ApplyFailure.Effects>(result.failure)
            val ownerFailure = assertIs<OwnerApply.OwnerFailed>(failure.result)
            assertEquals(EffectOwner.FONT, ownerFailure.owner)
            assertEquals("Font setter lost its acknowledgement", ownerFailure.cause.message)
            assertEquals(baseline, withContext(fontEdt) { FontSurface.EDITOR.read(scheme) })
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(initial.currents, reopened.currents)
                assertEquals(initial.runtime, reopened.runtime)
            }
        }

    @Test
    fun studioApplyKeepsConsoleInheritanceWhenConsoleIsIncluded() =
        runBlocking {
            val scheme = studioScheme()
            withContext(fontEdt) { scheme.setUseEditorFontPreferencesInConsole() }

            val result = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)

            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val ownership = StudioFontOwnership(accepted.runtime)
            val console = withContext(fontEdt) { FontSurface.CONSOLE.captureExact(scheme) }
            assertEquals(FontSnapshot.Inherited, console)
            assertNull(ownership.read(StudioFontOwner(SCHEME_ID, FontSurface.CONSOLE)))
            val editor = checkNotNull(ownership.read(StudioFontOwner(SCHEME_ID, FontSurface.EDITOR)))
            assertEquals(withContext(fontEdt) { FontSurface.EDITOR.captureExact(scheme) }, editor.applied)
        }

    @Test
    fun studioApplySuspendsExplicitConsoleOwnershipWhenTheConsoleStartsInheriting() =
        runBlocking {
            val scheme = studioScheme()
            val first = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)
            val managed = assertIs<ApplySettlement.Accepted>(first.settlement).document
            val owner = StudioFontOwner(SCHEME_ID, FontSurface.CONSOLE)
            val previous = checkNotNull(StudioFontOwnership(managed.runtime).read(owner))
            assertEquals(FontOwnershipStatus.OWNED, previous.status)
            withContext(fontEdt) { scheme.setUseEditorFontPreferencesInConsole() }

            val result = applyStudioPreset(scheme, managed, applyToConsole = true, fontSize = 20f)

            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val console = StudioFontOwnership(accepted.runtime).read(owner)
            assertEquals(previous.copy(status = FontOwnershipStatus.SUSPENDED), console)
            withContext(fontEdt) {
                assertEquals(FontSnapshot.Inherited, FontSurface.CONSOLE.captureExact(scheme))
                assertEquals(20f, FontSurface.EDITOR.read(scheme).templateSize)
            }
        }

    @Test
    fun studioAppliesAnExplicitPresetToAnInheritedEditor() =
        runBlocking {
            val scheme = studioScheme()
            val editor = FontSurface.EDITOR
            val console = FontSurface.CONSOLE
            val inheritedFont =
                withContext(fontEdt) {
                    scheme.setUseAppFontPreferencesInEditor()
                    scheme.setUseEditorFontPreferencesInConsole()
                    val inherited = editor.preferences(scheme)
                    inherited to FontData.captureExact(inherited)
                }

            val result = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)
            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val ownership = StudioFontOwnership(accepted.runtime)
            val record = checkNotNull(ownership.read(StudioFontOwner(SCHEME_ID, editor)))
            assertEquals(FontSnapshot.Inherited, record.baseline)
            assertNull(ownership.read(StudioFontOwner(SCHEME_ID, console)))
            withContext(fontEdt) {
                val applied = assertIs<FontSnapshot.Explicit>(editor.captureExact(scheme))
                assertEquals(listOf(FontFamily("Monospaced", 18f)), applied.preferences.families)
                assertEquals(applied, record.applied)
                assertEquals(FontSnapshot.Inherited, console.captureExact(scheme))
                with(inheritedFont) { assertEquals(second, FontData.captureExact(first)) }
            }
        }

    @Test
    fun studioRollsBackAnInterruptedInheritedEditorPreset() =
        runBlocking {
            val scheme = studioScheme()
            val initial = catalogTestDocument()
            val editor = FontSurface.EDITOR
            val console = FontSurface.CONSOLE
            val consoleBefore =
                withContext(fontEdt) {
                    scheme.setUseAppFontPreferencesInEditor()
                    scheme.failBeforeSpacing = true
                    console.captureExact(scheme)
                }

            val result = applyStudioPreset(scheme, initial, applyToConsole = false)
            val failure = assertIs<ApplyFailure.Effects>(result.failure)
            val ownerFailure = assertIs<OwnerApply.OwnerFailed>(failure.result)
            assertEquals(EffectOwner.FONT, ownerFailure.owner)
            assertEquals("Font copy stopped before spacing", ownerFailure.cause.message)
            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            withContext(fontEdt) {
                assertEquals(FontSnapshot.Inherited, editor.captureExact(scheme))
                assertEquals(consoleBefore, console.captureExact(scheme))
            }
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(initial.runtime, reopened.runtime)
            }
        }

    @Test
    fun studioAppliesAnInheritedEditorAndAnExplicitConsoleTogether() =
        runBlocking {
            val scheme = studioScheme()
            val editor = FontSurface.EDITOR
            val console = FontSurface.CONSOLE
            val consoleBefore =
                withContext(fontEdt) {
                    scheme.setUseAppFontPreferencesInEditor()
                    console.captureExact(scheme)
                }

            val result = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)
            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val ownership = StudioFontOwnership(accepted.runtime)
            assertEquals(FontSnapshot.Inherited, ownership.read(StudioFontOwner(SCHEME_ID, editor))?.baseline)
            val consoleRecord = checkNotNull(ownership.read(StudioFontOwner(SCHEME_ID, console)))
            assertEquals(consoleBefore, consoleRecord.baseline)
            withContext(fontEdt) {
                assertEquals(console.captureExact(scheme), consoleRecord.applied)
                assertEquals(listOf(FontFamily("Monospaced", 18f)), console.read(scheme).families)
            }
        }

    @Test
    fun optingOutRestoresAndReleasesManagedConsolePreferences() =
        runBlocking {
            val scheme = studioScheme()
            val console = FontSurface.CONSOLE
            val original = withContext(fontEdt) { console.captureExact(scheme) }
            val applied = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)
            val accepted = assertIs<ApplySettlement.Accepted>(applied.settlement).document
            val owner = StudioFontOwner(SCHEME_ID, console)
            assertEquals(original, StudioFontOwnership(accepted.runtime).read(owner)?.baseline)

            val optedOut = applyStudioPreset(scheme, accepted, applyToConsole = false, fontSize = 20f)
            val released = assertIs<ApplySettlement.Accepted>(optedOut.settlement).document
            assertNull(StudioFontOwnership(released.runtime).read(owner))
            withContext(fontEdt) {
                assertEquals(original, console.captureExact(scheme))
                assertEquals(listOf(FontFamily("Monospaced", 20f)), FontSurface.EDITOR.read(scheme).families)
            }
        }

    @Test
    fun optingOutKeepsANewerManualConsoleFont() =
        runBlocking {
            val scheme = studioScheme()
            val console = FontSurface.CONSOLE
            val initial = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)
            val accepted = assertIs<ApplySettlement.Accepted>(initial.settlement).document
            val manual =
                withContext(fontEdt) {
                    val observed = console.read(scheme).copy(lineSpacing = 1.9f)
                    scheme.consoleFontPreferences = observed.toPreferences()
                    console.captureExact(scheme)
                }

            val optedOut = applyStudioPreset(scheme, accepted, applyToConsole = false)
            val released = assertIs<ApplySettlement.Accepted>(optedOut.settlement).document
            val owner = StudioFontOwner(SCHEME_ID, console)
            val record = checkNotNull(StudioFontOwnership(released.runtime).read(owner))
            assertEquals(FontOwnershipStatus.RELEASED, record.status)
            assertEquals(manual, withContext(fontEdt) { console.captureExact(scheme) })
        }

    @Test
    fun failedConsoleOptOutKeepsTheAcceptedFontsAndOwnership() =
        runBlocking {
            val scheme = studioScheme()
            val surfaces = listOf(FontSurface.EDITOR, FontSurface.CONSOLE)
            val initial = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = true)
            val accepted = assertIs<ApplySettlement.Accepted>(initial.settlement).document
            val before =
                withContext(fontEdt) {
                    scheme.failAfterConsoleCopy = true
                    surfaces.map { it.captureExact(scheme) }
                }

            val optedOut = applyStudioPreset(scheme, accepted, applyToConsole = false, fontSize = 20f)
            val failure = assertIs<ApplyFailure.Effects>(optedOut.failure)
            val ownerFailure = assertIs<OwnerApply.OwnerFailed>(failure.result)
            assertEquals("Console font setter lost its acknowledgement", ownerFailure.cause.message)
            assertEquals(ApplySettlement.NotAccepted, optedOut.settlement)
            assertEquals(before, withContext(fontEdt) { surfaces.map { it.captureExact(scheme) } })
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(accepted.runtime, reopened.runtime)
            }
        }

    @Test
    fun disablingFontsRestoresManagedFieldsOnEveryAvailableScheme() =
        runBlocking {
            val first = studioScheme()
            val secondId = UUID.randomUUID()
            val second = studioScheme(secondId)
            val schemes = arrayOf<EditorColorsScheme>(first, second)
            val surfaces = listOf(FontSurface.EDITOR, FontSurface.CONSOLE)
            val baselines = withContext(fontEdt) { schemes.map { scheme -> surfaces.map { it.captureExact(scheme) } } }
            val accepted = manageFontSchemes(first, second)
            val manual =
                withContext(fontEdt) {
                    second.lineSpacing = 1.9f
                    FontSurface.EDITOR.captureExact(second)
                }

            val result =
                submitStudioPreset(
                    accepted,
                    studioPresetRequest(accepted, applyToConsole = true, fontSize = 18f, enabled = false),
                    observeActive = { second },
                    observeSchemes = { FontSchemeCensus(schemes) },
                )

            val disabled = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val ownership = StudioFontOwnership(disabled.runtime)
            for (surface in surfaces) assertNull(ownership.read(StudioFontOwner(SCHEME_ID, surface)))
            assertNull(ownership.read(StudioFontOwner(secondId, FontSurface.CONSOLE)))
            val preserved = checkNotNull(ownership.read(StudioFontOwner(secondId, FontSurface.EDITOR)))
            assertEquals(FontOwnershipStatus.RELEASED, preserved.status)
            withContext(fontEdt) {
                assertEquals(baselines[0], surfaces.map { it.captureExact(first) })
                assertEquals(manual, FontSurface.EDITOR.captureExact(second))
                assertEquals(baselines[1][1], FontSurface.CONSOLE.captureExact(second))
            }
        }

    @Test
    fun failedFontDisableRestoresPreviouslyWrittenSchemes() =
        runBlocking {
            val first = studioScheme()
            val second = studioScheme(UUID.randomUUID())
            val schemes = arrayOf<EditorColorsScheme>(first, second)
            val surfaces = listOf(FontSurface.EDITOR, FontSurface.CONSOLE)
            val accepted = manageFontSchemes(first, second)
            val before =
                withContext(fontEdt) {
                    second.failAfterConsoleCopy = true
                    schemes.map { scheme -> surfaces.map { it.captureExact(scheme) } }
                }

            val result =
                submitStudioPreset(
                    accepted,
                    studioPresetRequest(accepted, applyToConsole = true, fontSize = 18f, enabled = false),
                    observeActive = { second },
                    observeSchemes = { FontSchemeCensus(schemes) },
                )

            val failure = assertIs<ApplyFailure.Effects>(result.failure)
            val ownerFailure = assertIs<OwnerApply.OwnerFailed>(failure.result)
            assertEquals("Console font setter lost its acknowledgement", ownerFailure.cause.message)
            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            val after = withContext(fontEdt) { schemes.map { scheme -> surfaces.map { it.captureExact(scheme) } } }
            assertEquals(before, after)
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(accepted.runtime, reopened.runtime)
                assertEquals(accepted.currents, reopened.currents)
            }
        }

    @Test
    fun disablingFontsReturnsManagedEditorsToApplicationFonts() =
        runBlocking {
            val first = studioScheme()
            val secondId = UUID.randomUUID()
            val second = studioScheme(secondId)
            val editor = FontSurface.EDITOR
            val originals =
                withContext(fontEdt) {
                    listOf(first, second).map { scheme ->
                        scheme.setUseAppFontPreferencesInEditor()
                        scheme.setUseEditorFontPreferencesInConsole()
                        FontData.captureExact(editor.preferences(scheme))
                    }
                }
            val accepted = manageFontSchemes(first, second)

            val result = disableStudioPreset(accepted, first, second)

            val disabled = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val ownership = StudioFontOwnership(disabled.runtime)
            assertNull(ownership.read(StudioFontOwner(SCHEME_ID, editor)))
            assertNull(ownership.read(StudioFontOwner(secondId, editor)))
            withContext(fontEdt) {
                listOf(first, second).forEachIndexed { index, scheme ->
                    assertEquals(FontSnapshot.Inherited, editor.captureExact(scheme))
                    assertEquals(originals[index], FontData.captureExact(editor.preferences(scheme)))
                    assertEquals(FontSnapshot.Inherited, FontSurface.CONSOLE.captureExact(scheme))
                }
            }
        }

    @Test
    fun failedApplicationFontReleaseKeepsTheAcceptedExplicitEditors() =
        runBlocking {
            val first = studioScheme()
            val second = studioScheme(UUID.randomUUID())
            val editor = FontSurface.EDITOR
            withContext(fontEdt) {
                first.setUseAppFontPreferencesInEditor()
                second.setUseAppFontPreferencesInEditor()
            }
            val accepted = manageFontSchemes(first, second)
            val before =
                withContext(fontEdt) {
                    second.failAfterAppFontRestore = true
                    listOf(editor.captureExact(first), editor.captureExact(second))
                }

            val result = disableStudioPreset(accepted, first, second)

            val failure = assertIs<ApplyFailure.Effects>(result.failure)
            val ownerFailure = assertIs<OwnerApply.OwnerFailed>(failure.result)
            assertEquals("App-font setter lost its acknowledgement", ownerFailure.cause.message)
            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            val after = withContext(fontEdt) { listOf(editor.captureExact(first), editor.captureExact(second)) }
            assertEquals(before, after)
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(accepted.runtime, reopened.runtime)
                assertEquals(accepted.currents, reopened.currents)
            }
        }

    private suspend fun disableStudioPreset(
        accepted: StudioDocument,
        first: EditorColorsScheme,
        second: EditorColorsScheme,
    ): ApplyExecution =
        submitStudioPreset(
            accepted,
            studioPresetRequest(accepted, applyToConsole = true, fontSize = 18f, enabled = false),
            observeActive = { second },
            observeSchemes = { FontSchemeCensus(arrayOf(first, second)) },
        )

    private suspend fun manageFontSchemes(
        first: EditorColorsScheme,
        second: EditorColorsScheme,
    ): StudioDocument {
        val firstApply = applyStudioPreset(first, catalogTestDocument(), applyToConsole = true)
        val accepted = assertIs<ApplySettlement.Accepted>(firstApply.settlement).document
        val secondApply = applyStudioPreset(second, accepted, applyToConsole = true, fontSize = 20f)
        return assertIs<ApplySettlement.Accepted>(secondApply.settlement).document
    }

    @Test
    fun studioApplyReportsPreservedManualFontsOnlyAfterCommit() =
        runBlocking {
            val scheme = studioScheme()
            val editor = FontSurface.EDITOR
            val console = FontSurface.CONSOLE
            val initial = catalogTestDocument()
            val first = applyStudioPreset(scheme, initial, applyToConsole = false)
            val accepted = assertIs<ApplySettlement.Accepted>(first.settlement).document
            val originalConsole = withContext(fontEdt) { console.read(scheme) }
            val manual =
                withContext(fontEdt) {
                    scheme.lineSpacing = 1.8f
                    editor.read(scheme)
                }

            val warnings = mutableListOf<Notification>()
            mockkStatic(Notifications.Bus::class)
            try {
                every { Notifications.Bus.notify(any<Notification>(), isNull<Project>()) } answers {
                    warnings.add(firstArg())
                }
                withContext(fontEdt) { scheme.failAfterConsoleCopy = true }
                val rejected = applyStudioPreset(scheme, accepted, applyToConsole = true, fontSize = 20f)
                assertEquals(ApplySettlement.NotAccepted, rejected.settlement)
                assertTrue(warnings.isEmpty())
                val restored =
                    StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                        assertIs<StoreLoad.Ready>(store.load()).document
                    }
                assertEquals(accepted.runtime, restored.runtime)

                val repeated = applyStudioPreset(scheme, restored, applyToConsole = false, fontSize = 20f)
                val updated = assertIs<ApplySettlement.Accepted>(repeated.settlement).document
                val owner = StudioFontOwner(SCHEME_ID, editor)
                val prior = checkNotNull(StudioFontOwnership(accepted.runtime).read(owner))
                val retained = StudioFontOwnership(updated.runtime).read(owner)
                assertEquals(prior.copy(status = FontOwnershipStatus.SUSPENDED), retained)
                assertEquals(listOf("Font settings preserved"), warnings.map(Notification::getTitle))
            } finally {
                unmockkStatic(Notifications.Bus::class)
            }
            withContext(fontEdt) {
                assertEquals(manual, editor.read(scheme))
                assertEquals(originalConsole, console.read(scheme))
            }
        }

    @Test
    fun studioApplyRollsBackWhenTheActiveSchemeChangesDuringNativeWrites() =
        runBlocking {
            val scheme = studioScheme()
            val other = studioScheme(UUID.randomUUID())
            val editor = FontSurface.EDITOR
            val initial = catalogTestDocument()
            var active = scheme
            val baselines =
                withContext(fontEdt) {
                    scheme.afterCopy = { active = other }
                    editor.read(scheme) to editor.read(other)
                }

            val result =
                submitStudioPreset(
                    initial,
                    studioPresetRequest(initial, applyToConsole = false, fontSize = 18f),
                    observeActive = { active },
                    observeSchemes = { FontSchemeCensus(arrayOf(scheme, other)) },
                )

            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            val failure = assertIs<ApplyFailure.Effects>(result.failure)
            assertEquals(OwnerApply.LeaseLost, failure.result)
            withContext(fontEdt) {
                assertSame(other, active)
                with(baselines) {
                    assertEquals(first, editor.read(scheme))
                    assertEquals(second, editor.read(other))
                }
            }
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(initial.runtime, reopened.runtime)
            }
        }

    @Test
    fun studioApplyKeepsBothSchemesWhenTheirFontIdentityIsDuplicated() =
        runBlocking {
            val active = studioScheme()
            val duplicate = studioScheme()
            val initial = catalogTestDocument()
            val surfaces = listOf(FontSurface.EDITOR, FontSurface.CONSOLE)
            val schemes = listOf(active, duplicate)
            val baseline =
                withContext(fontEdt) { schemes.map { scheme -> surfaces.map { it.captureExact(scheme) } } }

            val result =
                submitStudioPreset(
                    initial,
                    studioPresetRequest(initial, applyToConsole = true, fontSize = 18f),
                    observeActive = { active },
                    observeSchemes = { FontSchemeCensus(schemes.toTypedArray()) },
                )

            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            assertIs<ApplyFailure.Native>(result.failure)
            withContext(fontEdt) {
                assertEquals(baseline, schemes.map { scheme -> surfaces.map { it.captureExact(scheme) } })
            }
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(initial.currents, reopened.currents)
                assertEquals(initial.runtime, reopened.runtime)
            }
        }

    @Test
    fun studioApplyCanManageAnExplicitSchemeWithoutAnExistingFontIdentity() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme() }
            val editor = FontSurface.EDITOR
            val original =
                withContext(fontEdt) {
                    assertNull(scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                    editor.captureExact(scheme)
                }

            val result = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = false)

            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val ownership = StudioFontOwnership(accepted.runtime)
            withContext(fontEdt) {
                val identity = checkNotNull(scheme.metaProperties.getProperty(FONT_OWNERSHIP_ID_KEY))
                val font = editor.read(scheme)
                assertEquals(listOf(FontFamily("Monospaced", 18f)), font.families)
                assertTrue(font.ligatures)
                val owner = StudioFontOwner(UUID.fromString(identity), editor)
                with(checkNotNull(ownership.read(owner))) {
                    assertEquals(original, baseline)
                    assertEquals(FontSnapshot.Explicit(font), applied)
                }
            }
        }

    @Test
    fun studioApplyReleasesTheNewFontIdentityAfterRestoringTheFailedPreset() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme() }
            val other = studioScheme()
            val editor = FontSurface.EDITOR
            val initial = catalogTestDocument()
            var writtenIdentity: Any? = null
            val baselines =
                withContext(fontEdt) {
                    scheme.afterCopy = { writtenIdentity = scheme.metaProperties[FONT_OWNERSHIP_ID_KEY] }
                    scheme.failAfterCopy = true
                    editor.captureExact(scheme) to editor.captureExact(other)
                }

            val result =
                submitStudioPreset(
                    initial,
                    studioPresetRequest(initial, applyToConsole = false, fontSize = 18f),
                    observeActive = { scheme },
                    observeSchemes = { FontSchemeCensus(arrayOf(scheme, other)) },
                )

            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            val failure = assertIs<ApplyFailure.Effects>(result.failure)
            assertIs<OwnerApply.OwnerFailed>(failure.result)
            withContext(fontEdt) {
                assertIs<String>(writtenIdentity)
                assertNull(scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                with(baselines) {
                    assertEquals(first, editor.captureExact(scheme))
                    assertEquals(SCHEME_ID.toString(), other.metaProperties[FONT_OWNERSHIP_ID_KEY])
                    assertEquals(second, editor.captureExact(other))
                }
            }
            StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
                val reopened = assertIs<StoreLoad.Ready>(store.load()).document
                assertEquals(initial.currents, reopened.currents)
                assertEquals(initial.runtime, reopened.runtime)
            }
        }

    @Test
    fun studioApplyEnrollsAnAlreadyMatchingFontWithoutRewritingIt() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme() }
            val editor = FontSurface.EDITOR
            val (original, copies) =
                withContext(fontEdt) {
                    val font =
                        editor.read(scheme).copy(
                            effectiveFamilies = listOf("Monospaced"),
                            families = listOf(FontFamily("Monospaced", 18f)),
                            templateSize = 18f,
                            lineSpacing = 1.6f,
                            ligatures = true,
                        )
                    scheme.fontPreferences = font.toPreferences()
                    FontWriteBaseline(editor.captureExact(scheme), scheme.copies)
                }
            val result = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = false)

            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val id =
                withContext(fontEdt) {
                    assertEquals(copies, scheme.copies)
                    assertEquals(original, editor.captureExact(scheme))
                    UUID.fromString(scheme.metaProperties.getProperty(FONT_OWNERSHIP_ID_KEY))
                }
            val ownership = StudioFontOwnership(accepted.runtime)
            val record = checkNotNull(ownership.read(StudioFontOwner(id, editor)))
            assertEquals(original, record.baseline)
            assertEquals(original, record.applied)
        }

    @Test
    fun focusingAProjectKeepsUnmanagedFontSchemesUntouched() =
        runBlocking {
            val accepted = applyStudioPreset(studioScheme(), catalogTestDocument(), applyToConsole = false)
            val document = assertIs<ApplySettlement.Accepted>(accepted.settlement).document
            val newScheme = withContext(fontEdt) { failingScheme() }
            val existingId = UUID.randomUUID()
            val knownScheme = studioScheme(existingId)
            val inheritedId = UUID.randomUUID()
            val inheritedScheme = studioScheme(inheritedId)
            withContext(fontEdt) { inheritedScheme.setUseAppFontPreferencesInEditor() }
            val incomingTarget = StudioTarget.Project(StudioProjectKey("font-project"))
            val target = TargetObservation(incomingTarget, 2, TargetPresence.ACTIVE)
            val request = StudioProjectOpen(target, "Font project", StudioTarget.Global)
            val opened = assertIs<ProjectMetadataPlan.Commit>(planProjectOpen(document, request, UUID.randomUUID()))
            val entitlement = LicenseEntitlement.LICENSED
            val availability =
                RotationAvailability(
                    entitlement,
                    effectiveFollowSystem = false,
                    variant = AyuVariant.MIRAGE,
                    targetValid = true,
                    recoveryPending = false,
                )
            val previous =
                RotationReadbackContext(
                    TargetObservation(StudioTarget.Global, 1, TargetPresence.ACTIVE),
                    capabilityRevision = 1,
                    availability = RotationAvailabilityObservation(availability, entitlement),
                    serviceGeneration = 1,
                )
            val incoming = previous.copy(target = target)
            val planned =
                planFocusHandoff(
                    opened.document,
                    previous,
                    incoming,
                    UUID.randomUUID(),
                )
            val plan = assertIs<AcceptancePlan.Commit>(planned)
            assertTrue(EffectOwner.FONT in plan.route.owners)
            val schemes = arrayOf<EditorColorsScheme>(newScheme, knownScheme, inheritedScheme)
            for (scheme in schemes) {
                val lease = studioFontLeases({ scheme }) { FontSchemeCensus(schemes) }.acquire(plan)
                assertNull(lease.capture(EffectOwner.FONT))
                assertEquals(plan.document.runtime, lease.settledRuntime(plan.document))
            }
            withContext(fontEdt) {
                assertNull(newScheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                assertEquals(existingId.toString(), knownScheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                assertEquals(inheritedId.toString(), inheritedScheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                assertEquals(FontSnapshot.Inherited, FontSurface.EDITOR.captureExact(inheritedScheme))
            }
        }

    @Test
    fun switchingThemeKeepsPreferencesWhenTheAcceptedFontIsUnavailable() =
        runBlocking {
            val scheme = studioScheme()
            val accepted = applyStudioPreset(scheme, catalogTestDocument(), applyToConsole = false)
            val document = assertIs<ApplySettlement.Accepted>(accepted.settlement).document
            val baseline = withContext(fontEdt) { FontSurface.EDITOR.captureExact(scheme) }
            val choice = StudioThemeChoice("Ayu Mirage", "Ayu Dark")
            val plan =
                AcceptancePlan.Commit(
                    target = StudioTarget.Global,
                    document = document,
                    route = StudioEffectRoute(StudioList(listOf(EffectOwner.FONT)), themeChoice = choice),
                    limitations = StudioList(emptyList()),
                    native = StudioList(emptyList()),
                    lease = AcceptanceLease(document.header.revision, 1, 1),
                    rotation = null,
                    trigger = AcceptanceTrigger.USER_APPLY,
                )
            val leases = studioFontLeases({ scheme }, resolveFamily = { null }) { FontSchemeCensus(arrayOf(scheme)) }
            val lease = leases.acquire(plan)
            assertNull(lease.capture(EffectOwner.FONT))
            assertEquals(document.runtime, lease.settledRuntime(document))
            assertEquals(baseline, withContext(fontEdt) { FontSurface.EDITOR.captureExact(scheme) })
        }

    @Test
    fun studioRecoversEnrollmentInterruptedBeforeItsFirstNativeWrite() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme().apply { name = "New font scheme" } }
            val census = { FontSchemeCensus(arrayOf(scheme)) }
            val enrollment = captureEnrollment(scheme, census)
            val editor = FontSurface.EDITOR

            withFontJournal { store, journal, work ->
                val result =
                    journal.apply(work, qualifies = {
                        val prepared = assertIs<StoreLoad.Recovering>(store.load()).journal
                        prepared.receipts.isEmpty()
                    }) { enrollment }

                assertEquals(OwnerApply.LeaseLost, result)
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.PENDING })
            }
            val reloaded = withContext(fontEdt) { reloadScheme(scheme) }
            val original = withContext(fontEdt) { editor.captureExact(reloaded) }
            val origin = observeStudioProcess().getOrThrow()
            withColdFontJournal(reloaded, StudioProcess(origin.pid + 1, origin.startedAt)) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.RESTORED })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertNull(reloaded.metaProperties[FONT_OWNERSHIP_ID_KEY])
                assertEquals(original, editor.captureExact(reloaded))
            }
        }

    @Test
    fun enrollmentRetainsTheLookupIdUntilUnavailableFontGroupsCanBeRestored() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme() }
            var available = arrayOf<EditorColorsScheme>(scheme)
            val census = { FontSchemeCensus(available) }
            val enrollment = captureEnrollment(scheme, census)
            val editor = FontSurface.EDITOR
            val original = withContext(fontEdt) { editor.captureExact(scheme) }

            withFontJournal { store, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { enrollment })
                withContext(fontEdt) { available = emptyArray() }

                assertEquals(OwnerRollback.Pending, journal.rollback(work))
                withContext(fontEdt) {
                    assertEquals(SCHEME_ID.toString(), scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                    assertTrue(editor.read(scheme).ligatures)
                    available = arrayOf(scheme)
                }
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertNull(scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                assertEquals(original, editor.captureExact(scheme))
            }
        }

    @Test
    fun metadataOnlyEnrollmentKeepsAReplacementIdentityAfterTemporaryUnavailability() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme() }
            var available = arrayOf<EditorColorsScheme>(scheme)
            val census = { FontSchemeCensus(available) }
            val enrollment = StudioFontSchemeEnrollment(scheme, SCHEME_ID, OPERATION_ID, null, fontEdt, census)
            val replacement = UUID.randomUUID().toString()

            withFontJournal { store, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { enrollment })
                withContext(fontEdt) { available = emptyArray() }

                assertEquals(OwnerRollback.Pending, journal.rollback(work))
                val pending = work.journal.receipts
                assertEquals(RestoreStatus.UNAVAILABLE, pending.single().status)
                withContext(fontEdt) {
                    assertEquals(SCHEME_ID.toString(), scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                    scheme.metaProperties.setProperty(FONT_OWNERSHIP_ID_KEY, replacement)
                    available = arrayOf(scheme)
                }
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                val restored = work.journal.receipts
                assertEquals(RestoreStatus.FOREIGN, restored.single().status)
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            assertEquals(replacement, withContext(fontEdt) { scheme.metaProperties[FONT_OWNERSHIP_ID_KEY] })
        }

    @Test
    fun studioRestoresTheFontsAndReleasesTheNewIdentityAfterRestart() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme().apply { name = "New font scheme" } }
            val enrollment = captureEnrollment(scheme) { FontSchemeCensus(arrayOf(scheme)) }
            withContext(fontEdt) { scheme.failAfterCopy = true }
            withFontJournal { _, journal, work ->
                assertIs<OwnerApply.OwnerFailed>(journal.apply(work, qualifies = { true }) { enrollment })
                assertEquals(
                    listOf(RestoreStatus.OWNED, RestoreStatus.PENDING),
                    work.journal.receipts.map { it.status },
                )
            }
            val reloaded =
                withContext(fontEdt) {
                    reloadScheme(scheme).apply {
                        assertTrue(isUseLigatures)
                        assertEquals(SCHEME_ID.toString(), metaProperties[FONT_OWNERSHIP_ID_KEY])
                        afterCopy = { assertEquals(SCHEME_ID.toString(), metaProperties[FONT_OWNERSHIP_ID_KEY]) }
                    }
                }
            val original = observeStudioProcess().getOrThrow()
            val restarted = StudioProcess(original.pid + 1, original.startedAt)
            withColdFontJournal(reloaded, restarted) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.RESTORED })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertFalse(reloaded.isUseLigatures)
                assertNull(reloaded.metaProperties[FONT_OWNERSHIP_ID_KEY])
            }
        }

    @Test
    fun studioKeepsTheIdentityOfAnAcceptedMetadataOnlyEnrollmentAfterRestart() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme().apply { name = "New font scheme" } }
            val census = { FontSchemeCensus(arrayOf(scheme)) }
            val enrollment = StudioFontSchemeEnrollment(scheme, SCHEME_ID, OPERATION_ID, null, fontEdt, census)
            withFontJournal { store, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { enrollment })
                val pending = work.journal
                assertIs<CommitResult.Committed>(store.commit(pending.token, pending.candidate.runtime))
            }
            val reloaded = withContext(fontEdt) { reloadScheme(scheme) }
            val original = observeStudioProcess().getOrThrow()
            val restarted = StudioProcess(original.pid + 1, original.startedAt)
            withColdFontJournal(reloaded, restarted) { store, journal, work ->
                assertEquals(OwnerAcceptance.Completed, journal.accept(work))
                assertEquals(JournalResult.Acknowledged, store.finishAccepted(work.journal.token))
            }
            assertEquals(SCHEME_ID.toString(), withContext(fontEdt) { reloaded.metaProperties[FONT_OWNERSHIP_ID_KEY] })
        }

    @Test
    fun studioClosesEnrollmentRecoveryAfterRestartWhenTheIdWasAlreadyReleased() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme().apply { name = "New font scheme" } }
            val census = { FontSchemeCensus(arrayOf(scheme)) }
            val enrollment = StudioFontSchemeEnrollment(scheme, SCHEME_ID, OPERATION_ID, null, fontEdt, census)
            withFontJournal { _, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { enrollment })
                // Interrupt after the metadata restore but before its journal acknowledgement.
                enrollment.restore(emptyList())
            }
            val reloaded = withContext(fontEdt) { reloadScheme(scheme) }
            val original = observeStudioProcess().getOrThrow()
            val restarted = StudioProcess(original.pid + 1, original.startedAt)
            withColdFontJournal(reloaded, restarted) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            assertNull(withContext(fontEdt) { reloaded.metaProperties[FONT_OWNERSHIP_ID_KEY] })
        }

    @Test
    fun studioRestoresEditorInheritanceAfterReloadingTheScheme() =
        runBlocking {
            val reloaded = reloadInterruptedInheritedEditor(interruptCopy = true)
            val origin = observeStudioProcess().getOrThrow()
            withColdFontJournal(reloaded, StudioProcess(origin.pid + 1, origin.startedAt)) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.RESTORED })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertEquals(FontSnapshot.Inherited, FontSurface.EDITOR.captureExact(reloaded))
                assertEquals(FontSnapshot.Inherited, FontSurface.CONSOLE.captureExact(reloaded))
                assertNull(reloaded.metaProperties[FONT_OWNERSHIP_ID_KEY])
            }
        }

    @Test
    fun studioKeepsAForeignEditorEditWhenRecoveringInheritance() =
        runBlocking {
            val reloaded = reloadInterruptedInheritedEditor()
            val manual =
                withContext(fontEdt) {
                    reloaded.lineSpacing = 1.95f
                    FontSurface.EDITOR.captureExact(reloaded)
                }
            val origin = observeStudioProcess().getOrThrow()
            withColdFontJournal(reloaded, StudioProcess(origin.pid + 1, origin.startedAt)) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                val modeReceipt =
                    work.journal.receipts.single { it.identity.field == StudioFontInheritance.RECEIPT_FIELD }
                assertEquals(RestoreStatus.FOREIGN, modeReceipt.status)
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertEquals(manual, FontSurface.EDITOR.captureExact(reloaded))
                assertEquals(FontSnapshot.Inherited, FontSurface.CONSOLE.captureExact(reloaded))
                assertNull(reloaded.metaProperties[FONT_OWNERSHIP_ID_KEY])
            }
        }

    @Test
    fun changedEditorFontRejectsThePreparedRelease() =
        runBlocking {
            val scheme = studioScheme()
            val release = captureInheritanceRelease(scheme)
            val manual =
                withContext(fontEdt) {
                    scheme.lineSpacing = 1.95f
                    FontSurface.EDITOR.captureExact(scheme)
                }

            withFontJournal { store, journal, work ->
                val failed = assertIs<OwnerApply.OwnerFailed>(journal.apply(work, qualifies = { true }) { release })
                assertEquals("The managed editor font changed before release", failed.cause.message)
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                val receipt = work.journal.receipts.single()
                assertEquals(RestoreStatus.RESTORED, receipt.status)
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            assertEquals(manual, withContext(fontEdt) { FontSurface.EDITOR.captureExact(scheme) })
        }

    @Test
    fun rollbackKeepsAHandEditedEditorFontAfterRelease() =
        runBlocking {
            val scheme = studioScheme()
            val release = captureInheritanceRelease(scheme)
            withFontJournal { store, journal, work ->
                assertEquals(OwnerApply.Completed, journal.apply(work, qualifies = { true }) { release })
                val manual =
                    withContext(fontEdt) {
                        val editor = FontSurface.EDITOR
                        val chosen = FontData.captureExact(editor.preferences(scheme)).copy(lineSpacing = 1.95f)
                        editor.write(scheme, FontSnapshot.Explicit(chosen))
                        editor.captureExact(scheme)
                    }

                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                val receipt = work.journal.receipts.single()
                assertEquals(RestoreStatus.FOREIGN, receipt.status)
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
                assertEquals(manual, withContext(fontEdt) { FontSurface.EDITOR.captureExact(scheme) })
            }
        }

    @Test
    fun restartedFontReleaseRestoresBothPreviouslyExplicitEditors() =
        runBlocking {
            val schemes = listOf(studioScheme(), studioScheme(UUID.randomUUID()))
            val editor = FontSurface.EDITOR
            val font = FontSettings.fromPreset(FontPreset.AMBIENT).copy(fontSize = 18f, lineSpacing = 1.75f)
            val census = { FontSchemeCensus(schemes.toTypedArray()) }
            val originals =
                withContext(fontEdt) {
                    schemes.map { scheme ->
                        scheme.name = "Font release ${scheme.metaProperties[FONT_OWNERSHIP_ID_KEY]}"
                        val preferences =
                            FontOwnershipPolicy.targetPreferences(editor, editor.read(scheme), font, "Monospaced")
                        editor.write(scheme, FontSnapshot.Explicit(preferences))
                        assertIs<FontSnapshot.Explicit>(editor.captureExact(scheme))
                    }
                }
            val releases = schemes.map { captureInheritanceRelease(it, census) }
            withFontJournal { _, journal, work ->
                val applied = journal.apply(work, qualifies = { true }) { StudioOwnerOperations(releases) }
                assertEquals(OwnerApply.Completed, applied)
                withContext(fontEdt) { schemes.last().failBeforeSpacing = true }
                val failed = assertIs<OwnerRollback.OwnerFailed>(journal.rollback(work))
                assertEquals("Font copy stopped before spacing", failed.cause.message)
            }

            val reloaded = withContext(fontEdt) { schemes.map(::reloadScheme) }
            val origin = observeStudioProcess().getOrThrow()
            val restarted = StudioProcess(origin.pid + 1, origin.startedAt)
            val (first, second) = reloaded
            withColdFontJournal(first, restarted, additionalSchemes = listOf(second)) { store, journal, work ->
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.RESTORED })
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            assertEquals(originals, withContext(fontEdt) { reloaded.map { editor.captureExact(it) } })
        }

    private suspend fun captureInheritanceRelease(
        scheme: FailingFontScheme,
        census: () -> FontSchemeCensus = { FontSchemeCensus(arrayOf(scheme)) },
    ): StudioFontInheritanceRelease =
        withContext(fontEdt) {
            val id = UUID.fromString(scheme.metaProperties.getProperty(FONT_OWNERSHIP_ID_KEY))
            val target = StudioFontSchemeTarget(id, scheme)
            val before = assertIs<FontSnapshot.Explicit>(FontSurface.EDITOR.captureExact(scheme))
            StudioFontInheritanceRelease.capture(target, OPERATION_ID, before, fontEdt, census)
        }

    private suspend fun reloadInterruptedInheritedEditor(interruptCopy: Boolean = false): FailingFontScheme {
        val scheme =
            withContext(fontEdt) {
                failingScheme().apply {
                    name = "Inherited editor"
                    setUseAppFontPreferencesInEditor()
                    setUseEditorFontPreferencesInConsole()
                }
            }
        val census = { FontSchemeCensus(arrayOf(scheme)) }
        val font = FontSettings.fromPreset(FontPreset.AMBIENT).copy(fontSize = 18f)
        val enrollment =
            withContext(fontEdt) {
                val editor = FontSurface.EDITOR
                val original = FontData.captureExact(editor.preferences(scheme))
                val target =
                    FontSnapshot.Explicit(FontOwnershipPolicy.targetPreferences(editor, original, font, "Monospaced"))
                val native = StudioFontSchemeTarget(SCHEME_ID, scheme)
                val change = StudioFontModeChange(original, target)
                val mode = StudioFontInheritance.capture(native, OPERATION_ID, change, fontEdt, census)
                StudioFontSchemeEnrollment(scheme, SCHEME_ID, OPERATION_ID, mode, fontEdt, census)
            }
        withFontJournal { _, journal, work ->
            withContext(fontEdt) { scheme.failBeforeSpacing = interruptCopy }
            val result = journal.apply(work, qualifies = { true }) { enrollment }
            if (interruptCopy) {
                val failure = assertIs<OwnerApply.OwnerFailed>(result)
                assertEquals("Font copy stopped before spacing", failure.cause.message)
            } else {
                assertEquals(OwnerApply.Completed, result)
            }
        }
        return withContext(fontEdt) { reloadScheme(scheme) }
    }

    @Test
    fun enrollmentPreservesAnIdentityInstalledBeforeItsFirstNativeWrite() =
        runBlocking {
            val scheme = withContext(fontEdt) { failingScheme() }
            val enrollment = captureEnrollment(scheme) { FontSchemeCensus(arrayOf(scheme)) }
            val replacement = UUID.randomUUID().toString()
            withContext(fontEdt) { scheme.metaProperties.setProperty(FONT_OWNERSHIP_ID_KEY, replacement) }

            withFontJournal { store, journal, work ->
                val applied = journal.apply(work, qualifies = { true }) { enrollment }
                assertIs<OwnerApply.OwnerFailed>(applied)
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            }
            withContext(fontEdt) {
                assertEquals(replacement, scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
                assertFalse(scheme.isUseLigatures)
            }
        }

    private fun reloadScheme(scheme: FailingFontScheme): FailingFontScheme {
        val bytes = JDOMUtil.writeElement(scheme.writeScheme())
        return FailingFontScheme(scheme.parentScheme).apply { readExternal(JDOMUtil.load(bytes)) }
    }

    private suspend fun captureEnrollment(
        scheme: FailingFontScheme,
        observe: () -> FontSchemeCensus,
    ): StudioFontSchemeEnrollment =
        withContext(fontEdt) {
            val editor = FontSurface.EDITOR
            val preferences = editor.read(scheme).copy(ligatures = true)
            val target = StudioFontFieldTarget(editor, setOf(FontPreferenceField.LIGATURES), preferences)
            val owner = StudioFontSchemeTarget(SCHEME_ID, scheme)
            val fields = StudioFontFieldOperation.captureObserved(OPERATION_ID, owner, listOf(target), fontEdt, observe)
            StudioFontSchemeEnrollment(scheme, SCHEME_ID, OPERATION_ID, checkNotNull(fields), fontEdt, observe)
        }

    private suspend fun applyStudioPreset(
        scheme: EditorColorsScheme,
        initial: StudioDocument,
        applyToConsole: Boolean,
        fontSize: Float = 18f,
    ): ApplyExecution =
        submitStudioPreset(
            initial,
            studioPresetRequest(initial, applyToConsole, fontSize),
            observeActive = { scheme },
            observeSchemes = { FontSchemeCensus(arrayOf(scheme)) },
        )

    private suspend fun submitStudioPreset(
        initial: StudioDocument,
        request: ApplyRequest,
        observeActive: () -> EditorColorsScheme,
        observeSchemes: () -> FontSchemeCensus,
        review: NativeFontTestReview = NativeFontTestReview(ConflictChoice.KEEP_LATEST),
    ): ApplyExecution {
        StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                withContext(io) {
                    val loaded = store.load()
                    if (loaded == StoreLoad.Empty) {
                        initializeStudioStore(store, initial)
                    } else {
                        assertEquals(initial, assertIs<StoreLoad.Ready>(loaded).document)
                    }
                }
                val queue = Mutex()
                val drafts = StudioDraftStore(store)
                val coordinator =
                    StudioApplyCoordinator(
                        store,
                        queue,
                        io,
                        flush = { record ->
                            queue.withLock { withContext(io) { drafts.save(record, "font-draft-${record.id}") } }
                        },
                        observe = { apply, latest ->
                            ApplyInputs(
                                ApplyContext(
                                    AcceptanceObservation(
                                        AuthorityStatus.READY,
                                        TargetObservation(apply.session.target, 1, TargetPresence.ACTIVE),
                                    ),
                                    StudioList(emptyList()),
                                ),
                                fontEffects(apply, latest, observeActive, observeSchemes),
                            )
                        },
                        leases =
                            studioFontLeases(
                                observeActive,
                                beforeCapture = review.beforeCapture,
                                observeSchemes = observeSchemes,
                            ),
                    )
                val operation = UUID.randomUUID()
                val initialSubmit = coordinator.submit(request, operation)
                val submission =
                    if (initialSubmit is Submission.Review) {
                        val native = initialSubmit.items.filterIsInstance<AcceptanceReview.Native>()
                        assertEquals(initialSubmit.items.size, native.size)
                        val resolutions = native.map { NativeResolution(it.change, review.choice) }
                        val choices = request.choices.copy(native = StudioList(resolutions))
                        coordinator.submit(request.copy(choices = choices), operation)
                    } else {
                        initialSubmit
                    }
                return assertIs<Submission.Admitted<ApplyExecution>>(submission).result
            }
        }
    }

    private data class NativeFontTestReview(
        val choice: ConflictChoice,
        val beforeCapture: suspend (AcceptancePlan.Commit) -> Unit = {},
    )

    private suspend fun fontEffects(
        request: ApplyRequest,
        document: StudioDocument,
        observeActive: () -> EditorColorsScheme,
        observeSchemes: () -> FontSchemeCensus,
    ): EffectObservation {
        val work = request.session.work
        val draft = work.drafts.single()
        val font = FontObservation(draft.appearance.font, FontAvailability.AVAILABLE)
        val settings = StudioFontProjection.settings(draft.appearance)
        if (!settings.enabled || request.themeChoice != null) return EffectObservation(1, font)
        val resolved = checkNotNull(settings.resolved)
        val ownership = StudioFontOwnership(document.runtime)
        val changes =
            withContext(fontEdt) {
                observeStudioFontConflicts(observeActive(), observeSchemes(), resolved, ownership)
            }
        return EffectObservation(1, font, native = StudioList(changes))
    }

    private fun studioFontLeases(
        observeActive: () -> EditorColorsScheme,
        resolveFamily: (FontSettings) -> String? = { settings ->
            settings.fontFamily.takeIf { it in FontDetector.listMonospaceFonts() }
        },
        beforeCapture: suspend (AcceptancePlan.Commit) -> Unit = {},
        observeSchemes: () -> FontSchemeCensus,
    ): StudioApplyLeases =
        StudioApplyLeases(
            acquire = { plan ->
                beforeCapture(plan)
                noNativeFontLease
            },
            recover = { _, _ -> error("Apply must settle the live Font owner") },
        ).withFont(
            nativeContext = fontEdt,
            resolveFamily = resolveFamily,
            observeActive = observeActive,
            observeSchemes = observeSchemes,
        )

    private fun studioPresetRequest(
        initial: StudioDocument,
        applyToConsole: Boolean,
        fontSize: Float,
        enabled: Boolean = true,
        font: FontSettings = FontSettings.fromPreset(FontPreset.CUSTOM).copy(fontFamily = "Monospaced"),
    ): ApplyRequest {
        val sessionId = UUID.randomUUID().toString()
        val draftId = DraftId(sessionId)
        val session = checkNotNull(StudioSessionRecords.current(initial, StudioTarget.Global, sessionId, draftId))
        val settings =
            font.copy(
                fontSize = fontSize,
                lineSpacing = 1.6f,
                enableLigatures = true,
            )
        val customization = RawValue.Entry(font.preset.name, RawValue.Text(settings.encode()))
        val fields =
            mapOf(
                StudioFontFields.enabled to RawValue.BooleanValue(enabled),
                StudioFontFields.presetName to RawValue.Text(font.preset.name),
                StudioFontFields.console to RawValue.BooleanValue(applyToConsole),
                StudioFontFields.customizations to RawValue.OrderedMap(StudioList(listOf(customization))),
            )
        val draft =
            fields.keys.fold(session.work.drafts.single()) { current, key ->
                StudioDraftPolicy.edit(current, FieldAddress(key), FieldValue.Present(fields.getValue(key)))
            }
        return ApplyRequest(session.copy(work = session.work.copy(drafts = StudioList(listOf(draft)))), 1)
    }

    private val noNativeFontLease =
        object : StudioApplyLease {
            override suspend fun qualifies() = true

            override suspend fun capture(owner: EffectOwner) = null

            override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

            override suspend fun release(accepted: StudioDocument?) = Unit
        }

    private fun initializeStudioStore(
        store: StudioAppearanceStore,
        initial: StudioDocument,
    ) {
        assertEquals(StoreLoad.Empty, store.load())
        assertEquals(JournalResult.Acknowledged, store.preserveSource(initial.header.migration))
        val first = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
        val initialized = assertIs<PrepareResult.Prepared>(store.prepare(-1, initial, first))
        assertIs<CommitResult.Committed>(store.commit(initialized.token, initial.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(initialized.token))
    }

    private suspend fun withColdFontJournal(
        scheme: EditorColorsScheme,
        process: StudioProcess,
        additionalSchemes: List<EditorColorsScheme> = emptyList(),
        verify: suspend (StudioAppearanceStore, StudioOwnerJournal, StudioOwnerWork) -> Unit,
    ) {
        StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
            val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
            val work =
                StudioOwnerWork(pending) { _, receipts ->
                    StudioFontRecovery.reattach(OPERATION_ID, receipts, process, fontEdt) {
                        FontSchemeCensus((listOf(scheme) + additionalSchemes).toTypedArray())
                    }
                }
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                verify(store, StudioOwnerJournal(store, io), work)
            }
        }
    }

    private suspend fun withFontJournal(
        owners: List<EffectOwner> = listOf(EffectOwner.FONT),
        check: suspend (StudioAppearanceStore, StudioOwnerJournal, StudioOwnerWork) -> Unit,
    ) {
        val initial = catalogTestDocument()
        val nextHeader = initial.header.copy(revision = 1, transactionId = OPERATION_ID.toString())
        val candidate = initial.copy(header = nextHeader)
        StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
            initializeStudioStore(store, initial)
            val applying = RecoveryPlan(StudioTarget.Global, StudioList(owners))
            assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, applying))
            val prepared = assertIs<StoreLoad.Recovering>(store.load()).journal
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                check(store, StudioOwnerJournal(store, io), StudioOwnerWork(prepared))
            }
        }
    }

    private suspend fun captureStudioFonts(
        scheme: EditorColorsScheme,
        observeSchemes: () -> FontSchemeCensus = { FontSchemeCensus(arrayOf(scheme)) },
    ): StudioFontFieldOperation {
        val targets =
            withContext(Dispatchers.EDT) {
                listOf(
                    StudioFontFieldTarget(
                        FontSurface.EDITOR,
                        setOf(FontPreferenceField.LIGATURES),
                        FontSurface.EDITOR.read(scheme).copy(ligatures = true, lineSpacing = 2f),
                    ),
                    StudioFontFieldTarget(
                        FontSurface.CONSOLE,
                        setOf(FontPreferenceField.SPACING),
                        FontSurface.CONSOLE.read(scheme).copy(lineSpacing = 1.5f),
                    ),
                )
            }
        return checkNotNull(StudioFontFieldOperation.capture(OPERATION_ID, SCHEME_ID, targets, fontEdt, observeSchemes))
    }

    private suspend fun studioScheme(id: UUID = SCHEME_ID): FailingFontScheme =
        withContext(Dispatchers.EDT) {
            failingScheme().apply { metaProperties.setProperty(FONT_OWNERSHIP_ID_KEY, id.toString()) }
        }

    private fun spacingChange(
        scheme: EditorColorsScheme,
        spacing: Float,
    ): FontFieldCheckpoint =
        checkNotNull(
            FontFieldCheckpoint.capture(
                scheme,
                FontSurface.EDITOR,
                FontPreferenceField.SPACING,
                FontSurface.EDITOR.read(scheme).copy(lineSpacing = spacing),
            ),
        )

    private fun FontSurface.read(scheme: EditorColorsScheme): FontData =
        (captureExact(scheme) as FontSnapshot.Explicit).preferences

    private fun scheme(): EditorColorsScheme =
        EditorColorsSchemeImpl(EditorColorsManager.getInstance().globalScheme).also(::initializeFonts)

    private fun failingScheme(): FailingFontScheme =
        FailingFontScheme(EditorColorsManager.getInstance().globalScheme).also(::initializeFonts)

    private fun initializeFonts(scheme: EditorColorsScheme) {
        with(scheme) {
            val familyNames = listOf("Dialog", "Unavailable fallback", "Monospaced")
            val baseline =
                FontData(
                    effectiveFamilies = familyNames,
                    families =
                        listOf(
                            FontFamily(familyNames[0], 16.5f),
                            FontFamily(familyNames[1], 0f),
                            FontFamily(familyNames[2], null),
                        ),
                    templateSize = 13.25f,
                    lineSpacing = 1.2f,
                    ligatures = false,
                    regularSubFamily = null,
                    boldSubFamily = null,
                )
            fontPreferences = baseline.toPreferences()
            val console =
                baseline.copy(
                    effectiveFamilies = listOf("Monospaced"),
                    families = listOf(FontFamily("Monospaced", 14.5f)),
                )
            consoleFontPreferences = console.toPreferences()
        }
    }

    private data class FontWriteBaseline(
        val original: FontSnapshot,
        val copies: Int,
    )

    private class FailingFontScheme(
        parent: EditorColorsScheme,
    ) : EditorColorsSchemeImpl(parent) {
        var failAfterCopy = false
        var failAfterConsoleCopy = false
        var failBeforeSpacing = false
        var failAfterAppFontRestore = false
        var afterCopy: (() -> Unit)? = null
        var copies = 0
            private set

        override fun setFontPreferences(preferences: FontPreferences) {
            if (failBeforeSpacing) {
                failBeforeSpacing = false
                val original = FontData.captureExact(fontPreferences)
                val target = FontData.captureExact(preferences)
                // The SDK copies families and ligatures before spacing and subfamilies.
                val partial =
                    target.copy(
                        lineSpacing = original.lineSpacing,
                        regularSubFamily = original.regularSubFamily,
                        boldSubFamily = original.boldSubFamily,
                    )
                super.setFontPreferences(partial.toPreferences())
                error("Font copy stopped before spacing")
            }
            super.setFontPreferences(preferences)
            copies++
            afterCopy?.invoke()
            if (failAfterCopy) {
                failAfterCopy = false
                error("Font setter lost its acknowledgement")
            }
        }

        override fun setUseAppFontPreferencesInEditor() {
            super.setUseAppFontPreferencesInEditor()
            if (failAfterAppFontRestore) {
                failAfterAppFontRestore = false
                error("App-font setter lost its acknowledgement")
            }
        }

        override fun setConsoleFontPreferences(preferences: FontPreferences) {
            super.setConsoleFontPreferences(preferences)
            if (failAfterConsoleCopy) {
                failAfterConsoleCopy = false
                error("Console font setter lost its acknowledgement")
            }
        }
    }

    private companion object {
        const val REQUESTED_CUSTOM_FAMILY = "Studio test custom font"
        val OPERATION_ID: UUID = UUID.fromString("798ec0a4-a367-4c99-a0c5-8e2d96c6cbd1")
        val SCHEME_ID: UUID = UUID.fromString("78a26648-7705-432b-8196-f572e6f3d792")
    }
}
