package dev.ayuislands.integration

import com.intellij.ide.AppLifecycleListener
import com.intellij.ide.ui.LafManager
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.replaceService
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.SystemAppearanceProvider
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.LicenseRecheckScheduler
import dev.ayuislands.licensing.LicenseRecheckSlot
import dev.ayuislands.onboarding.FreeOnboardingAppearance
import dev.ayuislands.onboarding.FreeOnboardingChoice
import dev.ayuislands.onboarding.FreeOnboardingEditor
import dev.ayuislands.onboarding.FreeOnboardingPanel
import dev.ayuislands.onboarding.FreeOnboardingVirtualFile
import dev.ayuislands.studio.StudioAppListener
import dev.ayuislands.studio.StudioApplication
import dev.ayuislands.studio.StudioApplicationLifetime
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformApplication
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.StudioTestThemeHost
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogStage
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioCatalogStaging
import dev.ayuislands.studio.session.StudioIdeThemeHost
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioRotationEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioThemeEdit
import dev.ayuislands.studio.session.StudioThemeEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioAccentSettingsScenarios
import dev.ayuislands.theme.AyuEditorSchemeBinder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.event.MouseEvent
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.event.AncestorEvent
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class StudioSystemSettingsTest {
    @get:Rule
    val app = ApplicationRule()

    @get:Rule
    val config = TemporaryFolder()

    @Test
    fun `IDE config startup migrates original options and reopens an accepted profile`() =
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                verifyPlatformMigration(config.newFolder().toPath(), io)
            }
        }

    private suspend fun verifyPlatformMigration(
        directory: Path,
        io: CoroutineDispatcher,
    ) {
        val options = directory.resolve("options")
        val legacy = options.resolve("ayuIslands.xml")
        val original = withContext(io) { writeLegacyAppearance(legacy) }
        val location = directory.resolve("ayu-islands/studio")
        val application = openPlatformApplication(directory, io)
        assertFalse(Files.exists(location))
        val accepted =
            try {
                val ready = assertIs<StudioApplicationState.Ready>(application.start())
                val migrated = assertNotNull(ready.document)
                withContext(io) {
                    val state = location.resolve("state.xml")
                    assertTrue(Files.isRegularFile(state), "Studio state belongs under the IDE config directory")
                    val archive = location.resolve("source-backup/${migrated.header.migration.id}/settings.xml")
                    assertContentEquals(original, Files.readAllBytes(archive))
                }
                with(migrated.currents.global.appearance) {
                    val shape = glow.records.single { it.key.name == "glowShape" }
                    val rotating = accent.records.single { it.key.name == "accentRotationEnabled" }
                    assertEquals(RawValue.Text("WAVEFORM"), shape.value)
                    assertEquals(RawValue.BooleanValue(true), rotating.value)
                }
                applyNewProfile(ready, migrated)
            } finally {
                application.close()
            }

        val reopened = openPlatformApplication(directory, io)
        try {
            val ready = assertIs<StudioApplicationState.Ready>(reopened.start())
            assertEquals(accepted, ready.document)
            val preserved = withContext(io) { Files.readAllBytes(legacy) }
            assertContentEquals(original, preserved)
        } finally {
            reopened.close()
        }
    }

    private suspend fun applyNewProfile(
        ready: StudioApplicationState.Ready,
        before: StudioDocument,
    ): StudioDocument {
        val draft = DraftId("global-draft")
        val profile = ProfileId("saved-profile")
        val session = assertNotNull(StudioSessionRecords.current(before, StudioTarget.Global, "settings", draft))
        val work = StudioCatalogStaging.stage(before, session.work, CatalogCommand.Create(draft, profile, "Saved"))
        val updated = session.copy(work = assertIs<CatalogStage.Staged>(work).work)
        val result = ready.coordinator.submit(ApplyRequest(updated, targetGeneration = 0), UUID.randomUUID())
        val execution = assertIs<Submission.Admitted<ApplyExecution>>(result).result
        val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
        assertEquals("Saved", accepted.catalog.single { it.id == profile }.name)
        assertEquals(before.currents, accepted.currents)
        return accepted
    }

    private fun openPlatformApplication(
        directory: Path,
        io: CoroutineDispatcher,
    ): StudioApplication =
        createStudioPlatformApplication(
            storage = StudioPlatformStorage(io, directory),
            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
            observeEntitlement = { LicenseEntitlement.UNKNOWN },
            applyLeases =
                StudioApplyLeases(
                    acquire = { plan ->
                        assertTrue(plan.route.owners.isEmpty())
                        object : StudioApplyLease {
                            override suspend fun qualifies(): Boolean = true

                            override suspend fun capture(owner: EffectOwner) =
                                error("Saving a profile has no native effect")

                            override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

                            override suspend fun release(accepted: StudioDocument?) = Unit
                        }
                    },
                    recover = { _, _ -> error("The accepted profile does not need recovery") },
                ),
        ).studio

    private fun writeLegacyAppearance(path: Path): ByteArray {
        val bytes =
            """
            <application><component name="AyuIslandsSettings">
                <option name="mirageAccent" value="#FFCD66" />
                <option name="glowShape" value="WAVEFORM" />
                <option name="accentRotationEnabled" value="true" />
                <option name="accentRotationIntervalHours" value="6" />
                <option name="accentRotationLastSwitchMs" value="1234" />
            </component></application>
            """.trimIndent().encodeToByteArray()
        Files.createDirectories(path.parent)
        Files.write(path, bytes)
        return bytes
    }

    @Test
    fun `Welcome startup reconciles license state after the service becomes ready`() =
        verifyWelcomeStartup(WelcomeStart.IMMEDIATE)

    @Test
    fun `Welcome resumes the saved appearance when the license becomes available after startup`() =
        verifyWelcomeStartup(WelcomeStart.DARK_THEN_LIGHT)

    @Test
    fun `Welcome settles a delayed negative license without losing the saved theme`() =
        verifyWelcomeStartup(WelcomeStart.LIGHT_THEN_DARK, licensed = false)

    @Test
    fun `Welcome reapplies the saved accent without a theme event when the license stays valid`() =
        verifyWelcomeStartup(WelcomeStart.RETURNING)

    @Test
    fun `Welcome restores the saved accent after an unfocused project closes and the license arrives`() =
        verifyWelcomeStartup(WelcomeStart.RETURNING, closeBeforeWelcome = true)

    @Test
    fun `Welcome remembers the last native choice when an older notification runs late`() =
        verifyWelcomeStartup(WelcomeStart.REORDERED)

    private enum class WelcomeStart { IMMEDIATE, RETURNING, DARK_THEN_LIGHT, LIGHT_THEN_DARK, REORDERED }

    /** Delay one notification without blocking the EDT or changing the order of the remaining tasks. */
    private class WelcomeNotifications(
        private val delegate: CoroutineDispatcher,
    ) : CoroutineDispatcher() {
        private val hold = AtomicBoolean()
        private val held = AtomicReference<Runnable>()

        suspend fun deliver(
            start: WelcomeStart,
            themes: StudioTestThemeHost,
            afterDelivery: suspend () -> Unit,
        ) {
            val choices =
                when (start) {
                    WelcomeStart.DARK_THEN_LIGHT -> listOf(themes.dark, themes.light)
                    WelcomeStart.LIGHT_THEN_DARK -> listOf(themes.light, themes.dark)
                    WelcomeStart.REORDERED -> listOf(themes.dark)
                    else -> emptyList()
                }
            for (theme in choices) {
                withContext(Dispatchers.EDT) {
                    val bus = ApplicationManager.getApplication().messageBus
                    val listener = bus.syncPublisher(LafManagerListener.TOPIC)
                    if (start == WelcomeStart.REORDERED) {
                        hold.set(true)
                        listener.lookAndFeelChanged(LafManager.getInstance())
                    }
                    themes.switchTo(theme)
                    listener.lookAndFeelChanged(LafManager.getInstance())
                }
                afterDelivery()
                if (start == WelcomeStart.REORDERED) {
                    assertTrue(release())
                    afterDelivery()
                }
            }
        }

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            if (hold.getAndSet(false)) {
                held.set { delegate.dispatch(context, block) }
            } else {
                delegate.dispatch(context, block)
            }
        }

        fun release(): Boolean {
            val task = held.getAndSet(null) ?: return false
            task.run()
            return true
        }
    }

    private fun verifyWelcomeStartup(
        start: WelcomeStart,
        licensed: Boolean = true,
        closeBeforeWelcome: Boolean = false,
    ) = runBlocking {
        val delayedLicense = start != WelcomeStart.IMMEDIATE
        val disposable = Disposer.newDisposable()
        val lifetime = Job(coroutineContext[Job])
        val scheduled = Channel<() -> Unit>(Channel.CONFLATED)
        val scheduler = mockk<LicenseRecheckScheduler>(relaxUnitFun = true)
        every { scheduler.schedule(LicenseRecheckSlot.TRANSITION, any(), any()) } answers {
            check(scheduled.trySend(thirdArg()).isSuccess)
        }
        val application = ApplicationManager.getApplication()
        application.replaceService(LicenseRecheckScheduler::class.java, scheduler, disposable)
        val themes = StudioTestThemeHost()

        suspend fun nativeAccents() =
            withContext(Dispatchers.EDT) {
                val defaults = UIManager.getDefaults()
                AccentUiKeys.managed.associateWith { readRawUiDefault(defaults, it) }
            }

        val previous = nativeAccents()
        mockkObject(AyuLaf)
        try {
            every { AyuLaf.currentTheme(any()) } answers { themes.observe().theme }
            every { AyuLaf.currentThemeName(any()) } answers { assertNotNull(themes.observe().theme).name }
            every { AyuLaf.installedThemes(any()) } answers { themes.installed() }
            withContext(Dispatchers.EDT) {
                registerThemeSchemes(themes)
                application.replaceService(EditorColorsManager::class.java, editorSchemes(themes), disposable)
            }
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                val directory = config.newFolder().toPath()
                if (delayedLicense) withContext(io) { writeWelcomeSettings(directory, start) }
                val storage = StudioPlatformStorage(io, directory)
                val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
                val notifications = WelcomeNotifications(dispatcher)
                val scope = CoroutineScope(coroutineContext + lifetime + notifications)
                val license = AtomicReference(if (delayedLicense) null else true)
                val observed = Channel<Unit>(Channel.CONFLATED)
                val studio =
                    StudioApplicationLifetime(scope, storage) {
                        val result = license.get()
                        observed.trySend(Unit)
                        result
                    }
                val app = studio.platform.studio
                try {
                    studio.licenseChanged()
                    yield()
                    assertEquals(StudioApplicationState.Loading, app.publishedState())
                    val service = mockk<StudioService>()
                    every { service.application } returns studio
                    application.replaceService(StudioService::class.java, service, disposable)
                    val listener: AppLifecycleListener = StudioAppListener()
                    listener.appFrameCreated(mutableListOf())
                    verify(exactly = 0) { service.application }
                    if (closeBeforeWelcome) closeBeforeFocus(studio, directory, io)
                    withContext(Dispatchers.EDT) { listener.welcomeScreenDisplayed() }
                    withTimeout(10.seconds) {
                        observed.receive()
                        var recheck = scheduled.receive()
                        if (delayedLicense) {
                            val before = assertNotNull(app.confirmedDocument())
                            recheck()
                            recheck = scheduled.receive()
                            assertEquals(before, app.confirmedDocument())
                            assertEquals(previous, nativeAccents())
                            observed.tryReceive()
                            notifications.deliver(start, themes) {
                                observed.receive()
                                assertEquals(before, app.readyAuthority()?.document)
                                assertEquals(previous, nativeAccents())
                            }
                            license.set(licensed)
                        }
                        val expected = if (licensed) LicenseEntitlement.LICENSED else LicenseEntitlement.UNLICENSED
                        val confirmed = app.confirmedDocument()?.runtime?.confirmedEntitlement()
                        if (delayedLicense || confirmed != expected) recheck()
                        awaitWelcomeLicense(studio, expected)
                        assertNotNull(studio.platform.observeNativeEntitlement(null, license::get))
                    }
                    assertTrue(assertNotNull(app.confirmedDocument()).currents.projects.isEmpty())
                    if (delayedLicense) {
                        assertWelcomeSettings(assertNotNull(app.confirmedDocument()), themes, start)
                        assertWelcomeAccent(start)
                    }
                } finally {
                    notifications.release()
                    lifetime.cancelAndJoin()
                }
                if (delayedLicense) {
                    val reopened = openPlatformApplication(directory, io)
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(reopened.start())
                        assertWelcomeSettings(assertNotNull(ready.document), themes, start)
                    } finally {
                        reopened.close()
                    }
                }
            }
        } finally {
            lifetime.cancelAndJoin()
            unmockkObject(AyuLaf)
            withContext(Dispatchers.EDT) {
                Disposer.dispose(disposable)
                uiDefaultsOwner.restore(AccentUiKeys.managed)
                previous.forEach(UIManager::put)
            }
        }
    }

    private suspend fun closeBeforeFocus(
        studio: StudioApplicationLifetime,
        directory: Path,
        io: CoroutineDispatcher,
    ) {
        val lifetime = Disposer.newDisposable("Unfocused startup project")
        try {
            val project = directory.resolve("Harbor")
            withContext(io) { Files.createDirectories(project.resolve(Project.DIRECTORY_STORE_FOLDER)) }
            PlatformTestUtil.loadAndOpenProject(project, lifetime)
            assertIs<StudioApplicationState.Ready>(studio.open())
        } finally {
            Disposer.dispose(lifetime)
        }
        assertEquals(Submission.NoChanges, studio.platform.projectActivated())
    }

    private suspend fun awaitWelcomeLicense(
        studio: StudioApplicationLifetime,
        expected: LicenseEntitlement,
    ) {
        val application = studio.platform.studio
        val licensed = expected == LicenseEntitlement.LICENSED
        while (application.confirmedDocument()?.runtime?.confirmedEntitlement() != expected ||
            (licensed && studio.acceptedLegacyView()?.settings?.lastKnownLicensedMs == 0L)
        ) {
            delay(10.milliseconds)
        }
    }

    private suspend fun assertWelcomeAccent(start: WelcomeStart) =
        withContext(Dispatchers.EDT) {
            val expected =
                when (start) {
                    WelcomeStart.DARK_THEN_LIGHT -> "#FFCD66"
                    WelcomeStart.RETURNING -> "#DFBFFF"
                    else -> "#5CCFE6"
                }
            val background = UIManager.getColor("Button.default.startBackground")
            assertEquals(AccentHex.unsafeOf(expected).toColor(), background)
        }

    private fun writeWelcomeSettings(
        directory: Path,
        start: WelcomeStart,
    ) {
        val options = Files.createDirectory(directory.resolve("options"))
        val confirmed = if (start == WelcomeStart.RETURNING) "LICENSED" else "UNKNOWN"
        Files.writeString(
            options.resolve("ayuIslands.xml"),
            """
            <application><component name="AyuIslandsSettings">
                <option name="followSystemAppearance" value="true" />
                <option name="lastConfirmedEntitlement" value="$confirmed" />
                <option name="mirageAccent" value="#DFBFFF" />
                <option name="lastLightAppearanceTheme" value="Ayu Light" />
                <option name="lightAccent" value="#FFCD66" />
                <option name="darkAccent" value="#5CCFE6" />
            </component></application>
            """.trimIndent(),
        )
    }

    private fun assertWelcomeSettings(
        document: StudioDocument,
        themes: StudioTestThemeHost,
        start: WelcomeStart,
    ) {
        with(assertNotNull(StudioLegacyProjection.project(document, StudioTarget.Global)).settings) {
            assertTrue(followSystemAppearance)
            val choseLight = start == WelcomeStart.DARK_THEN_LIGHT || start == WelcomeStart.LIGHT_THEN_DARK
            val night = if (start == WelcomeStart.RETURNING) themes.mirage else themes.dark
            assertEquals(night.name, lastDarkAppearanceTheme)
            assertEquals(if (choseLight) themes.light.name else "Ayu Light", lastLightAppearanceTheme)
            assertEquals("#DFBFFF", mirageAccent)
            assertEquals("#5CCFE6", darkAccent)
            assertEquals("#FFCD66", lightAccent)
        }
    }

    @Test
    fun `platform Apply owns the native theme and scheme through acceptance and rollback`() {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            val directory = config.newFolder().toPath()
            runBlocking {
                val themes = StudioTestThemeHost()
                val nativeTheme = StudioIdeThemeHost()
                val services = Disposer.newDisposable()
                registerThemeSchemes(themes)
                var failBeforeCommit = false
                var entitlement = LicenseEntitlement.UNLICENSED
                val application =
                    platformApplication(directory, io, { entitlement }) {
                        if (failBeforeCommit) {
                            withContext(Dispatchers.EDT) {
                                with(nativeTheme.observe()) {
                                    assertEquals(themes.light, theme)
                                    assertTrue(AyuEditorSchemeBinder.matchesVariant(scheme.name, AyuVariant.LIGHT))
                                }
                            }
                            error("Test fault")
                        }
                    }
                mockkObject(AyuLaf)
                mockkObject(SystemAppearanceProvider)
                try {
                    every { AyuLaf.currentTheme(any()) } answers { themes.observe().theme }
                    every { AyuLaf.currentThemeName(any()) } answers { assertNotNull(themes.observe().theme).name }
                    every { AyuLaf.switchToThemeByName(any(), any(), any()) } returns false
                    every { AyuLaf.installedThemes(any()) } answers { themes.installed() }
                    every { AyuLaf.switchOwnedTheme(any(), any()) } answers {
                        assertTrue(ApplicationManager.getApplication().isDispatchThread)
                        themes.switchTo(secondArg())
                    }
                    withContext(Dispatchers.EDT) {
                        ApplicationManager.getApplication().replaceService(
                            EditorColorsManager::class.java,
                            editorSchemes(themes),
                            services,
                        )
                    }
                    val ready = assertIs<StudioApplicationState.Ready>(application.studio.start())
                    val target = StudioPlatformTargets(ioDispatcher = io).observe(StudioTarget.Global)
                    StudioAccentSettingsScenarios.useApplicationStorage(ready, target)
                    val accepted = verifyQueuedFreeChoices(application, ready, themes.dark.name)
                    val after = withContext(Dispatchers.EDT) { nativeTheme.observe() }
                    with(after) {
                        assertEquals(themes.dark, theme)
                        assertTrue(AyuEditorSchemeBinder.matchesVariant(scheme.name, AyuVariant.DARK))
                    }

                    val popup = StudioQuickSwitcherSession(accepted, target, ready.coordinator) { _, _, _ -> null }
                    failBeforeCommit = true
                    val rollback = popup.chooseTheme(StudioThemeChoice(themes.dark.name, themes.light.name))
                    with(assertIs<Submission.Admitted<ApplyExecution>>(rollback).result) {
                        assertIs<ApplySettlement.NotAccepted>(settlement)
                        assertEquals("Test fault", assertIs<ApplyFailure.Native>(failure).cause.message)
                    }
                    withContext(Dispatchers.EDT) {
                        with(nativeTheme.observe()) {
                            assertEquals(after.theme, theme)
                            assertSame(after.scheme, scheme)
                        }
                    }
                    assertEquals(accepted, ready.document)
                    clickFreeOnboarding(application, "Light", accepted = false)
                    assertEquals(accepted, ready.document)
                    withContext(Dispatchers.EDT) { assertEquals(after.theme, nativeTheme.observe().theme) }

                    failBeforeCommit = false
                    entitlement = LicenseEntitlement.LICENSED
                    every { SystemAppearanceProvider.resolve() } returns SystemAppearanceProvider.Appearance.LIGHT
                    verifySystemThemeRotation(ready, accepted, target.generation, nativeTheme, themes)

                    val observations = Channel<Unit>(Channel.UNLIMITED)
                    every { SystemAppearanceProvider.resolve() } answers {
                        observations.trySend(Unit)
                        SystemAppearanceProvider.Appearance.DARK
                    }
                    val release = CompletableDeferred<Unit>()
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        application.studio.submitWhenReady {
                            release.await()
                            Submission.NoChanges
                        }
                    }
                    try {
                        val first = async { application.projectActivated(syncAppearance = true) }
                        withTimeout(5.seconds) { observations.receive() }
                        val second = async { application.projectActivated(syncAppearance = true) }
                        assertNull(withTimeoutOrNull(250.milliseconds) { observations.receive() })
                        release.complete(Unit)
                        val synced = assertIs<Submission.Admitted<ApplyExecution>>(first.await())
                        assertIs<ApplySettlement.Accepted>(synced.result.settlement)
                        assertEquals(Submission.NoChanges, second.await())
                    } finally {
                        release.complete(Unit)
                    }
                    withContext(Dispatchers.EDT) { assertEquals(themes.dark, nativeTheme.observe().theme) }
                } finally {
                    try {
                        application.close()
                    } finally {
                        withContext(Dispatchers.EDT) { Disposer.dispose(services) }
                        unmockkObject(AyuLaf)
                        unmockkObject(SystemAppearanceProvider)
                    }
                }
            }
        }
    }

    private suspend fun verifyQueuedFreeChoices(
        application: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        darkTheme: String,
    ): StudioDocument {
        val before = assertNotNull(ready.document)
        val previous =
            withContext(Dispatchers.EDT) {
                val defaults = UIManager.getDefaults()
                AccentUiKeys.managed.associateWith { readRawUiDefault(defaults, it) }
            }
        try {
            clickFreeOnboarding(application, "Dark", "Cyan")
            val document = assertNotNull(ready.document)
            val settings = assertNotNull(StudioLegacyProjection.project(document, StudioTarget.Global)).settings
            val cyan = AccentHex.unsafeOf("#5CCFE6")
            assertEquals(darkTheme, settings.lastDarkAppearanceTheme)
            assertEquals(cyan.value, settings.darkAccent)
            with(before) {
                assertEquals(catalog, document.catalog)
                assertEquals(sessions, document.sessions)
            }
            withContext(Dispatchers.EDT) {
                assertEquals(cyan.toColor(), UIManager.getColor("Button.default.startBackground"))
            }
            return document
        } finally {
            withContext(Dispatchers.EDT) {
                uiDefaultsOwner.restore(AccentUiKeys.managed)
                previous.forEach(UIManager::put)
            }
        }
    }

    @Test
    fun `external theme waits for a confirmed Ayu variant before accepting an accent`() =
        runBlocking {
            mockkObject(AyuLaf)
            try {
                var theme = "External theme"
                every { AyuLaf.currentThemeName(any()) } answers { theme }
                withContext(Dispatchers.EDT) {
                    val choices = mutableListOf<FreeOnboardingChoice>()
                    lateinit var complete: (Boolean) -> Unit
                    val panel =
                        renderFreeOnboarding { choice, done ->
                            choices.add(choice)
                            complete = done
                        }
                    val hint = "Choose an Ayu theme to enable accents."
                    panel.verifyAccentStrip(hint)
                    val card =
                        panel
                            .components()
                            .filterIsInstance<JLabel>()
                            .single { it.text == "Dark" }
                            .parent
                    val hover = MouseEvent(card, MouseEvent.MOUSE_ENTERED, 0, 0, 1, 1, 0, false)
                    card.mouseListeners.forEach { it.mouseEntered(hover) }
                    panel.verifyAccentStrip(hint)
                    panel.clickChoice("Cyan")
                    assertTrue(choices.isEmpty(), "An external theme has no accent destination")
                    val dark: FreeOnboardingChoice = FreeOnboardingChoice.Theme(AyuVariant.DARK)
                    panel.clickChoice("Dark")
                    panel.verifyAccentStrip("Applying Ayu theme…")
                    panel.clickChoice("Cyan")
                    complete(false)
                    panel.verifyAccentStrip(hint)
                    panel.clickChoice("Cyan")
                    assertEquals(listOf(dark), choices)

                    panel.clickChoice("Dark")
                    theme = "Ayu Dark (Islands UI)"
                    panel.updateUI()
                    panel.verifyAccentStrip("Applying Ayu theme…")
                    val controls = panel.components
                    attachWelcome(panel)
                    assertContentEquals(controls, panel.components, "Reattaching must keep the existing controls")
                    panel.verifyAccentStrip("Applying Ayu theme…")
                    panel.clickChoice("Cyan")
                    complete(true)
                    panel.verifyAccentStrip(null)
                    assertEquals(listOf(dark, dark), choices)
                    panel.clickChoice("Cyan")
                    val cyan = FreeOnboardingChoice.Accent(AccentHex.unsafeOf("#5CCFE6"))
                    assertEquals(listOf(dark, dark, cyan), choices)
                    complete(true)

                    theme = "External theme"
                    panel.updateUI()
                    panel.verifyAccentStrip(hint)
                    panel.clickChoice("Coral")
                    assertEquals(listOf(dark, dark, cyan), choices)
                    theme = "Ayu Light"
                    attachWelcome(panel)
                    panel.verifyAccentStrip(null)
                    theme = "External theme"
                    panel.clickChoice("Coral")
                    panel.verifyAccentStrip(hint)
                    assertEquals(listOf(dark, dark, cyan), choices)
                }
            } finally {
                unmockkObject(AyuLaf)
            }
        }

    @Test
    fun `free onboarding allows another choice after synchronous rejection`() =
        runBlocking {
            mockkObject(AyuLaf)
            try {
                every { AyuLaf.currentThemeName(any()) } returns "Ayu Mirage"
                withContext(Dispatchers.EDT) {
                    val choices = mutableListOf<FreeOnboardingChoice>()
                    val panel =
                        renderFreeOnboarding { choice, completed ->
                            choices.add(choice)
                            if (choice is FreeOnboardingChoice.Theme) error("Theme rejected")
                            completed(true)
                        }
                    panel.verifyAccentStrip(null)
                    panel.clickChoice("Dark")
                    panel.verifyAccentStrip(null)
                    panel.clickChoice("Cyan")
                    val theme = FreeOnboardingChoice.Theme(AyuVariant.DARK)
                    val accent = FreeOnboardingChoice.Accent(AccentHex.unsafeOf("#5CCFE6"))
                    assertEquals(listOf(theme, accent), choices)
                }
            } finally {
                unmockkObject(AyuLaf)
            }
        }

    private suspend fun clickFreeOnboarding(
        application: StudioPlatformApplication,
        vararg labels: String,
        accepted: Boolean = true,
    ) {
        withTimeout(10.seconds) {
            val completions = Channel<Boolean>(labels.size)
            val panel =
                withContext(Dispatchers.EDT) {
                    val appearance = application.freeOnboardingAppearance(null, this@withTimeout)
                    renderFreeOnboarding { choice, done ->
                        appearance.apply(choice) {
                            done(it)
                            completions.trySend(it).getOrThrow()
                        }
                    }
                }
            withContext(Dispatchers.EDT) {
                labels.forEach { panel.clickChoice(it) }
            }
            repeat(labels.size) { assertEquals(accepted, completions.receive()) }
        }
    }

    private suspend fun renderFreeOnboarding(appearance: FreeOnboardingAppearance): FreeOnboardingPanel {
        val project = mockk<Project>(relaxed = true)
        val editor = FreeOnboardingEditor(project, FreeOnboardingVirtualFile(), appearance)
        val content = assertIs<FreeOnboardingPanel>(editor.component)
        attachWelcome(content)
        return content
    }

    private suspend fun attachWelcome(panel: FreeOnboardingPanel) {
        val attached = AncestorEvent(panel, AncestorEvent.ANCESTOR_ADDED, panel, panel)
        panel.ancestorListeners.forEach { it.ancestorAdded(attached) }
        val nextEvent = CompletableDeferred<Unit>()
        SwingUtilities.invokeLater { nextEvent.complete(Unit) }
        withTimeout(10.seconds) { nextEvent.await() }
    }

    private suspend fun verifySystemThemeRotation(
        ready: StudioApplicationState.Ready,
        document: StudioDocument,
        targetGeneration: Long,
        nativeTheme: StudioIdeThemeHost,
        themes: StudioTestThemeHost,
    ) {
        val current = StudioSessionRecords.current(document, StudioTarget.Global, "system", DraftId("edit"))
        val session = assertNotNull(current)
        val work = session.work
        val rotation = StudioRotationEditing.setEnabled(work.drafts.single(), true)
        val followAppearance = StudioThemeEdit.FollowAppearance(true)
        val shared = StudioThemeEditing.edit(document.shared.system, work.shared, followAppearance)
        val edited = session.copy(work = work.copy(drafts = StudioList(listOf(rotation)), shared = shared))
        val request = ApplyRequest(edited, targetGeneration)
        val originalDefaults =
            withContext(Dispatchers.EDT) {
                val defaults = UIManager.getDefaults()
                AccentUiKeys.managed.associateWith { readRawUiDefault(defaults, it) }
            }
        try {
            val submission = ready.coordinator.submit(request, UUID.randomUUID())
            val accepted =
                with(assertIs<Submission.Admitted<ApplyExecution>>(submission).result) {
                    assertIs<ApplySettlement.Accepted>(settlement, failure.toString())
                }
            val expectedColor =
                with(assertNotNull(accepted.document.runtime.rotation)) {
                    assertEquals(1L, successfulStepSerial)
                    with(assertNotNull(output)) {
                        assertEquals(AyuVariant.LIGHT, variant)
                        AccentHex.unsafeOf(hex).toColor()
                    }
                }
            withContext(Dispatchers.EDT) {
                assertEquals(themes.light, nativeTheme.observe().theme)
                assertEquals(
                    expected = expectedColor,
                    actual = UIManager.getColor("Button.default.startBackground"),
                )
            }
        } finally {
            withContext(Dispatchers.EDT) {
                uiDefaultsOwner.restore(AccentUiKeys.managed)
                originalDefaults.forEach(UIManager::put)
            }
        }
    }

    private fun registerThemeSchemes(themes: StudioTestThemeHost) {
        for (variant in AyuVariant.entries) {
            val scheme = themes.scheme(AyuEditorSchemeBinder.targetSchemeName(variant))
            every { scheme.defaultBackground } returns Color.WHITE
        }
        val initial = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE)
        themes.selectScheme(themes.scheme(initial))
    }

    private fun editorSchemes(themes: StudioTestThemeHost): EditorColorsManager =
        mockk {
            every { globalScheme } answers { themes.active() }
            every { activeVisibleScheme } answers { themes.active() }
            every { allSchemes } returns emptyArray()
            every { getScheme(any()) } answers { themes.find(firstArg()) }
            every { EditorColorsManager::setGlobalScheme.invoke(this@mockk, any()) } answers {
                assertTrue(ApplicationManager.getApplication().isDispatchThread)
                themes.select(assertNotNull(firstArg()))
            }
        }

    private fun platformApplication(
        directory: Path,
        io: CoroutineDispatcher,
        observeEntitlement: () -> LicenseEntitlement,
        beforeCommit: suspend () -> Unit,
    ): StudioPlatformApplication =
        createStudioPlatformApplication(
            storage = StudioPlatformStorage(io, directory),
            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
            observeEntitlement = observeEntitlement,
            applyLeases =
                StudioApplyLeases(
                    acquire = {
                        object : StudioApplyLease {
                            override suspend fun qualifies(): Boolean = true

                            override suspend fun capture(owner: EffectOwner) = null

                            override suspend fun settledRuntime(candidate: StudioDocument) =
                                candidate.runtime.also { beforeCommit() }

                            override suspend fun release(accepted: StudioDocument?) = Unit
                        }
                    },
                    recover = { _, _ -> null },
                ),
        )

    @Test
    fun `system appearance stages both night theme flavors and preserves other settings`() =
        StudioAccentSettingsScenarios.editSystemAppearance()

    @Test
    fun `system accent rules mask an editable profile value until apply`() =
        StudioAccentSettingsScenarios.editSystemAccentRule()

    @Test
    fun `a pending system accent rule replaces a retained color only in draft`() =
        StudioAccentSettingsScenarios.previewChangedSystemRule()

    @Test
    fun `the System rule reveals and persists the migrated disclosure independently of Cancel`() =
        StudioAccentSettingsScenarios.restoreSystemDisclosure()

    @Test
    fun `Apply accepts the existing draft after saving System disclosure`() =
        StudioAccentSettingsScenarios.applyAfterSystemDisclosure()

    @Test
    fun `System disclosure reports failed or unconfirmed saves and preserves the appearance draft`() =
        StudioAccentSettingsScenarios.reportUnconfirmedSystemDisclosure()
}

private fun FreeOnboardingPanel.verifyAccentStrip(hint: String?) {
    val strip =
        components().filterIsInstance<JPanel>().single { it.accessibleContext.accessibleName == "Accent color" }
    assertEquals(hint, strip.accessibleContext.accessibleDescription)
    val message = strip.components.filterIsInstance<JLabel>().single()
    assertEquals(hint != null, message.isVisible)
    if (hint != null) assertEquals(hint, message.text)
    val swatches = strip.components().filterIsInstance<JButton>().toList()
    assertEquals(AYU_ACCENT_PRESETS.map { it.name }, swatches.map { it.accessibleContext.accessibleName })
    for (swatch in swatches) {
        assertEquals(hint == null, swatch.isEnabled)
        assertEquals(hint == null, swatch.parent.isVisible)
    }
}

private fun FreeOnboardingPanel.clickChoice(label: String) {
    val card =
        components().firstNotNullOf { child ->
            when (child) {
                is JLabel -> child.parent.takeIf { child.text == label }
                is JButton -> child.takeIf { it.accessibleContext.accessibleName == label }
                else -> null
            }
        }
    if (card is JButton) return card.doClick(0)
    val click = MouseEvent(card, MouseEvent.MOUSE_CLICKED, 0, 0, 1, 1, 1, false)
    card.mouseListeners.forEach { it.mouseClicked(click) }
}

private fun Container.components(): Sequence<Component> =
    components.asSequence().flatMap { child ->
        sequenceOf(child) + if (child is Container) child.components() else emptySequence()
    }
