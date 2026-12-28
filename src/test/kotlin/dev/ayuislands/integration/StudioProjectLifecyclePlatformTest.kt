package dev.ayuislands.integration

import com.intellij.ide.ui.LafManager
import com.intellij.ide.ui.LafManagerListener
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.WindowManager
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.UIUtil
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.color.ProjectIconAccentExtractor
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.accent.toolbar.QuickSwitcherPopup
import dev.ayuislands.accent.toolbar.QuickSwitcherProfilesSection
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.LicenseRecheckScheduler
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.rotation.RotationOutput
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.studio.StudioApplicationLifetime
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioBootstrap
import dev.ayuislands.studio.StudioBootstrapResult
import dev.ayuislands.studio.StudioPlatformApplication
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.createApplyLeases
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.SessionAvailability
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.StudioSyntaxEdit
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioFiles
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.persistence.StudioStateCodec
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.StudioPlatformFocus
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAcceptancePlanner
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioOwnerOperation
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioSyntaxEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioAccentSection
import dev.ayuislands.studio.ui.StudioNativeSettings
import dev.ayuislands.studio.ui.migrationRecoverySettings
import dev.ayuislands.syntax.FontStyleOverride
import dev.ayuislands.syntax.PrimitiveCategory
import dev.ayuislands.syntax.SyntaxIntensityService
import dev.ayuislands.syntax.SyntaxPreset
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertAll
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Frame
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.AWTEventListenerProxy
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JMenu
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.JToggleButton
import javax.swing.UIManager
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.test.assertContains
import kotlin.test.assertIs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class StudioProjectLifecyclePlatformTest : BasePlatformTestCase() {
    private class PeerWindow(
        val project: Project,
    ) {
        val frame = mockk<JFrame>()
        val observationFailure = AtomicReference<CompletableDeferred<Unit>?>(null)
        val nextEntitlementRead = AtomicReference<CompletableDeferred<Unit>?>(null)
        val rejectNextApply = AtomicBoolean(false)
        val nextFocusRelease = AtomicReference<(suspend () -> Unit)?>(null)

        fun onEntitlementRead() {
            observationFailure.getAndSet(null)?.let {
                it.complete(Unit)
                error("Transient native observation failure")
            }
            nextEntitlementRead.getAndSet(null)?.complete(Unit)
        }
    }

    override fun runInDispatchThread(): Boolean = false

    fun testStudioApplicationLifetimeReleasesItsStoreOnCancellation(): Unit =
        runBlocking {
            val application = ApplicationManager.getApplication()
            val service = application.getService(StudioService::class.java)
            assertSame(service, application.getService(StudioService::class.java))
            val retained = service.application
            assertSame(retained, service.application)
            val config = createTempDirectory("ayu-studio-service")
            mockkStatic(::resolveActiveProject)
            try {
                every { resolveActiveProject() } returns null
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val storage = StudioPlatformStorage(io, config)
                    val lifetime = Job(coroutineContext[Job])
                    val peerLifetime = Job(coroutineContext[Job])
                    try {
                        val scope = CoroutineScope(coroutineContext + lifetime)
                        val studio = StudioApplicationLifetime(scope, storage) { null }
                        assertNull(studio.platform.studio.confirmedDocument())
                        withContext(Dispatchers.EDT) { assertNull(studio.quickSwitcherAccent()) }
                        val template = withContext(Dispatchers.EDT) { ProjectManager.getInstance().defaultProject }
                        assertEquals(
                            Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE),
                            studio.startProject(template),
                        )
                        assertFalse(Files.exists(config.resolve("ayu-islands/studio")))

                        val ready = assertIs<StudioApplicationState.Ready>(studio.open())
                        val directory = config.resolve("ayu-islands/studio").toFile()
                        assertTrue(directory.setWritable(false))
                        try {
                            assertEquals(Submission.StoreUnavailable(StoreIssue.IO), studio.startProject(project))
                        } finally {
                            assertTrue(directory.setWritable(true))
                        }
                        assertTrue(checkNotNull(ready.document).currents.projects.isEmpty())
                        assertNotNull(
                            studio.openSettings(
                                AyuVariant.MIRAGE,
                                SettingsOpenContext(project, activeFile = null),
                                createAccentSection = { _, _ -> error("The test only opens the Settings adapter") },
                                openCommunityLink = {},
                            ),
                        )
                        val accepted = checkNotNull(ready.document)
                        val projects = accepted.currents.projects
                        assertEquals(project.name, projects.single().displayName)
                        assertSame(ready, studio.open())
                        assertEquals(accepted, ready.document)
                        val repeatOpen = studio.startProject(project)
                        val reopenedProject = assertIs<Submission.Admitted<StudioDocument>>(repeatOpen).result
                        assertEquals(accepted.header, reopenedProject.header)
                        assertEquals(accepted.currents, reopenedProject.currents)
                        verifyQuickSwitcherHost(studio, accepted)

                        val peerScope = CoroutineScope(coroutineContext + peerLifetime)
                        val peer = StudioApplicationLifetime(peerScope, storage) { null }
                        assertEquals(Submission.Blocked(AcceptanceBlock.READ_ONLY), peer.startProject(project))
                        val unavailable = assertIs<StudioApplicationState.Unavailable>(peer.open())
                        val readOnly = assertIs<StudioBootstrapResult.ReadOnly>(unavailable.reason)
                        assertEquals(StoreIssue.LOCKED, readOnly.state.issue)

                        lifetime.cancelAndJoin()
                        assertNull(studio.platform.studio.confirmedDocument())
                        prepareInterruptedBackgroundApply(storage, accepted)
                        val recovered = assertIs<Submission.Admitted<StudioDocument>>(peer.startProject(project))
                        assertEquals(accepted, recovered.result)
                        val settings =
                            peer.openSettings(
                                AyuVariant.MIRAGE,
                                SettingsOpenContext(project, activeFile = null),
                                createAccentSection = { _, _ -> error("The test only opens the Settings adapter") },
                                openCommunityLink = {},
                            )
                        assertNotNull(settings)
                        val reopened = assertIs<StudioApplicationState.Ready>(peer.open())
                        assertEquals(accepted, reopened.document)
                    } finally {
                        lifetime.cancelAndJoin()
                        peerLifetime.cancelAndJoin()
                    }
                }
            } finally {
                unmockkStatic(::resolveActiveProject)
                config.toFile().deleteRecursively()
            }
        }

    fun testQuickSwitcherUsesMigratedExternalSupport() = verifyExternalQuickSwitcher(enabled = true)

    fun testQuickSwitcherPreservesMigratedExternalOptOut() = verifyExternalQuickSwitcher(enabled = false)

    private fun verifyExternalQuickSwitcher(enabled: Boolean): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-external-switcher")
            val lifetime = Job(coroutineContext[Job])
            val externalColor = "#40C1B2"
            val context = AccentContext.External
            val anchor = mockk<JLabel> { every { isShowing } returns true }
            val opened = CompletableDeferred<QuickSwitcherProfilesSection>()
            mockkStatic(::resolveActiveProject)
            mockkObject(AyuLaf, QuickSwitcherPopup)
            try {
                ApplicationManager.getApplication().replaceService(
                    LicenseRecheckScheduler::class.java,
                    mockk<LicenseRecheckScheduler>(relaxUnitFun = true),
                    testRootDisposable,
                )
                every { resolveActiveProject() } returns null
                every { AyuLaf.currentThemeName(any()) } returns "External Theme"
                every { QuickSwitcherPopup.showStudio(anchor, context, any(), LicenseEntitlement.LICENSED) } answers {
                    assertTrue(opened.complete(thirdArg()))
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    try {
                        withContext(io) {
                            val options = Files.createDirectory(config.resolve("options"))
                            Files.writeString(
                                options.resolve("ayuIslands.xml"),
                                """
                                <application><component name="AyuIslandsSettings">
                                    <option name="externalThemeEnhancementsEnabled" value="true" />
                                    <option name="externalThemeQuickSwitcherEnabled" value="$enabled" />
                                    <option name="externalThemeAccentSource" value="MANUAL" />
                                    <option name="externalThemeAccent" value="$externalColor" />
                                </component></application>
                                """.trimIndent(),
                            )
                        }
                        val scope = CoroutineScope(coroutineContext + lifetime)
                        val studio = StudioApplicationLifetime(scope, StudioPlatformStorage(io, config)) { true }
                        assertIs<StudioApplicationState.Ready>(studio.open())
                        if (!enabled) {
                            withContext(Dispatchers.EDT) { assertNull(studio.quickSwitcherContext()) }
                            return@use
                        }
                        withContext(Dispatchers.EDT) { studio.showQuickSwitcher(anchor) }
                        val profiles = withTimeout(5.seconds) { opened.await() }
                        withContext(Dispatchers.EDT) {
                            try {
                                assertFalse(profiles.canPinAccent)
                                assertTrue(profiles.canReadAccent(context))
                                assertEquals(externalColor, profiles.confirmedAccent(context)?.winner?.hex)
                                every { resolveActiveProject() } returns project
                                assertNull(studio.pinQuickSwitcherAccent())
                            } finally {
                                every { resolveActiveProject() } returns null
                                profiles.close()
                            }
                        }
                    } finally {
                        lifetime.cancelAndJoin()
                    }
                }
            } finally {
                unmockkObject(QuickSwitcherPopup, AyuLaf)
                unmockkStatic(::resolveActiveProject)
                config.toFile().deleteRecursively()
            }
        }

    fun testToolbarAccentAndPinCommandsUseTheOpeningProject(): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-toolbar-pin")
            val lifetime = Job(coroutineContext[Job])
            val license = AtomicReference<Boolean?>(true)
            mockkStatic(::resolveActiveProject)
            mockkObject(AyuLaf)
            try {
                every { AyuLaf.currentThemeName(any()) } returns "Ayu Mirage"
                withContext(Dispatchers.EDT) {
                    every { resolveActiveProject() } returns null
                    isolateLifecycleEditor(testRootDisposable)
                    ApplicationManager.getApplication().replaceService(
                        LicenseRecheckScheduler::class.java,
                        mockk<LicenseRecheckScheduler>(relaxUnitFun = true),
                        testRootDisposable,
                    )
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    try {
                        val scope = CoroutineScope(coroutineContext + lifetime)
                        val studio = StudioApplicationLifetime(scope, StudioPlatformStorage(io, config), license::get)
                        withContext(Dispatchers.EDT) {
                            studio.changeQuickSwitcherAccent { _, _ -> error("Accent changes require loaded settings") }
                        }
                        val ready = assertIs<StudioApplicationState.Ready>(studio.open())
                        assertIs<Submission.Admitted<StudioDocument>>(studio.startProject(project))
                        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
                        studio.platform.projectActivated()
                        studio.licenseChanged()
                        withTimeout(5.seconds) {
                            while (ready.document?.runtime?.confirmedEntitlement() != LicenseEntitlement.LICENSED) {
                                delay(10.milliseconds)
                            }
                        }
                        val key = withContext(io) { checkNotNull(AccentResolver.projectKey(project)) }
                        mockkStatic(Notifications.Bus::class)
                        try {
                            every { Notifications.Bus.notify(any<Notification>(), isNull<Project>()) } answers { }
                            verifyToolbarAccentChange(studio)
                            verifyToolbarProjectPins(studio, ready, key, license)
                            verifyUnavailableToolbarAccent(studio, ready)
                        } finally {
                            unmockkStatic(Notifications.Bus::class)
                        }
                    } finally {
                        lifetime.cancelAndJoin()
                        withContext(Dispatchers.EDT) { uiDefaultsOwner.restore(AccentUiKeys.managed) }
                    }
                }
            } finally {
                unmockkObject(AyuLaf)
                unmockkStatic(::resolveActiveProject)
                config.toFile().deleteRecursively()
            }
        }

    private suspend fun verifyToolbarAccentChange(studio: StudioApplicationLifetime) =
        withContext(Dispatchers.EDT) {
            val previous = checkNotNull(studio.quickSwitcherAccent()).hex
            val selected = AccentHex.unsafeOf(if (previous == "#547EAE") "#6EAA55" else "#547EAE")
            studio.changeQuickSwitcherAccent { context, accent ->
                assertEquals(AccentContext.Ayu(AyuVariant.MIRAGE), context)
                assertEquals(previous, accent?.value)
                selected
            }

            withTimeout(10.seconds) {
                while (studio.quickSwitcherAccent()?.hex != selected.value) {
                    delay(10.milliseconds)
                }
            }
        }

    private suspend fun verifyToolbarProjectPins(
        studio: StudioApplicationLifetime,
        ready: StudioApplicationState.Ready,
        key: String,
        license: AtomicReference<Boolean?>,
    ) = withContext(Dispatchers.EDT) {
        val initialAccent = checkNotNull(studio.quickSwitcherAccent())
        val accepted = AtomicReference<ResolvedAccent>()
        checkNotNull(studio.pinQuickSwitcherAccent(accepted::set)).join()
        assertEquals(ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, initialAccent.hex), accepted.get())
        val pinned = checkNotNull(ready.document)
        val mappings = StudioMappingsSnapshot(pinned.shared.mappings, emptyList())
        assertEquals(initialAccent.hex, mappings.projectAccent(key))
        assertEquals(project.name, mappings.projectDisplayName(key))

        accepted.set(null)
        assertEquals(Submission.NoChanges, checkNotNull(studio.pinQuickSwitcherAccent(accepted::set)).await())
        assertNull(accepted.get())
        assertEquals(pinned, ready.document)

        verify(exactly = 0) { Notifications.Bus.notify(any<Notification>(), isNull<Project>()) }
        val stale = checkNotNull(studio.toggleQuickSwitcherPin(accepted::set))
        studio.changeQuickSwitcherAccent { _, _ -> error("The opening project is no longer active") }
        every { resolveActiveProject() } returns null
        assertIs<Submission.Blocked>(stale.await())
        assertNull(accepted.get())
        assertEquals(pinned, ready.document)
        assertNull(studio.pinQuickSwitcherAccent())

        every { resolveActiveProject() } returns project
        val changedTheme = checkNotNull(studio.toggleQuickSwitcherPin(accepted::set))
        every { AyuLaf.currentThemeName(any()) } returns "Ayu Dark"
        changedTheme.await()
        assertNull(accepted.get())
        assertEquals(pinned, ready.document)

        every { AyuLaf.currentThemeName(any()) } returns "Ayu Mirage"
        license.set(false)
        assertEquals(Submission.NoChanges, checkNotNull(studio.pinQuickSwitcherAccent()).await())
        assertEquals(pinned, ready.document)

        val unknownLicense = checkNotNull(studio.toggleQuickSwitcherPin(accepted::set))
        license.set(null)
        studio.changeQuickSwitcherAccent { _, _ -> error("Accent changes require confirmed entitlement") }
        unknownLicense.await()
        assertNull(accepted.get())
        assertEquals(pinned, ready.document)

        license.set(true)
        checkNotNull(studio.toggleQuickSwitcherPin(accepted::set)).join()
        assertEquals(initialAccent, accepted.get())
        val unpinned = StudioMappingsSnapshot(checkNotNull(ready.document).shared.mappings, emptyList())
        assertNull(unpinned.projectAccent(key))
        assertNull(unpinned.projectDisplayName(key))
        verify(exactly = 4) {
            Notifications.Bus.notify(
                match<Notification> { it.type == NotificationType.WARNING && it.content.isNotBlank() },
                isNull<Project>(),
            )
        }
    }

    private suspend fun verifyUnavailableToolbarAccent(
        studio: StudioApplicationLifetime,
        ready: StudioApplicationState.Ready,
    ) = withContext(Dispatchers.EDT) {
        val confirmed = checkNotNull(ready.document)
        val warning = CompletableDeferred<Notification>()
        every { Notifications.Bus.notify(any<Notification>(), isNull<Project>()) } answers {
            warning.complete(firstArg())
        }

        studio.changeQuickSwitcherAccent { _, _ -> null }

        val rejection = withTimeout(5.seconds) { warning.await() }
        assertEquals(NotificationType.WARNING, rejection.type)
        assertEquals("Accent could not be applied", rejection.content)
        assertEquals(confirmed, ready.document)
        verify(exactly = 1) {
            Notifications.Bus.notify(match<Notification> { it.content == rejection.content }, isNull<Project>())
        }
    }

    private suspend fun verifyQuickSwitcherHost(
        studio: StudioApplicationLifetime,
        accepted: StudioDocument,
    ) {
        val accentContext = AccentContext.Ayu(AyuVariant.MIRAGE)
        val anchor = mockk<JLabel> { every { isShowing } returns true }
        val hiddenAnchor = mockk<JLabel> { every { isShowing } returns false }
        val opened = CompletableDeferred<QuickSwitcherProfilesSection>()
        val settings = mockk<ShowSettingsUtil>(relaxed = true)
        mockkObject(AyuLaf, QuickSwitcherPopup)
        mockkStatic(ShowSettingsUtil::class)
        try {
            every { ShowSettingsUtil.getInstance() } returns settings
            every { QuickSwitcherPopup.showStudio(anchor, accentContext, any(), LicenseEntitlement.UNKNOWN) } answers {
                assertTrue(ApplicationManager.getApplication().isDispatchThread)
                assertTrue(opened.complete(thirdArg()))
            }
            withContext(Dispatchers.EDT) {
                every { resolveActiveProject() } returns project
                every { AyuLaf.currentThemeName(any()) } returns "External Theme"
                studio.showQuickSwitcher(anchor)
                every { AyuLaf.currentThemeName(any()) } returns "Ayu Mirage"
                assertNull(studio.quickSwitcherAccent())
                assertNull(studio.pinQuickSwitcherAccent())
                studio.showQuickSwitcher(hiddenAnchor)
                studio.showQuickSwitcher(anchor)
            }
            val profiles = withTimeout(5.seconds) { opened.await() }
            verifyQuickSwitcherPinThread(profiles, accentContext)
            withContext(Dispatchers.EDT) {
                try {
                    val appearance =
                        accepted.currents.projects
                            .single()
                            .current.appearance
                    val color = StudioAccentEditing.sample(appearance, AyuVariant.MIRAGE).value
                    assertTrue(profiles.canPinAccent)
                    assertEquals(color, profiles.confirmedAccent(accentContext)?.winner?.hex)
                    val openSettings =
                        UIUtil
                            .uiTraverser(profiles.component)
                            .filter(JButton::class.java)
                            .single { it.text == "Open settings…" }
                    openSettings.doClick()
                    verify(exactly = 1) { settings.showSettingsDialog(project, "Ayu Islands") }
                    every { resolveActiveProject() } returns null
                    assertFalse(profiles.canReadAccent(accentContext))
                    assertNull(profiles.confirmedAccent(accentContext))
                } finally {
                    profiles.close()
                }
            }
            assertEquals(accepted, studio.platform.studio.confirmedDocument())
            verify(exactly = 1) { QuickSwitcherPopup.showStudio(any(), any(), any(), any()) }
        } finally {
            unmockkStatic(ShowSettingsUtil::class)
            unmockkObject(QuickSwitcherPopup, AyuLaf)
            every { resolveActiveProject() } returns null
        }
    }

    private suspend fun verifyQuickSwitcherPinThread(
        profiles: QuickSwitcherProfilesSection,
        accentContext: AccentContext.Ayu,
    ) {
        val offEdtRead = AtomicBoolean(false)
        val settled = CompletableDeferred<Unit>()
        val application = ApplicationManager.getApplication()
        withContext(Dispatchers.EDT) {
            every { resolveActiveProject() } answers {
                if (!application.isDispatchThread) offEdtRead.set(true)
                project
            }
            var queued = false
            profiles.bindAccentControls(
                updateEnabled = { enabled ->
                    if (!enabled) queued = true
                    if (enabled && queued) settled.complete(Unit)
                },
                refresh = {},
            )
            profiles.toggleProjectPin(accentContext)
            assertTrue(queued)
        }
        withTimeout(5.seconds) { settled.await() }
        assertFalse("Native Pin must revalidate the opening project's focus on the EDT", offEdtRead.get())
    }

    private suspend fun prepareInterruptedBackgroundApply(
        storage: StudioPlatformStorage,
        accepted: StudioDocument,
    ) {
        val targets = StudioPlatformTargets(ioDispatcher = storage.ioDispatcher, focusedProject = { null })
        val target = checkNotNull(targets.observeProjectInstance(project))
        val operation = UUID.randomUUID()
        val request = syntaxRequest(accepted, target, FontStyleOverride.BOLD, operation)
        val plan = planApply(request, accepted, target, operation)
        assertTrue(plan.route.owners.isEmpty())
        withContext(storage.ioDispatcher) {
            StudioAppearanceStore(openStudioFiles(storage.directory.resolve("ayu-islands/studio"))).use { store ->
                assertEquals(accepted, assertIs<StoreLoad.Ready>(store.load()).document)
                assertIs<PrepareResult.Prepared>(store.prepare(plan))
            }
        }
    }

    fun testFocusRestoresEachOpenProjectsAcceptedSyntax(): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                verifyProjectActivation(io, this)
            }
        }

    private suspend fun verifyProjectActivation(
        io: CoroutineDispatcher,
        scope: CoroutineScope,
    ) {
        val config = withContext(io) { createTempDirectory("ayu-studio-focus") }
        val lifetime = Disposer.newDisposable("Studio focus fixture")
        mockkStatic(::resolveActiveProject)
        mockkObject(AyuVariant.Companion)
        try {
            val peerDirectory = config.resolve("peer")
            withContext(io) {
                val options = Files.createDirectory(config.resolve("options"))
                Files.writeString(
                    options.resolve("ayuIslands.xml"),
                    """
                    <application><component name="AyuIslandsSettings">
                        <option name="projectIconAccentEnabled" value="true" />
                    </component></application>
                    """.trimIndent(),
                )
                Files.createDirectories(peerDirectory.resolve(Project.DIRECTORY_STORE_FOLDER))
            }
            val peerLifetime = Disposer.newDisposable(lifetime, "Studio peer project")
            val peer = PeerWindow(PlatformTestUtil.loadAndOpenProject(peerDirectory, peerLifetime))
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE
            withContext(Dispatchers.EDT) {
                assertTrue(ProjectManager.getInstance().openProjects.any { it === project })
                assertTrue(ProjectManager.getInstance().openProjects.any { it === peer.project })
                every { resolveActiveProject() } returns project
                isolateLifecycleEditor(testRootDisposable)
            }
            val scheduler = Executors.newSingleThreadScheduledExecutor()
            try {
                val rotation =
                    StudioRotationBindings(
                        scope = scope,
                        clock = { ClockSample(System.currentTimeMillis(), System.nanoTime()) },
                        scheduler = scheduler,
                        reportFault = { error("Unexpected rotation fault: $it") },
                    )
                val platform = focusApplication(StudioPlatformStorage(io, config), rotation, peer)
                val listeners = windowListeners()
                try {
                    assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project))
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    val current = checkNotNull(ready.document)
                    val focused = checkNotNull(StudioPlatformTargets(ioDispatcher = io).focusedTarget())
                    assertTrue(
                        current.runtime.rotation
                            ?.owner
                            ?.target != focused,
                    )
                    assertEquals(ready, platform.open(scope))
                    val watcher = (windowListeners() - listeners.toSet()).single()
                    val initialFocus = awaitRotationOwner(ready, focused)
                    assertEquals(current.currents, checkNotNull(initialFocus).currents)
                    assertEquals(ready, platform.open(scope, retry = true))
                    assertEquals(listOf(watcher), windowListeners() - listeners.toSet())
                    verifyActiveProjectAdmission(platform, ready, io, peer.project)
                    withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
                    verifyFocusRoundTrip(platform, ready, io, peer, watcher)
                    verifyClosingPeerKeepsGlobal(platform, ready, io, peer, peerLifetime)
                    verifyThemeNotification(platform, ready, peer)
                    verifyProjectDuringStartup(ready, io)
                    verifyDeferredAppearance(ready, io)
                    verifyQueuedLanguageRefresh(platform, peer)
                } finally {
                    try {
                        platform.close()
                    } finally {
                        withContext(Dispatchers.EDT) { uiDefaultsOwner.restore(AccentUiKeys.managed) }
                    }
                }
                platform.close()
                assertEquals(listeners.toSet(), windowListeners().toSet())
                assertNull("Closed Studio must release its confirmed state", platform.studio.confirmedDocument())
                assertEquals(Submission.Blocked(AcceptanceBlock.READ_ONLY), platform.projectActivated())
            } finally {
                scheduler.shutdownNow()
            }
        } finally {
            unmockkObject(AyuVariant.Companion)
            unmockkStatic(::resolveActiveProject)
            try {
                Disposer.dispose(lifetime)
            } finally {
                withContext(io) { config.toFile().deleteRecursively() }
            }
        }
    }

    private suspend fun verifyClosingPeerKeepsGlobal(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        io: CoroutineDispatcher,
        peer: PeerWindow,
        peerLifetime: Disposable,
    ) {
        val before = checkNotNull(ready.document)
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns peer.project }
        assertIs<Submission.Admitted<ApplyExecution>>(platform.projectActivated())

        val peerIsOpen = AtomicBoolean(true)
        val targets =
            StudioPlatformTargets(
                ioDispatcher = io,
                openProjects = {
                    ProjectManager.getInstance().openProjects.filter { it !== peer.project || peerIsOpen.get() }
                },
            )
        val document = checkNotNull(ready.document)
        val operation = UUID.randomUUID()
        val observed = checkNotNull(targets.observeProjectInstance(peer.project))
        val request = syntaxRequest(document, observed, FontStyleOverride.BOLD, operation)

        suspend fun leaseForPeer(): StudioApplyLease {
            val target = checkNotNull(targets.observeProjectInstance(peer.project))
            return targets.createApplyLeases().acquire(planApply(request, document, target, operation))
        }

        val activeLease = leaseForPeer()
        assertTrue(activeLease.qualifies())
        assertTrue(activeLease.qualifiesPublication())
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
        assertFalse(activeLease.qualifies())
        val inactiveLease = leaseForPeer()
        assertTrue(inactiveLease.qualifies())
        assertTrue(inactiveLease.qualifiesPublication())
        peerIsOpen.set(false)
        assertFalse(peer.project.isDisposed)
        assertFalse(inactiveLease.qualifiesPublication())
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns peer.project }
        Disposer.dispose(peerLifetime)
        assertFalse(inactiveLease.qualifies())
        assertFalse(inactiveLease.qualifiesPublication())
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
        val after = assertIs<Submission.Admitted<ApplyExecution>>(platform.projectActivated()).result
        val current = assertIs<ApplySettlement.Accepted>(after.settlement).document
        assertEquals(before.currents, current.currents)
        assertEquals(before.runtime.effectiveContinuation, current.runtime.effectiveContinuation)
    }

    private suspend fun verifyThemeNotification(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        peer: PeerWindow,
    ) {
        assertEquals(ready, platform.studio.retry())
        val before = checkNotNull(ready.document)
        val refreshed = CompletableDeferred<Unit>()
        withContext(Dispatchers.EDT) {
            val manager = LafManager.getInstance()
            val bus = ApplicationManager.getApplication().messageBus
            peer.nextEntitlementRead.set(refreshed)
            mockkObject(AyuLaf) {
                every { AyuLaf.ownsThemeChange(manager) } returns true
                bus.syncPublisher(LafManagerListener.TOPIC).lookAndFeelChanged(manager)
            }
        }
        withTimeout(5.seconds) { refreshed.await() }
        assertEquals(before.currents, ready.document?.currents)

        val expectedAccent =
            withContext(Dispatchers.EDT) {
                val key = "Button.default.startBackground"
                val expected = checkNotNull(UIManager.getColor(key))
                uiDefaultsOwner.restore(AccentUiKeys.managed)
                assertTrue("Native theme reload should remove the applied accent", expected != UIManager.getColor(key))
                val manager = LafManager.getInstance()
                peer.rejectNextApply.set(true)
                mockkObject(AyuLaf) {
                    every { AyuLaf.ownsThemeChange(manager) } returns false
                    ApplicationManager
                        .getApplication()
                        .messageBus
                        .syncPublisher(LafManagerListener.TOPIC)
                        .lookAndFeelChanged(manager)
                }
                expected
            }
        val reapplied =
            withTimeoutOrNull(5.seconds) {
                while (checkNotNull(ready.document).header.revision == before.header.revision) delay(10.milliseconds)
                ready.document
            }
        assertNotNull("A native theme change must recover after the first appearance lease is lost", reapplied)
        val after = checkNotNull(reapplied)
        assertEquals(before.currents, after.currents)
        assertEquals(before.shared, after.shared)
        assertEquals(before.sessions, after.sessions)
        assertEquals(before.runtime.rotation, after.runtime.rotation)
        withContext(Dispatchers.EDT) {
            val actualAccent = UIManager.getColor("Button.default.startBackground")
            kotlin.test.assertEquals(expected = expectedAccent, actual = actualAccent)
        }
    }

    private suspend fun verifyProjectDuringStartup(
        ready: StudioApplicationState.Ready,
        io: CoroutineDispatcher,
    ) {
        val active = AtomicReference<Project?>(null)
        val projects = AtomicReference(emptyList<Project>())
        val targets =
            StudioPlatformTargets(
                ioDispatcher = io,
                openProjects = projects::get,
                focusedProject = active::get,
            )
        val entitlement = AtomicReference(LicenseEntitlement.UNKNOWN)
        val focus = StudioPlatformFocus(targets) { entitlement.get() }
        val before = checkNotNull(ready.document)
        assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.REAPPLY_APPEARANCE))
        assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.SYSTEM_APPEARANCE))
        projects.set(listOf(project))
        active.set(project)
        assertEquals(Submission.NoChanges, focus.activate(ready))
        assertEquals(before, ready.document)
        assertTrue(focus.hasPendingStartupAppearance())

        // The license can arrive after the window that requested the refresh loses focus.
        active.set(null)
        entitlement.set(LicenseEntitlement.LICENSED)
        val windowEvent = StudioPlatformFocus.Activation.WINDOW_EVENT
        val unavailable = Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        assertEquals(unavailable, focus.activate(ready, windowEvent))
        assertEquals(before, ready.document)
        assertTrue(focus.hasPendingStartupAppearance())

        // An empty project list between windows is not evidence of a Welcome screen.
        projects.set(emptyList())
        assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.SYSTEM_APPEARANCE))
        assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.REAPPLY_APPEARANCE))
        assertEquals(before, ready.document)
        assertTrue(focus.hasPendingStartupAppearance())

        projects.set(listOf(project))
        active.set(project)
        val resumed = assertIs<Submission.Admitted<ApplyExecution>>(focus.activate(ready))
        assertIs<ApplySettlement.Accepted>(resumed.result.settlement)
        assertNotNull(focus.acceptedContext(project))
        assertFalse(focus.hasPendingStartupAppearance())

        projects.set(emptyList())
        assertNull(focus.acceptedContext(project))
        assertEquals(unavailable, focus.activate(ready, windowEvent))
    }

    private suspend fun verifyDeferredAppearance(
        ready: StudioApplicationState.Ready,
        io: CoroutineDispatcher,
    ) = coroutineScope {
        val activeProject = AtomicReference<Project?>(null)
        val targets = StudioPlatformTargets(ioDispatcher = io, focusedProject = activeProject::get)
        val focus = StudioPlatformFocus(targets) { LicenseEntitlement.LICENSED }
        val expectedAccent =
            withContext(Dispatchers.EDT) {
                val expected = checkNotNull(UIManager.getColor("Button.default.startBackground"))
                uiDefaultsOwner.restore(AccentUiKeys.managed)
                expected
            }
        assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.REAPPLY_APPEARANCE))
        activeProject.set(project)

        val activation = focus.activate(ready)
        val execution =
            assertIs<Submission.Admitted<ApplyExecution>>(activation, "Focus must resume the deferred refresh")
        assertIs<ApplySettlement.Accepted>(execution.result.settlement)
        assertEquals(Submission.NoChanges, focus.activate(ready))
        activeProject.set(null)
        assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.SYSTEM_APPEARANCE))
        assertTrue(focus.shouldReapply(StudioPlatformFocus.Activation.FOCUSED_PROJECT))
        assertFalse(focus.hasPendingStartupAppearance())
        activeProject.set(project)
        assertEquals(Submission.NoChanges, focus.activate(ready))
        withContext(Dispatchers.EDT) {
            val actualAccent = UIManager.getColor("Button.default.startBackground")
            kotlin.test.assertEquals(expected = expectedAccent, actual = actualAccent)
        }

        activeProject.set(null)
        assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.SYSTEM_APPEARANCE))
        val refreshed = CompletableDeferred<Submission<ApplyExecution>>()
        val watcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                focus.watch(
                    activate = {
                        val submission = focus.activate(ready, StudioPlatformFocus.Activation.WINDOW_EVENT)
                        refreshed.complete(submission)
                    },
                    refreshRotation = {},
                    reapplyAppearance = {},
                    syncAppearance = {},
                )
            }
        try {
            withContext(Dispatchers.EDT) {
                activeProject.set(project)
                focus.requestActivation(project, reapplyAppearance = true)
            }
            val resumed = withTimeout(5.seconds) { refreshed.await() }
            val applied =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    resumed,
                    "A deferred System notification must not consume the requested accent refresh",
                )
            assertIs<ApplySettlement.Accepted>(applied.result.settlement)
        } finally {
            watcher.cancelAndJoin()
        }
    }

    private fun focusApplication(
        storage: StudioPlatformStorage,
        rotation: StudioRotationBindings,
        peer: PeerWindow,
    ): StudioPlatformApplication =
        createStudioPlatformApplication(
            storage = storage,
            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 0) },
            observeEntitlement = {
                peer.onEntitlementRead()
                LicenseEntitlement.LICENSED
            },
            applyLeases =
                StudioApplyLeases(
                    acquire = { plan ->
                        object : StudioApplyLease {
                            override suspend fun qualifies(): Boolean = !peer.rejectNextApply.getAndSet(false)

                            override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? = null

                            override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState =
                                candidate.runtime

                            override suspend fun release(accepted: StudioDocument?) {
                                if (plan.trigger == AcceptanceTrigger.FOCUS_HANDOFF && accepted != null) {
                                    peer.nextFocusRelease.getAndSet(null)?.invoke()
                                }
                            }
                        }
                    },
                    recover = { _, _ -> null },
                ),
            rotationBindings = rotation,
        )

    private suspend fun verifyQueuedLanguageRefresh(
        platform: StudioPlatformApplication,
        peer: PeerWindow,
    ) {
        val firstSettling = CompletableDeferred<Unit>()
        val finishFirst = CompletableDeferred<Unit>()
        val secondSettling = CompletableDeferred<Unit>()
        try {
            withContext(Dispatchers.EDT) {
                peer.nextFocusRelease.set {
                    firstSettling.complete(Unit)
                    finishFirst.await()
                }
                platform.refreshLanguageAccent(project)
            }
            withTimeout(5.seconds) { firstSettling.await() }
            withContext(Dispatchers.EDT) {
                peer.nextFocusRelease.set { secondSettling.complete(Unit) }
                platform.refreshLanguageAccent(project)
            }
            finishFirst.complete(Unit)
            val refreshed = withTimeoutOrNull(5.seconds) { secondSettling.await() }
            assertNotNull("A newer language refresh must survive the previous Apply settlement", refreshed)
        } finally {
            finishFirst.complete(Unit)
            peer.nextFocusRelease.set(null)
        }
    }

    private suspend fun verifyActiveProjectAdmission(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        io: CoroutineDispatcher,
        peer: Project,
    ) {
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns peer }
        val target = checkNotNull(StudioPlatformTargets(ioDispatcher = io).focusedTarget())
        assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE), platform.projectActivated())
        assertNull(platform.observeNativeEntitlement(peer) { error("Unaccepted project must not read the license") })
        val opened = assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(peer)).result
        val accepted = awaitRotationOwner(ready, target)
        assertNotNull("First admission should restore its already focused project", accepted)
        assertEquals(opened.currents, checkNotNull(accepted).currents)

        platform.projectActivated()
        val observation = checkNotNull(platform.observeNativeEntitlement(peer) { true })
        assertEquals(target, observation.target.target)
        assertEquals(true, observation.rawLicense)
        val refreshed =
            assertIs<Submission.Admitted<ApplyExecution>>(
                platform.refreshEntitlement { platform.observeNativeEntitlement(peer) { true } },
            )
        val settlement = assertIs<ApplySettlement.Accepted>(refreshed.result.settlement)
        assertEquals(LicenseEntitlement.LICENSED, settlement.document.runtime.confirmedEntitlement())
        verifyFocusedProjectIcon(platform, target, peer, io)
        assertNull(platform.observeNativeEntitlement(null) { error("Global target must wait for project closure") })
        val background =
            platform.observeNativeEntitlement(project) {
                error("Background project must not read the license")
            }
        assertNull(background)
    }

    private suspend fun verifyFocusedProjectIcon(
        platform: StudioPlatformApplication,
        target: StudioTarget.Project,
        peer: Project,
        io: CoroutineDispatcher,
    ) {
        val buttonKey = "Button.default.startBackground"
        val accent =
            withContext(io) {
                val icon = Path.of(target.key.value, Project.DIRECTORY_STORE_FOLDER, "icon.png").toFile()
                val image = BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)
                val pixels = IntArray(4) { AccentHex.unsafeOf("#F07178").toColor().rgb }
                image.setRGB(0, 0, 2, 2, pixels, 0, 2)
                assertTrue(ImageIO.write(image, "png", icon))
                checkNotNull(ProjectIconAccentExtractor.extract(icon))
            }
        val before = withContext(Dispatchers.EDT) { UIManager.getColor(buttonKey) }
        assertTrue("The new icon must change the focused accent", before != accent.toColor())
        val opened = assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(peer)).result
        val mappings = checkNotNull(StudioLegacyProjection.project(opened, target)).mappings
        assertEquals(accent.value, mappings.projectAccents[target.key.value])
        val applied =
            withTimeoutOrNull(5.seconds) {
                while (withContext(Dispatchers.EDT) { UIManager.getColor(buttonKey) } != accent.toColor()) {
                    delay(10.milliseconds)
                }
                true
            }
        assertEquals("Pinning must refresh the already focused project", true, applied)
    }

    private suspend fun awaitRotationOwner(
        ready: StudioApplicationState.Ready,
        target: StudioTarget.Project,
    ): StudioDocument? =
        withTimeoutOrNull(5.seconds) {
            while (
                ready.document
                    ?.runtime
                    ?.rotation
                    ?.owner
                    ?.target != target
            ) {
                delay(10.milliseconds)
            }
            ready.document
        }

    private suspend fun verifyFocusRoundTrip(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        io: CoroutineDispatcher,
        peer: PeerWindow,
        watcher: AWTEventListener,
    ) {
        val targets = StudioPlatformTargets(ioDispatcher = io)
        val first = checkNotNull(targets.focusedTarget())
        writeSyntax(ready, targets.observe(first), FontStyleOverride.BOLD)
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns peer.project }
        val second = checkNotNull(targets.focusedTarget())
        assertTrue(first != second)
        writeSyntax(ready, targets.observe(second), FontStyleOverride.ITALIC)
        val baseline = checkNotNull(ready.document)

        suspend fun verifyFocus(
            active: Project,
            target: StudioTarget.Project,
            style: FontStyleOverride,
        ) {
            withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns active }
            val execution = assertIs<Submission.Admitted<ApplyExecution>>(platform.projectActivated()).result
            val settled = assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
            val accepted = settled.document
            assertEquals(target, checkNotNull(accepted.runtime.rotation).owner.target)
            assertEquals(baseline.currents, accepted.currents)
            assertEquals(baseline.shared, accepted.shared)
            assertEquals(baseline.runtime.confirmedEntitlement(), accepted.runtime.confirmedEntitlement())
            assertSyntax(style)
        }

        verifyFocus(project, first, FontStyleOverride.BOLD)
        verifyWindowActivation(watcher, ready, peer, second, baseline)
        assertEquals(Submission.NoChanges, platform.projectActivated())
        verifyFocus(project, first, FontStyleOverride.BOLD)
        val accepted = ready.document
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns null }
        assertEquals(Submission.NoChanges, platform.projectActivated())
        assertEquals(accepted, ready.document)
        assertSyntax(FontStyleOverride.BOLD)
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
        verifyRotationReadback(ready, targets)
    }

    private suspend fun verifyRotationReadback(
        ready: StudioApplicationState.Ready,
        targets: StudioPlatformTargets,
    ) {
        val focus = StudioPlatformFocus(targets) { LicenseEntitlement.LICENSED }
        assertEquals(Submission.NoChanges, focus.activate(ready))
        val previous = checkNotNull(focus.readContext())
        assertEquals(AyuVariant.MIRAGE, previous.availability.current.variant)
        try {
            val accepted = checkNotNull(ready.document)
            withContext(Dispatchers.EDT) { every { AyuVariant.detect() } returns AyuVariant.DARK }
            val refreshed = checkNotNull(focus.refreshRotationContext(accepted, previous))
            assertEquals(AyuVariant.DARK, refreshed.availability.current.variant)
            assertEquals(previous.target, refreshed.target)
            assertEquals(refreshed, focus.readContext())
            val stale = focus.refreshRotationContext(accepted, previous)
            assertNull("Superseded theme evidence cannot qualify rotation", stale)
            assertEquals(accepted, ready.document)
        } finally {
            withContext(Dispatchers.EDT) { every { AyuVariant.detect() } returns AyuVariant.MIRAGE }
        }
    }

    private suspend fun verifyWindowActivation(
        watcher: AWTEventListener,
        ready: StudioApplicationState.Ready,
        peer: PeerWindow,
        target: StudioTarget.Project,
        baseline: StudioDocument,
    ) {
        withContext(Dispatchers.EDT) {
            every { resolveActiveProject() } returns peer.project
            watcher.dispatchActivation(peer, mockk<Frame>())
        }
        val unrelated = awaitWindowActivation(ready, target, 1.seconds)
        assertNull("Unrelated window must leave the last appearance active", unrelated)
        assertSyntax(FontStyleOverride.BOLD)

        val failed = CompletableDeferred<Unit>()
        peer.observationFailure.set(failed)
        withContext(Dispatchers.EDT) { watcher.dispatchActivation(peer, peer.frame) }
        withTimeout(5.seconds) { failed.await() }
        assertSyntax(FontStyleOverride.BOLD)

        withContext(Dispatchers.EDT) { watcher.dispatchActivation(peer, peer.frame) }
        val accepted = awaitWindowActivation(ready, target, 5.seconds)
        assertNotNull("Next project window activation should still publish the peer's Syntax", accepted)
        assertEquals(baseline.currents, checkNotNull(accepted).currents)
    }

    private fun AWTEventListener.dispatchActivation(
        peer: PeerWindow,
        window: Window,
    ) {
        val activation = mockk<WindowEvent>()
        every { activation.id } returns WindowEvent.WINDOW_ACTIVATED
        every { activation.window } returns window
        val manager = mockk<WindowManager>()
        every { manager.getFrame(any()) } returns null
        every { manager.getFrame(peer.project) } returns peer.frame
        mockkStatic(WindowManager::class) {
            every { WindowManager.getInstance() } returns manager
            eventDispatched(activation)
        }
    }

    private suspend fun awaitWindowActivation(
        ready: StudioApplicationState.Ready,
        target: StudioTarget.Project,
        timeout: Duration,
    ): StudioDocument? =
        withTimeoutOrNull(timeout) {
            while (checkNotNull(ready.document?.runtime?.rotation).owner.target != target || !hasItalicSyntax()) {
                delay(10.milliseconds)
            }
            ready.document
        }

    private suspend fun hasItalicSyntax(): Boolean =
        withContext(Dispatchers.EDT) {
            val style = SyntaxIntensityService.getInstance().replacementFontType("Kotlin", PrimitiveCategory.KEYWORD)
            style == FontStyleOverride.ITALIC.fontType
        }

    private suspend fun writeSyntax(
        ready: StudioApplicationState.Ready,
        observed: TargetObservation,
        style: FontStyleOverride,
    ) {
        val id = UUID.randomUUID()
        val request = syntaxRequest(checkNotNull(ready.document), observed, style, id)
        val execution = assertIs<Submission.Admitted<ApplyExecution>>(ready.coordinator.submit(request, id)).result
        assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
        assertSyntax(style)
    }

    private fun syntaxRequest(
        document: StudioDocument,
        observed: TargetObservation,
        style: FontStyleOverride,
        operation: UUID,
    ): ApplyRequest {
        val draftId = DraftId("syntax")
        val sessionId = operation.toString()
        val session = checkNotNull(StudioSessionRecords.current(document, observed.target, sessionId, draftId))
        val preset = StudioSyntaxEdit.Preset(SyntaxPreset.CUSTOM)
        val custom = StudioSyntaxEditing.edit(session.work.drafts.single(), preset)
        val edit = StudioSyntaxEdit.Style("Kotlin", PrimitiveCategory.KEYWORD, style)
        val draft = StudioSyntaxEditing.edit(custom, edit)
        val work = session.work.copy(drafts = StudioList(listOf(draft)))
        return ApplyRequest(session.copy(work = work), observed.generation)
    }

    private fun planApply(
        request: ApplyRequest,
        document: StudioDocument,
        target: TargetObservation,
        operation: UUID,
    ): AcceptancePlan.Commit {
        val context = ApplyContext(AcceptanceObservation(AuthorityStatus.READY, target), StudioList(emptyList()))
        val effects = EffectObservation(capabilityRevision = 0)
        val plan = StudioAcceptancePlanner.plan(request, document, context, effects, operation)
        return assertIs<AcceptancePlan.Commit>(plan)
    }

    private suspend fun assertSyntax(style: FontStyleOverride) {
        withContext(Dispatchers.EDT) {
            val actual = SyntaxIntensityService.getInstance().replacementFontType("Kotlin", PrimitiveCategory.KEYWORD)
            assertEquals(style.fontType, actual)
        }
    }

    private suspend fun windowListeners(): List<AWTEventListener> =
        withContext(Dispatchers.EDT) {
            Toolkit.getDefaultToolkit().getAWTEventListeners(AWTEvent.WINDOW_EVENT_MASK).map { listener ->
                (listener as? AWTEventListenerProxy)?.listener ?: listener
            }
        }

    fun testSettingsCanInspectAndRetryRejectedMigration(): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                verifyRejectedMigration(io, this)
            }
        }

    private suspend fun verifyRejectedMigration(
        io: CoroutineDispatcher,
        scope: CoroutineScope,
    ) {
        val config = withContext(io) { createTempDirectory("ayu-studio-recovery") }
        val options = config.resolve("options")
        val legacyFile = options.resolve("ayuIslands.xml")
        val legacy =
            """
            <application>
              <component name="AyuIslandsSettings">
                <option name="mirageAccent" value="#FFCD66" />
                <option name="settingsSelectedTab" value="3" />
                <option name="installedFontsSeeded" value="true" />
                <option name="proDefaultsApplied" value="true" />
                <option name="accentRotationPresetIndex" value="2" />
              </component>
            </application>
            """.trimIndent()
        val platform =
            createStudioPlatformApplication(
                storage = StudioPlatformStorage(io, config),
                observeEntitlement = { LicenseEntitlement.UNLICENSED },
            )
        try {
            withContext(io) {
                Files.createDirectories(options)
                Files.writeString(legacyFile, legacy)
                rejectInitialMigration(config)
            }
            assertIs<StudioApplicationState.Unavailable>(platform.open(scope))
            val settings =
                checkNotNull(
                    platform.openSettings(
                        applicationScope = scope,
                        variant = AyuVariant.MIRAGE,
                        createAccentSection = { _, _ -> error("Recovery cannot open appearance editors") },
                        openCommunityLink = {},
                        captureContext = { SettingsOpenContext(project, activeFile = null) },
                    ),
                )
            withContext(Dispatchers.EDT) {
                try {
                    val component = settings.createComponent()
                    val descendants = UIUtil.uiTraverser(component)
                    val snapshot = checkNotNull(descendants.filter(JTextArea::class.java).single())
                    val notice = checkNotNull(descendants.filter(JLabel::class.java).single())
                    assertFalse(snapshot.isEditable)
                    assertTrue(snapshot.text.contains("#FFCD66"))
                    assertFalse(settings.isModified())
                    settings.reset()
                    settings.apply()
                    assertNull(platform.studio.confirmedDocument())
                    val retry = checkNotNull(descendants.filter(JButton::class.java).single())
                    val capturedBeforeRetry = snapshot.text
                    retryWithUnreadableFile(io, config.resolve("ayu-islands/studio/pending.xml"), retry)
                    assertTrue(notice.text.contains("could not be loaded"))
                    val snapshotScroll = checkNotNull(descendants.filter(JScrollPane::class.java).single())
                    assertAll(
                        "legacy migration capture",
                        { assertContains(capturedBeforeRetry, "Settings selected tab\n3") },
                        { assertContains(capturedBeforeRetry, "Installed fonts seeded\nOn") },
                        { assertContains(capturedBeforeRetry, "Pro defaults applied\nOn") },
                        { assertContains(capturedBeforeRetry, "Accent rotation preset index\n2") },
                        { assertEquals("Capture after a read failure", capturedBeforeRetry, snapshot.text) },
                        { assertTrue("Capture remains visible after a read failure", snapshotScroll.isVisible) },
                    )
                    retryWithUnreadableFile(io, legacyFile, retry)
                    assertTrue(notice.text.contains("could not read or save"))
                    assertTrue(snapshot.text.contains("#FFCD66"))
                    assertTrue(retry.isEnabled)
                    assertNull(platform.studio.confirmedDocument())
                    retry.doClick()
                    assertSame(component, settings.createComponent())
                    assertFalse(retry.isVisible)
                    assertTrue(notice.text.contains("Reopen"))
                    assertFalse(settings.isModified())
                } finally {
                    settings.disposeUIResources()
                }
            }
            val ready = checkNotNull(platform.studio.confirmedDocument())
            assertTrue(ready.currents.projects.any { it.displayName == project.name })
            assertEquals("#FFCD66", StudioAccentEditing.stored(ready.currents.global.appearance, AyuVariant.MIRAGE))
            val legacyAfterRetry = withContext(io) { Files.readString(legacyFile) }
            assertEquals(legacy, legacyAfterRetry)
        } finally {
            platform.close()
            withContext(io) { config.toFile().deleteRecursively() }
        }
    }

    private suspend fun retryWithUnreadableFile(
        io: CoroutineDispatcher,
        file: Path,
        retry: JButton,
    ) {
        val preservedFile = file.resolveSibling("preserved-settings.xml")
        withContext(io) {
            Files.move(file, preservedFile)
            Files.createDirectory(file)
        }
        try {
            retry.doClick()
        } finally {
            withContext(io) {
                Files.delete(file)
                Files.move(preservedFile, file)
            }
        }
    }

    fun testSettingsShowsNoticeWhenHostIsUnavailable(): Unit =
        runBlocking(Dispatchers.EDT) {
            val settings = StudioNativeSettings(createHost = { null })
            try {
                val notice = assertIs<JLabel>(settings.createComponent())
                assertTrue(notice.text.startsWith("Settings are unavailable."))
                assertSame(notice, settings.createComponent())
                assertFalse(settings.isModified())
            } finally {
                settings.disposeUIResources()
            }
        }

    private fun rejectInitialMigration(config: Path) {
        val files = openStudioFiles(config.resolve("ayu-islands/studio"))
        val interrupted =
            object : StudioFiles by files {
                override fun replace(
                    source: String,
                    destination: String,
                ) {
                    if (destination == "state.xml") throw IOException("Initial settings write failed")
                    files.replace(source, destination)
                }
            }
        StudioAppearanceStore(interrupted).use { store ->
            val result = StudioBootstrap(store, config.resolve("options"), "/home/ayu").load("first")
            assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(result)
        }
    }

    fun testPendingMigrationShowsRetryWithoutCapturedValues(): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                verifyUnconfirmedMigration(io, this)
            }
        }

    private suspend fun verifyUnconfirmedMigration(
        io: CoroutineDispatcher,
        scope: CoroutineScope,
    ) {
        val config = withContext(io) { createTempDirectory("ayu-studio-pending-migration") }
        val platform =
            createStudioPlatformApplication(
                storage = StudioPlatformStorage(io, config),
                observeEntitlement = { LicenseEntitlement.UNLICENSED },
            )
        try {
            val pending = withContext(io) { loadUnconfirmedMigration(config) }
            val settings = checkNotNull(migrationRecoverySettings(pending) { platform.open(scope, retry = true) })
            withContext(Dispatchers.EDT) {
                try {
                    val panel = settings.createComponent()
                    val descendants = UIUtil.uiTraverser(panel)
                    val notice = checkNotNull(descendants.filter(JLabel::class.java).single())
                    assertTrue(notice.text.startsWith("Migration is pending"))
                    val snapshot = checkNotNull(descendants.filter(JScrollPane::class.java).single())
                    assertFalse(snapshot.isVisible)
                    settings.reset()
                    settings.apply()
                    assertFalse(settings.isModified())
                    assertNull(platform.studio.confirmedDocument())
                    checkNotNull(descendants.filter(JButton::class.java).single()).doClick()
                } finally {
                    settings.disposeUIResources()
                }
            }
            val migrated = checkNotNull(platform.studio.confirmedDocument())
            val candidate = pending.state.journal.candidate
            assertEquals(candidate.header.migration, migrated.header.migration)
            assertEquals(candidate.currents, migrated.currents)
        } finally {
            platform.close()
            withContext(io) { config.toFile().deleteRecursively() }
        }
    }

    private fun loadUnconfirmedMigration(config: Path): StudioBootstrapResult.Recovering {
        val files = openStudioFiles(config.resolve("ayu-islands/studio"))
        val interrupted =
            object : StudioFiles by files {
                private var stateReplaced = false

                override fun replace(
                    source: String,
                    destination: String,
                ) {
                    files.replace(source, destination)
                    if (destination == "state.xml") stateReplaced = true
                }

                override fun read(name: String): ByteArray? {
                    if (stateReplaced && name == "state.xml") throw IOException("Migration readback unavailable")
                    return files.read(name)
                }
            }
        return StudioAppearanceStore(interrupted).use { store ->
            val result = StudioBootstrap(store, config.resolve("options"), "/home/ayu").load("first")
            assertIs<StudioBootstrapResult.Recovering>(result)
        }
    }

    fun testSettingsAppliesToTheAcceptedOpeningProject(): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                verifySettingsOpening(io, this)
            }
        }

    private suspend fun verifySettingsOpening(
        io: CoroutineDispatcher,
        scope: CoroutineScope,
    ) {
        val config = withContext(io) { createTempDirectory("ayu-studio-settings") }
        val acquireLease = StudioPlatformTargets(ioDispatcher = io).createApplyLeases().acquire
        val platform =
            createStudioPlatformApplication(
                storage = StudioPlatformStorage(io, config),
                observeEffects = { _, _ -> EffectObservation(capabilityRevision = 0) },
                observeEntitlement = { LicenseEntitlement.UNLICENSED },
                applyLeases =
                    StudioApplyLeases(
                        acquire = { plan ->
                            if (withContext(Dispatchers.EDT) { resolveActiveProject() } == null) {
                                assertTrue(plan.route.owners.isEmpty())
                            }
                            acquireLease(plan)
                        },
                        recover = { _, _ -> null },
                    ),
            )
        val createAccentSection: ((DraftRecord) -> Unit, () -> Unit) -> StudioAccentSection = { edit, reveal ->
            StudioAccentSection(edit, { null }, { error("Shuffle was not requested") }, revealSystemRule = reveal)
        }

        suspend fun open(context: SettingsOpenContext) =
            platform.openSettings(
                applicationScope = scope,
                variant = AyuVariant.MIRAGE,
                createAccentSection = createAccentSection,
                openCommunityLink = { error("No community link was clicked") },
                captureContext = {
                    assertTrue(ApplicationManager.getApplication().isDispatchThread)
                    context
                },
            )

        mockkStatic(::resolveActiveProject)
        try {
            every { resolveActiveProject() } returns null
            val context = SettingsOpenContext(project, activeFile = null)
            assertNull(open(context))
            assertNull(platform.openQuickSwitcher(project))
            assertFalse(withContext(io) { Files.exists(config.resolve("ayu-islands/studio")) })

            val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
            val before = checkNotNull(ready.document)
            assertNull(open(context))
            assertNull(platform.openQuickSwitcher(project))
            val template = withContext(Dispatchers.EDT) { ProjectManager.getInstance().defaultProject }
            assertNull(open(context.copy(project = template)))
            assertNull(platform.openQuickSwitcher(template))
            assertEquals(before, ready.document)
            val accepted = assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project)).result
            val delayedView = checkNotNull(open(context))
            val settings = checkNotNull(open(context))
            val color = AYU_ACCENT_PRESETS.first().hex
            withContext(Dispatchers.EDT) {
                try {
                    val component = settings.createComponent()
                    settings.reset()
                    assertFalse(settings.isModified())
                    visibleAccentSwatch(component, color).doClick()
                    assertTrue(settings.isModified())
                    val tabs = checkNotNull(UIUtil.uiTraverser(component).filter(JTabbedPane::class.java).single())
                    val workspace = StudioSettingsSection.WORKSPACE.ordinal
                    tabs.selectedIndex = workspace
                    withTimeout(5.seconds) {
                        while (ready.document?.let(::savedTab) != workspace) delay(10.milliseconds)
                    }
                    assertTrue(settings.isModified())
                    tabs.selectedIndex = StudioSettingsSection.GLOW.ordinal
                    tabs.selectedIndex = StudioSettingsSection.ACCENT.ordinal
                    settings.apply()
                    assertFalse(settings.isModified())
                } finally {
                    settings.disposeUIResources()
                }
            }
            val after = checkNotNull(ready.document)
            assertEquals(StudioSettingsSection.ACCENT.ordinal, savedTab(after))
            val projectCurrent =
                after.currents.projects
                    .single()
                    .current
            assertEquals(color, StudioAccentEditing.stored(projectCurrent.appearance, AyuVariant.MIRAGE))
            assertEquals(accepted.currents.global, after.currents.global)
            assertEquals(accepted.shared, after.shared)
            val key = withContext(io) { StudioProjectKey(checkNotNull(AccentResolver.projectKey(project))) }
            assertNull(platform.openQuickSwitcher(project))
            every { resolveActiveProject() } returns project
            try {
                val popup = checkNotNull(platform.openQuickSwitcher(project))
                assertTrue(popup.hasProject)
                verifyAcceptedSettingsRefresh(delayedView, popup, color)
            } finally {
                every { resolveActiveProject() } returns null
            }

            val globalPopup = checkNotNull(platform.openQuickSwitcher(null))
            assertFalse(globalPopup.hasProject)
            withContext(Dispatchers.EDT) {
                val accentContext = AccentContext.Ayu(AyuVariant.MIRAGE)
                assertEquals(
                    StudioAccentEditing.sample(accepted.currents.global.appearance, AyuVariant.MIRAGE).value,
                    globalPopup.confirmedAccent(accentContext)?.winner?.hex,
                )
                every { resolveActiveProject() } returns project
                try {
                    assertNull(
                        "A native popup must stop reading its accent after focus changes",
                        globalPopup.confirmedAccent(accentContext),
                    )
                } finally {
                    every { resolveActiveProject() } returns null
                }
            }

            val global =
                checkNotNull(platform.openSettings(scope, AyuVariant.MIRAGE, createAccentSection, {}))
            withContext(Dispatchers.EDT) {
                try {
                    assertFalse(
                        "The global view must not fall back to the open project",
                        visibleAccentSwatch(global.createComponent(), color).isSelected,
                    )
                } finally {
                    global.disposeUIResources()
                }
            }
            val savedColor = AYU_ACCENT_PRESETS[2].hex
            val currents = checkNotNull(ready.document).currents
            saveAccentDraft(ready, StudioTarget.Project(key), savedColor)
            verifyModalDraftRestore(checkNotNull(open(context)), savedColor)
            assertEquals(currents, ready.document?.currents)
        } finally {
            try {
                platform.close()
            } finally {
                unmockkStatic(::resolveActiveProject)
                withContext(io) { config.toFile().deleteRecursively() }
            }
        }
    }

    private suspend fun verifyAcceptedSettingsRefresh(
        settings: StudioNativeSettings,
        popup: StudioQuickSwitcherSession,
        initialAccent: String,
    ) = withContext(Dispatchers.EDT) {
        try {
            val panel = settings.createComponent()
            assertTrue(
                "Use the accepted appearance at component creation",
                visibleAccentSwatch(panel, initialAccent).isSelected,
            )
            val context = AccentContext.Ayu(AyuVariant.MIRAGE)
            assertEquals(initialAccent, popup.confirmedAccent(context)?.winner?.hex)
            val next = AccentHex.unsafeOf(AYU_ACCENT_PRESETS[1].hex)
            val result = assertIs<Submission.Admitted<ApplyExecution>>(popup.chooseAccent(context, next))
            assertIs<ApplySettlement.Accepted>(result.result.settlement)
            assertEquals(next.value, popup.confirmedAccent(context)?.winner?.hex)
            withTimeout(5.seconds) {
                while (!visibleAccentSwatch(panel, next.value).isSelected) delay(10.milliseconds)
            }
            assertFalse(settings.isModified())

            val draft = AYU_ACCENT_PRESETS[2].hex
            visibleAccentSwatch(panel, draft).doClick()
            val blocked = popup.chooseAccent(context, AccentHex.unsafeOf(initialAccent))
            assertIs<Submission.Review>(blocked)
            assertEquals(next.value, popup.confirmedAccent(context)?.winner?.hex)
            assertTrue(settings.isModified())
            assertTrue(visibleAccentSwatch(panel, draft).isSelected)
        } finally {
            settings.disposeUIResources()
        }
    }

    private suspend fun saveAccentDraft(
        ready: StudioApplicationState.Ready,
        target: StudioTarget.Project,
        color: String,
    ) {
        val document = checkNotNull(ready.document)
        val record =
            checkNotNull(StudioSessionRecords.current(document, target, "saved-settings", DraftId("accent")))
        val original = record.work.drafts.single()
        val changed = StudioAccentEditing.choose(original, AyuVariant.MIRAGE, AccentHex.unsafeOf(color))
        val saved =
            record.copy(
                generation = record.generation + 1,
                availability = SessionAvailability.RECOVERED,
                work = record.work.copy(drafts = StudioList(listOf(changed))),
            )
        assertIs<DraftWriteResult.Saved>(ready.settings.saveDraft(saved))
    }

    private suspend fun verifyModalDraftRestore(
        settings: StudioNativeSettings,
        color: String,
    ) = withContext(Dispatchers.EDT) {
        runWithModalProgressBlocking(
            ModalTaskOwner.project(project),
            "Restore saved Ayu draft",
            TaskCancellation.cancellable(),
        ) {
            withContext(Dispatchers.EDT) {
                assertFalse(ModalityState.current() == ModalityState.nonModal())
                try {
                    val panel = settings.createComponent()
                    val swatch = visibleAccentSwatch(panel, color)
                    assertFalse(swatch.isSelected)
                    val actions =
                        UIUtil
                            .uiTraverser(panel)
                            .filter(JButton::class.java)
                            .single { it.accessibleContext.accessibleName == "Profile actions" }
                    val restore =
                        actions.componentPopupMenu.components
                            .filterIsInstance<JMenu>()
                            .single { it.text == "Restore saved draft" }
                    restore.getItem(0).doClick()
                    withTimeout(5.seconds) {
                        while (!swatch.isSelected) delay(10.milliseconds)
                    }
                    assertTrue(settings.isModified())
                } finally {
                    settings.disposeUIResources()
                }
            }
        }
    }

    private fun visibleAccentSwatch(
        component: JComponent,
        color: String,
    ): JToggleButton =
        UIUtil
            .uiTraverser(component)
            .filter(JToggleButton::class.java)
            .single { button ->
                button.accessibleContext.accessibleName?.endsWith("($color)") == true &&
                    generateSequence<Component>(button) { it.parent }.all { it.isVisible }
            }

    private fun savedTab(document: StudioDocument): Int =
        requireNotNull(StudioLegacyProjection.project(document, StudioTarget.Global)).settings.settingsSelectedTab

    fun testProjectRestartKeepsRotation() = verifyRotationRestart(overdue = false)

    fun testProjectRotationAwaitsFocus() = verifyRotationRestart(overdue = false, delayedFocus = true)

    fun testOverdueProjectRotationStepsOnce() = verifyRotationRestart(overdue = true)

    private fun verifyRotationRestart(
        overdue: Boolean,
        delayedFocus: Boolean = false,
    ): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-rotation-restart")
            mockkStatic(::resolveActiveProject)
            mockkObject(AyuVariant.Companion)
            try {
                every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                val accent = AccentHex.unsafeOf("#FF55AD")
                val buttonKey = "Button.default.startBackground"
                withContext(Dispatchers.EDT) {
                    every { resolveActiveProject() } returns project.takeUnless { delayedFocus }
                    isolateLifecycleEditor(testRootDisposable)
                    assertTrue(
                        "The saved accent must differ from the default",
                        accent.toColor() != UIManager.getColor(buttonKey),
                    )
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val storage = StudioPlatformStorage(io, config)
                    val saved = saveProjectRotation(storage, accent)
                    val delayMillis = CompletableDeferred<Long>()
                    val scheduler = mockk<ScheduledExecutorService>()
                    val wake = mockk<ScheduledFuture<*>>()
                    every { wake.cancel(false) } returns true
                    every { scheduler.schedule(any<Runnable>(), any(), TimeUnit.MILLISECONDS) } answers {
                        delayMillis.complete(secondArg())
                        wake
                    }
                    val remaining = 440_474L
                    val deadline = checkNotNull(saved.runtime.rotation?.schedule).deadlineEpochMillis
                    val now = if (overdue) deadline + 1 else deadline - remaining
                    val bindings =
                        StudioRotationBindings(
                            scope = this,
                            clock = { ClockSample(now, 0L) },
                            scheduler = scheduler,
                            reportFault = { delayMillis.completeExceptionally(AssertionError(it)) },
                        )
                    val platform =
                        createStudioPlatformApplication(
                            storage,
                            observeEntitlement = { LicenseEntitlement.LICENSED },
                            rotationBindings = bindings,
                        )
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.open(this))
                        if (delayedFocus) {
                            assertSame(ready, platform.open(this, welcomeScreen = true))
                            withContext(Dispatchers.EDT) {
                                assertFalse(delayMillis.isCompleted)
                                every { resolveActiveProject() } returns project
                            }
                            assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project))
                        }
                        val scheduled = withTimeout(10.seconds) { delayMillis.await() }
                        assertEquals(if (overdue) 3_600_000L else remaining, scheduled)
                        val restored = checkNotNull(ready.document)
                        val rotation = checkNotNull(restored.runtime.rotation)
                        with(saved) {
                            assertEquals(currents, restored.currents)
                            if (overdue) {
                                val previous = checkNotNull(runtime.rotation)
                                assertEquals(previous.successfulStepSerial + 1, rotation.successfulStepSerial)
                            } else {
                                assertEquals(runtime.rotation, rotation)
                            }
                        }
                        val expected = AccentHex.unsafeOf(checkNotNull(rotation.output).hex).toColor()
                        withContext(Dispatchers.EDT) {
                            kotlin.test.assertEquals(expected = expected, actual = UIManager.getColor(buttonKey))
                        }
                        assertEquals(Submission.NoChanges, platform.projectActivated())
                        assertEquals(restored, ready.document)
                        if (!overdue && !delayedFocus) {
                            verifyRotationWhileOpening(platform, config, wake)
                            assertEquals(restored, ready.document)
                        }
                        verify(exactly = 1) { scheduler.schedule(any<Runnable>(), any(), TimeUnit.MILLISECONDS) }
                    } finally {
                        platform.close()
                    }
                    verify(exactly = 1) { wake.cancel(false) }
                }
            } finally {
                withContext(Dispatchers.EDT) { uiDefaultsOwner.restore(AccentUiKeys.managed) }
                unmockkObject(AyuVariant.Companion)
                unmockkStatic(::resolveActiveProject)
                config.toFile().deleteRecursively()
            }
        }

    private suspend fun verifyRotationWhileOpening(
        platform: StudioPlatformApplication,
        config: Path,
        wake: ScheduledFuture<*>,
    ) {
        val lifetime = Disposer.newDisposable("Project awaiting registration")
        try {
            val directory = config.resolve("Ayu Tools")
            directory.resolve(Project.DIRECTORY_STORE_FOLDER).createDirectories()
            val peer = PlatformTestUtil.loadAndOpenProject(directory, lifetime)
            withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns peer }
            assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE), platform.projectActivated())
            verify(exactly = 0) { wake.cancel(false) }
            withContext(Dispatchers.EDT) { platform.refreshLanguageAccent(peer) }
            assertEquals(Submission.NoChanges, platform.projectActivated())
            verify(exactly = 0) { wake.cancel(false) }
        } finally {
            withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
            Disposer.dispose(lifetime)
        }
    }

    private suspend fun saveProjectRotation(
        storage: StudioPlatformStorage,
        accent: AccentHex,
    ): StudioDocument {
        withContext(storage.ioDispatcher) {
            val options = Files.createDirectory(storage.directory.resolve("options"))
            Files.writeString(
                options.resolve("ayuIslands.xml"),
                """
                <application><component name="AyuIslandsSettings">
                    <option name="accentRotationEnabled" value="true" />
                    <option name="accentRotationIntervalHours" value="1" />
                    <option name="accentRotationLastSwitchMs" value="1000" />
                    <option name="lastConfirmedEntitlement" value="LICENSED" />
                </component></application>
                """.trimIndent(),
            )
        }
        val platform = createStudioPlatformApplication(storage, observeEntitlement = { LicenseEntitlement.LICENSED })
        val original =
            try {
                assertIs<StudioApplicationState.Ready>(platform.studio.start())
                assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project)).result
            } finally {
                platform.close()
            }
        val owner =
            with(original.currents.projects.single()) {
                RuntimeOwner(StudioTarget.Project(key), current.revision)
            }
        val rotation =
            checkNotNull(original.runtime.rotation).copy(
                owner = owner,
                sequenceCursorRaw = 7,
                successfulStepSerial = 31,
                output = RotationOutput(owner, AyuVariant.MIRAGE, accent.value),
            )
        val saved = original.copy(runtime = original.runtime.copy(rotation = rotation))
        withContext(storage.ioDispatcher) {
            Files.write(storage.directory.resolve("ayu-islands/studio/state.xml"), StudioStateCodec.encode(saved))
        }
        return saved
    }

    fun testStartupAppearanceWaitsForFirstProjectAdmission(): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-first-focus")
            try {
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val active = AtomicReference(project)
                    val targets = StudioPlatformTargets(ioDispatcher = io, focusedProject = active::get)
                    val entitlement = LicenseEntitlement.UNLICENSED
                    val focus = StudioPlatformFocus(targets) { entitlement }
                    val platform =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEntitlement = { entitlement },
                            applyLeases = targets.createApplyLeases(),
                        )
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                        val before = checkNotNull(ready.document)
                        val refresh = StudioPlatformFocus.Activation.REAPPLY_APPEARANCE
                        assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE), focus.activate(ready))
                        assertEquals(Submission.NoChanges, focus.activate(ready, refresh))
                        assertEquals(before, ready.document)
                        assertTrue(focus.hasPendingStartupAppearance())
                        assertNull(focus.acceptedContext(project))

                        val opened = assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project))
                        val windowEvent = StudioPlatformFocus.Activation.WINDOW_EVENT
                        assertTrue(focus.shouldReapply(windowEvent))
                        val resumed = focus.activate(ready, windowEvent)
                        val execution = assertIs<Submission.Admitted<ApplyExecution>>(resumed)
                        val accepted = assertIs<ApplySettlement.Accepted>(execution.result.settlement)
                        assertEquals(opened.result.currents, accepted.document.currents)
                        assertNotNull(focus.acceptedContext(project))
                        assertFalse(focus.shouldReapply(windowEvent))

                        verifyNextProject(platform, ready, focus, active, config)
                    } finally {
                        platform.close()
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) { uiDefaultsOwner.restore(AccentUiKeys.managed) }
                config.toFile().deleteRecursively()
            }
        }

    private suspend fun verifyNextProject(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        focus: StudioPlatformFocus,
        active: AtomicReference<Project>,
        config: Path,
    ) {
        val lifetime = Disposer.newDisposable("Second project")
        try {
            val directory = config.resolve("Ayu Tools")
            directory.resolve(Project.DIRECTORY_STORE_FOLDER).createDirectories()
            val peer = PlatformTestUtil.loadAndOpenProject(directory, lifetime)
            val before = checkNotNull(ready.document)
            val unavailable = Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            val windowEvent = StudioPlatformFocus.Activation.WINDOW_EVENT
            active.set(peer)
            assertEquals(unavailable, focus.activate(ready))
            assertEquals(Submission.NoChanges, focus.activate(ready, StudioPlatformFocus.Activation.REAPPLY_APPEARANCE))
            assertNull(focus.acceptedContext(peer))
            assertTrue(focus.shouldReapply(windowEvent))
            assertFalse(focus.hasPendingStartupAppearance())

            active.set(project)
            assertEquals(unavailable, focus.activate(ready, windowEvent))
            assertTrue(focus.shouldReapply(windowEvent))
            assertEquals(before, ready.document)

            active.set(peer)
            val opened = assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(peer))
            val resumed = assertIs<Submission.Admitted<ApplyExecution>>(focus.activate(ready, windowEvent))
            val accepted = assertIs<ApplySettlement.Accepted>(resumed.result.settlement)
            val owner = checkNotNull(accepted.document.runtime.rotation).owner
            assertEquals(checkNotNull(focus.acceptedContext(peer)).target.target, owner.target)
            assertEquals(opened.result.currents, accepted.document.currents)
            assertFalse(focus.shouldReapply(windowEvent))
            assertEquals(Submission.NoChanges, focus.activate(ready))
        } finally {
            active.set(project)
            Disposer.dispose(lifetime)
        }
    }

    fun testProjectOpenUsesTheRetainedApplicationStore(): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-project")
            try {
                withContext(Dispatchers.EDT) {
                    assertTrue(ProjectManager.getInstance().openProjects.any { it === project })
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    fun openApplication() =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEffects = { _, _ -> error("Project initialization must not apply appearance") },
                            observeEntitlement = { LicenseEntitlement.UNLICENSED },
                            applyLeases =
                                StudioApplyLeases(
                                    acquire = { error("Project initialization must not acquire a native Apply lease") },
                                    recover = { _, _ -> null },
                                ),
                        )

                    val platform = openApplication()
                    val accepted =
                        try {
                            val template = withContext(Dispatchers.EDT) { ProjectManager.getInstance().defaultProject }
                            assertEquals(
                                Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE),
                                platform.projectOpened(template),
                            )
                            assertFalse(Files.exists(config.resolve("ayu-islands/studio")))
                            val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                            val before = checkNotNull(ready.document)
                            assertTrue(before.currents.projects.isEmpty())
                            val opened =
                                assertIs<Submission.Admitted<StudioDocument>>(
                                    platform.projectOpened(project),
                                ).result
                            val current = opened.currents.projects.single()
                            assertEquals(withContext(io) { AccentResolver.projectKey(project) }, current.key.value)
                            assertEquals(before.currents.global.appearance, current.current.appearance)
                            assertNull(current.current.source)
                            assertEquals(before.currents.global, opened.currents.global)
                            assertEquals(before.shared, opened.shared)
                            assertEquals(before.catalog, opened.catalog)
                            assertEquals(before.runtime, opened.runtime)
                            assertEquals(opened, ready.document)

                            val competing = openApplication()
                            try {
                                val attempted = competing.projectOpened(project)
                                assertEquals(Submission.Blocked(AcceptanceBlock.READ_ONLY), attempted)
                                val unavailable = assertIs<StudioApplicationState.Unavailable>(competing.studio.start())
                                val readOnly = assertIs<StudioBootstrapResult.ReadOnly>(unavailable.reason)
                                assertEquals(StoreIssue.LOCKED, readOnly.state.issue)
                                assertEquals(opened, ready.document)
                            } finally {
                                competing.studio.close()
                            }
                            opened
                        } finally {
                            platform.studio.close()
                        }
                    assertEquals(Submission.Blocked(AcceptanceBlock.READ_ONLY), platform.projectOpened(project))

                    val reopened = openApplication()
                    try {
                        assertEquals(Submission.Admitted(accepted), reopened.projectOpened(project))
                        val ready = assertIs<StudioApplicationState.Ready>(reopened.studio.start())
                        assertEquals(accepted, ready.document)
                    } finally {
                        reopened.studio.close()
                    }
                }
            } finally {
                config.toFile().deleteRecursively()
            }
        }
}

internal fun isolateLifecycleEditor(lifetime: Disposable) {
    val app = ApplicationManager.getApplication()
    app.replaceService(SyntaxIntensityService::class.java, SyntaxIntensityService(), lifetime)
    val original = EditorColorsManager.getInstance()
    val editor = mockk<EditorColorsManager>()
    every { editor.activeVisibleScheme } answers { original.activeVisibleScheme }
    every { editor.globalScheme } answers { original.globalScheme }
    every { editor.allSchemes } returns emptyArray()
    every { editor.getScheme(any()) } returns null
    app.replaceService(EditorColorsManager::class.java, editor, lifetime)
}
