package dev.ayuislands.integration

import com.intellij.ide.AppLifecycleListener
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.JDOMUtil
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.ui.ColorPicker
import com.intellij.ui.LicensingFacade
import com.intellij.ui.components.ActionLink
import com.intellij.util.ThrowableRunnable
import dev.ayuislands.StartupLicenseHandler
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ProjectLanguageDetectionListener
import dev.ayuislands.accent.ProjectLanguageDetector
import dev.ayuislands.accent.ProjectLanguageVerdict
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.ScanOutcome
import dev.ayuislands.accent.color.ProjectIconAccentExtractor
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.accent.resolveFocusedProject
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.LicenseRecheckScheduler
import dev.ayuislands.licensing.LicenseRecheckSlot
import dev.ayuislands.onboarding.OnboardingUrls
import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.mappings.AccentMappingsSettings
import dev.ayuislands.studio.StudioAppListener
import dev.ayuislands.studio.StudioApplicationLifetime
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioLicenseListener
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.StudioStartupActivity
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.ui.StudioAccentGroup
import dev.ayuislands.studio.ui.StudioAccentPalette
import dev.ayuislands.studio.ui.StudioProfileControls
import dev.ayuislands.studio.ui.StudioSettingsConfigurable
import dev.ayuislands.syntax.SyntaxIntensityState
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Color
import java.awt.Container
import java.awt.event.FocusEvent
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JMenuItem
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SettingsConfigurableIntegrationTest : BasePlatformTestCase() {
    override fun runBare(testRunnable: ThrowableRunnable<Throwable>) {
        runWithSettingsFailureReport(name, System.getenv("AYU_SETTINGS_FAILURE_REPORT")) {
            super.runBare(testRunnable)
        }
    }

    override fun getProjectDescriptor(): LightProjectDescriptor = SETTINGS_PROJECT

    fun testPluginRegistersStudioLifecycle() {
        val descriptor = requireNotNull(javaClass.classLoader.getResourceAsStream("META-INF/plugin.xml"))
        val plugin = descriptor.use { JDOMUtil.load(it) }
        val listeners = plugin.getChild("applicationListeners").getChildren("listener")
        val appListener = listeners.single { it.getAttributeValue("topic") == AppLifecycleListener::class.java.name }
        val licenseListener =
            listeners.single { it.getAttributeValue("topic") == LicensingFacade.LicenseStateListener::class.java.name }
        assertEquals(StudioAppListener::class.java.name, appListener.getAttributeValue("class"))
        assertEquals(StudioLicenseListener::class.java.name, licenseListener.getAttributeValue("class"))
    }

    fun testLegacySettingsServicesHaveNoPersistenceAuthority() {
        val readers =
            listOf(
                AyuIslandsSettings::class.java,
                AccentMappingsSettings::class.java,
                SyntaxIntensityState::class.java,
            )
        val writers = readers.filter { PersistentStateComponent::class.java.isAssignableFrom(it) }
        assertTrue("Unexpected legacy persistence owners: ${writers.map { it.simpleName }}", writers.isEmpty())
    }

    fun testSettingsAdapterOpensStudio() {
        val licensed = AtomicBoolean(false)
        withStudioService(readLicense = { if (licensed.get()) true else null }) { studio, configDir ->
            val options = Files.createDirectory(configDir.resolve("options"))
            val originals = writeLegacyOptions(options)
            withLicensedProject(studio, licensed) {
                val accepted = requireNotNull(studio.platform.studio.confirmedDocument())
                val record = accepted.currents.projects.single()
                assertEquals(project.name, record.displayName)
                assertEquals(LicenseEntitlement.LICENSED, accepted.runtime.confirmedEntitlement())
                val imported = requireNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
                assertTrue(imported.settings.accentRotationEnabled)
                assertEquals("WAVEFORM", imported.settings.glowShape)
                assertEquals("CYBERPUNK", imported.syntax.selectedPreset)
                assertEquals(
                    listOf("/work/z", "/work/a"),
                    imported.mappings.projectAccents.keys
                        .toList(),
                )
                verifyStudioSettings(StudioSettingsConfigurable())
                val afterPreview = requireNotNull(studio.platform.studio.confirmedDocument())
                assertEquals(accepted.currents, afterPreview.currents)
            }
            originals.forEach {
                val saved = Files.readAllBytes(it.key)
                assertTrue("Opening Studio must preserve ${it.key.fileName}", it.value.contentEquals(saved))
            }
        }
    }

    fun testUnavailableSettingsStillLetUsersReadTheWholeNotice() {
        withStudioService(readLicense = { true }) { studio, _ ->
            PlatformTestUtil.callOnBgtSynchronously({
                runBlocking { studio.platform.close() }
            }, SETTINGS_TIMEOUT_SECONDS)
            val configurable = StudioSettingsConfigurable()
            try {
                val content = configurable.createComponent()
                assertSame(content, configurable.createComponent())
                val notice = descendants(content, JLabel::class.java).single()
                notice.font = notice.font.deriveFont(20f)
                content.setSize(402, 460)
                content.doLayout()
                val scroll = descendants(content, JScrollPane::class.java).single()
                assertTrue(scroll.horizontalScrollBar.isVisible)
                assertTrue(scroll.horizontalScrollBar.maximum >= notice.preferredSize.width)
                assertFalse(configurable.isModified)
            } finally {
                configurable.disposeUIResources()
            }
        }
    }

    fun testModalCancelRetiresDraftDuringLicenseRefresh() {
        val licensed = AtomicBoolean(false)
        val pauseRefresh = AtomicBoolean(false)
        val readingLicense = CountDownLatch(1)
        val resumeRefresh = CountDownLatch(1)
        val readLicense = {
            if (!SwingUtilities.isEventDispatchThread() && pauseRefresh.compareAndSet(true, false)) {
                readingLicense.countDown()
                check(resumeRefresh.await(SETTINGS_TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS))
            }
            licensed.get()
        }
        withStudioService(readLicense) { studio, _ ->
            withLicensedProject(studio, licensed, variant = null) {
                val authority =
                    PlatformTestUtil.callOnBgtSynchronously(
                        {
                            runBlocking {
                                studio.platform.projectActivated()
                                studio.platform.studio.readyAuthority()
                            }
                        },
                        SETTINGS_TIMEOUT_SECONDS,
                    ) ?: error("Settings must have a ready project")
                try {
                    licensed.set(true)
                    pauseRefresh.set(true)
                    studio.licenseChanged()
                    PlatformTestUtil.waitWithEventsDispatching(
                        "A license refresh must have reached the writer before Cancel",
                        { readingLicense.count == 0L },
                        SETTINGS_TIMEOUT_SECONDS,
                    )
                    val retired =
                        runWithModalProgressBlocking(
                            ModalTaskOwner.project(project),
                            "Cancel Ayu settings",
                            TaskCancellation.cancellable(),
                        ) {
                            resumeRefresh.countDown()
                            withTimeoutOrNull(5.seconds) { authority.settings.retireDraft("unsaved") }
                        }
                    assertTrue("Cancel must finish inside its own modal dialog", retired is DraftWriteResult.Saved)
                    assertEquals(LicenseEntitlement.LICENSED, authority.document?.runtime?.confirmedEntitlement())
                } finally {
                    resumeRefresh.countDown()
                }
            }
        }
    }

    fun testOpeningSettingsCanFinishProjectFocusInsideModalProgress() {
        withStudioService(readLicense = { true }) { studio, _ ->
            mockkStatic(::resolveActiveProject, ::resolveFocusedProject)
            try {
                mockkObject(AyuVariant.Companion) {
                    every { resolveActiveProject() } returns project
                    every { resolveFocusedProject() } returns project
                    every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                    isolateLifecycleEditor(testRootDisposable)
                    val retired =
                        runWithModalProgressBlocking(
                            ModalTaskOwner.project(project),
                            "Opening Ayu Islands",
                            TaskCancellation.cancellable(),
                        ) {
                            studio.startProject(project)
                            withTimeoutOrNull(5.seconds) {
                                while (studio.platform.observeNativeEntitlement(project) { true } == null) {
                                    delay(10.milliseconds)
                                }
                                val authority = requireNotNull(studio.platform.studio.readyAuthority())
                                authority.settings.retireDraft("unsaved")
                            }
                        }
                    assertTrue("Project focus must release the Settings writer", retired is DraftWriteResult.Saved)
                }
            } finally {
                unmockkStatic(::resolveActiveProject, ::resolveFocusedProject)
            }
        }
    }

    fun testFirstProjectOnExternalThemeWelcomesBeforeLicenseIsKnown() {
        val licensed = AtomicBoolean(false)
        withStudioService(readLicense = { if (licensed.get()) true else null }) { studio, _ ->
            val onOpened = slot<(WizardAction.Open) -> Unit>()
            val initialTheme = UIManager.getLookAndFeel()
            mockkObject(StartupLicenseHandler) {
                justRun { StartupLicenseHandler.handleWizardAction(any(), project, any(), capture(onOpened)) }
                withLicensedProject(studio, licensed, variant = null) {
                    verify(exactly = 1) {
                        StartupLicenseHandler.handleWizardAction(WizardAction.ShowFreeWizard, project, any(), any())
                    }
                    assertFalse(requireNotNull(studio.acceptedLegacyView()).settings.freeOnboardingShown)
                    onOpened.captured(WizardAction.ShowFreeWizard)
                    PlatformTestUtil.waitWithEventsDispatching(
                        "Only an opened welcome editor should be recorded",
                        { studio.acceptedLegacyView()?.settings?.freeOnboardingShown == true },
                        SETTINGS_TIMEOUT_SECONDS,
                    )
                    val settings = requireNotNull(studio.acceptedLegacyView()).settings
                    assertFalse(settings.premiumOnboardingShown)
                    assertFalse(settings.proDefaultsApplied)
                    assertNull(settings.lastSeenVersion)
                    assertSame(initialTheme, UIManager.getLookAndFeel())
                }
            }
        }
    }

    fun testExternalThemeSkipsWelcomeForReturningUsers() = verifyExternalOnboardingHistory(lastSeenVersion = "2.8.9")

    fun testExternalThemeDoesNotFollowWelcomeWithPremiumWizard() =
        verifyExternalOnboardingHistory(freeOnboardingShown = true)

    fun testExternalWelcomeIgnoresAnAlreadyClosedProject() =
        verifyInterruptedWelcome { studio ->
            val closedProject = mockk<Project>()
            every { closedProject.isDisposed } returns true
            studio.finishProjectStartup(closedProject)
        }

    fun testExternalWelcomeStopsIfTheProjectClosesBeforeScheduling() =
        verifyInterruptedWelcome { studio ->
            val closingProject = mockk<Project>()
            every { closingProject.isDisposed } returnsMany listOf(false, true)
            studio.finishProjectStartup(closingProject)
        }

    fun testExternalWelcomeDoesNotReopenStudioAfterShutdown() =
        verifyInterruptedWelcome { studio ->
            studio.platform.close()
            studio.finishProjectStartup(project)
            assertSame(StudioApplicationState.Closed, studio.platform.studio.publishedState())
        }

    private fun verifyInterruptedWelcome(finishStartup: suspend (StudioApplicationLifetime) -> Unit) {
        withStudioService(readLicense = { null }) { studio, _ ->
            mockkObject(AyuVariant.Companion, StartupLicenseHandler) {
                every { AyuVariant.detect() } returns null
                justRun { StartupLicenseHandler.handleWizardAction(any(), any(), any(), any()) }
                PlatformTestUtil.callOnBgtSynchronously({
                    runBlocking {
                        assertTrue(studio.open() is StudioApplicationState.Ready)
                        assertFalse(requireNotNull(studio.acceptedLegacyView()).settings.freeOnboardingShown)
                        finishStartup(studio)
                    }
                }, SETTINGS_TIMEOUT_SECONDS)
                verify(exactly = 0) { StartupLicenseHandler.handleWizardAction(any(), any(), any(), any()) }
            }
        }
    }

    private fun verifyExternalOnboardingHistory(
        lastSeenVersion: String? = null,
        freeOnboardingShown: Boolean = false,
    ) {
        val licensed = AtomicBoolean(true)
        withStudioService(readLicense = licensed::get) { studio, configDir ->
            val options = Files.createDirectory(configDir.resolve("options"))
            val version = lastSeenVersion?.let { """<option name="lastSeenVersion" value="$it" />""" }.orEmpty()
            Files.writeString(
                options.resolve("ayuIslands.xml"),
                """
                <application><component name="AyuIslandsSettings">
                    $version
                    <option name="freeOnboardingShown" value="$freeOnboardingShown" />
                </component></application>
                """.trimIndent(),
            )
            mockkObject(StartupLicenseHandler) {
                justRun { StartupLicenseHandler.handleWizardAction(any(), any(), any(), any()) }
                withLicensedProject(studio, licensed, variant = null) {
                    verify(exactly = 0) { StartupLicenseHandler.handleWizardAction(any(), any(), any(), any()) }
                    val settings = requireNotNull(studio.acceptedLegacyView()).settings
                    assertEquals(freeOnboardingShown, settings.freeOnboardingShown)
                    assertEquals(lastSeenVersion, settings.lastSeenVersion)
                    assertFalse(settings.premiumOnboardingShown)
                    assertFalse(settings.proDefaultsApplied)
                }
            }
        }
    }

    fun testStudioSettingsOpensWithAnExternalTheme() {
        withStudioService(readLicense = { false }) { studio, _ ->
            val configurable = StudioSettingsConfigurable()
            mockkStatic(::resolveActiveProject, ::resolveFocusedProject)
            try {
                mockkObject(AyuVariant.Companion) {
                    every { AyuVariant.detect() } returns null
                    every { resolveActiveProject() } returns null
                    every { resolveFocusedProject() } returns null

                    assertEquals("Ayu Islands", configurable.displayName)
                    assertFalse(configurable.isModified)
                    val content = requireNotNull(configurable.createComponent())
                    assertTrue(descendants(content, StudioProfileControls::class.java).isNotEmpty())
                    assertFalse(configurable.isModified)
                    val global = requireNotNull(studio.platform.studio.confirmedDocument())
                    assertTrue(global.currents.projects.isEmpty())
                    verifyCommunityLinks(content)
                }
            } finally {
                configurable.disposeUIResources()
                unmockkStatic(::resolveActiveProject, ::resolveFocusedProject)
            }
        }
    }

    private fun verifyCommunityLinks(content: Container) {
        mockkStatic(BrowserUtil::class)
        try {
            justRun { BrowserUtil.browse(any<String>()) }
            val community = descendants(content, ActionLink::class.java).single { it.text == "Community" }
            val actions = community.componentPopupMenu.components.filterIsInstance<JMenuItem>()
            actions.single { it.text == "Share Your Setup" }.doClick(0)
            actions.single { it.text == "Request a Feature" }.doClick(0)
            verify(exactly = 1) { BrowserUtil.browse(OnboardingUrls.DISCUSSIONS_SHOW_SETUP) }
            verify(exactly = 1) { BrowserUtil.browse(OnboardingUrls.DISCUSSIONS_FEATURE_REQUESTS) }
        } finally {
            unmockkStatic(BrowserUtil::class)
        }
    }

    fun testStartupPinsProjectIconInStudio() {
        val licensed = AtomicBoolean(false)
        withStudioService(readLicense = licensed::get) { studio, configDir ->
            val options = Files.createDirectory(configDir.resolve("options"))
            Files.writeString(
                options.resolve("ayuIslands.xml"),
                """
                <application><component name="AyuIslandsSettings">
                    <option name="projectIconAccentEnabled" value="true" />
                </component></application>
                """.trimIndent(),
            )
            val projectKey = requireNotNull(AccentResolver.projectKey(project))
            val iconDir = Files.createDirectories(configDir.resolve(".idea"))
            val icon = iconDir.resolve("icon.png").toFile()
            val image = BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)
            val pixels = IntArray(4) { Color(0xF07178).rgb }
            image.setRGB(0, 0, 2, 2, pixels, 0, 2)
            assertTrue(ImageIO.write(image, "png", icon))
            val expected = requireNotNull(ProjectIconAccentExtractor.extract(icon))

            mockkObject(ProjectIconAccentExtractor) {
                every { ProjectIconAccentExtractor.projectIconFile(projectKey) } returns icon
                PlatformTestUtil.callOnBgtSynchronously({
                    runBlocking { StudioStartupActivity().execute(project) }
                }, SETTINGS_TIMEOUT_SECONDS)
                val unlicensed = requireNotNull(studio.platform.studio.confirmedDocument())
                val admittedProject = unlicensed.currents.projects.single()
                val importedOptions = requireNotNull(StudioLegacyProjection.project(unlicensed, StudioTarget.Global))
                assertEquals(project.name, admittedProject.displayName)
                assertTrue(importedOptions.settings.projectIconAccentEnabled)
                assertNull(importedOptions.mappings.projectAccents[projectKey])
                verify(exactly = 0) { ProjectIconAccentExtractor.projectIconFile(projectKey) }

                licensed.set(true)
                PlatformTestUtil.callOnBgtSynchronously({
                    runBlocking {
                        StudioStartupActivity().execute(project)
                        studio.startProject(project)
                    }
                }, SETTINGS_TIMEOUT_SECONDS)
                verify(exactly = 1) { ProjectIconAccentExtractor.projectIconFile(projectKey) }
            }

            val accepted = requireNotNull(studio.platform.studio.confirmedDocument())
            val imported = requireNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
            assertEquals(expected.value, imported.mappings.projectAccents[projectKey])
            assertEquals(project.name, imported.mappings.projectDisplayNames[projectKey])
            assertFalse(Files.exists(options.resolve("ayuIslandsAccentMappings.xml")))
        }
    }

    fun testStudioStartupRefreshesAccentAfterLanguageScan() = verifyStudioScanRefresh(AyuVariant.MIRAGE)

    fun testStudioStartupRefreshesAutomaticExternalAccentAfterLanguageScan() = verifyStudioScanRefresh(null)

    private fun verifyStudioScanRefresh(variant: AyuVariant?) {
        val licensed = AtomicBoolean(variant == null)
        val verdict = AtomicReference<ProjectLanguageVerdict>(ProjectLanguageVerdict.Empty)
        withStudioService(readLicense = { if (licensed.get()) true else null }) { studio, configDir ->
            val options = Files.createDirectory(configDir.resolve("options"))
            Files.writeString(
                options.resolve("ayuIslands.xml"),
                """
                <application><component name="AyuIslandsSettings">
                    <option name="freeOnboardingShown" value="true" />
                    <option name="premiumOnboardingShown" value="true" />
                    <option name="externalThemeEnhancementsEnabled" value="true" />
                    <option name="externalThemeQuickSwitcherEnabled" value="true" />
                    <option name="externalThemeAccentSource" value="AUTOMATIC" />
                </component></application>
                """.trimIndent(),
            )
            val mappingsFile = options.resolve("ayuIslandsAccentMappings.xml")
            val projectKey = requireNotNull(AccentResolver.projectKey(project))
            val original =
                """
                <application><component name="AyuIslandsAccentMappings">
                    <option name="languageAccents"><map>
                        <entry key="kotlin" value="#5CCFE6" />
                    </map></option>
                    <option name="projectFallbackAccents"><map>
                        <entry key="$projectKey" value="#F07178" />
                    </map></option>
                </component></application>
                """.trimIndent()
            Files.writeString(mappingsFile, original)
            mockkObject(ProjectLanguageDetector) {
                every { ProjectLanguageDetector.verdict(project, any()) } answers { verdict.get() }
                every { ProjectLanguageDetector.cachedVerdict(any()) } answers { verdict.get() }
                withLicensedProject(studio, licensed, variant) {
                    val accepted = requireNotNull(studio.platform.studio.confirmedDocument())
                    val imported = requireNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
                    assertEquals("#5CCFE6", imported.mappings.languageAccents["kotlin"])
                    assertEquals("#F07178", imported.mappings.projectFallbackAccents[projectKey])
                    PlatformTestUtil.waitWithEventsDispatching(
                        "Studio must publish the opening accent before the scan",
                        { studio.quickSwitcherAccent() != null },
                        SETTINGS_TIMEOUT_SECONDS,
                    )
                    val scans = project.messageBus.syncPublisher(ProjectLanguageDetectionListener.TOPIC)
                    verdict.set(ProjectLanguageVerdict.Detected("kotlin", mapOf("kotlin" to 10L)))
                    scans.scanCompleted(ScanOutcome.Detected("kotlin"))
                    val kotlinAccent = ResolvedAccent(AccentResolver.Source.LANGUAGE_OVERRIDE, "#5CCFE6")
                    PlatformTestUtil.waitWithEventsDispatching(
                        "The settled scan must publish the imported Kotlin accent in Studio",
                        { studio.quickSwitcherAccent() == kotlinAccent },
                        SETTINGS_TIMEOUT_SECONDS,
                    )

                    verdict.set(ProjectLanguageVerdict.Empty)
                    scans.scanCompleted(ScanOutcome.Unavailable)
                    PlatformTestUtil.callOnBgtSynchronously({
                        runBlocking { studio.platform.projectActivated() }
                    }, SETTINGS_TIMEOUT_SECONDS)
                    assertEquals(kotlinAccent, studio.quickSwitcherAccent())

                    verdict.set(ProjectLanguageVerdict.NoWinner(mapOf("kotlin" to 5L, "java" to 5L)))
                    scans.scanCompleted(ScanOutcome.Polyglot)
                    val fallback = ResolvedAccent(AccentResolver.Source.PROJECT_FALLBACK, "#F07178")
                    PlatformTestUtil.waitWithEventsDispatching(
                        "The polyglot scan must publish the imported project fallback in Studio",
                        { studio.quickSwitcherAccent()?.hex == fallback.hex },
                        SETTINGS_TIMEOUT_SECONDS,
                    )
                    assertEquals(fallback, studio.quickSwitcherAccent())
                    with(requireNotNull(studio.platform.studio.confirmedDocument())) {
                        assertEquals(accepted.currents, currents)
                        assertEquals(accepted.shared.mappings, shared.mappings)
                    }
                }
            }
            assertEquals(original, Files.readString(mappingsFile))
        }
    }

    private fun withLicensedProject(
        studio: StudioApplicationLifetime,
        licensed: AtomicBoolean,
        variant: AyuVariant? = AyuVariant.MIRAGE,
        exercise: () -> Unit,
    ) {
        mockkStatic(::resolveActiveProject, ::resolveFocusedProject)
        try {
            mockkObject(AyuVariant.Companion) {
                every { resolveActiveProject() } returns project
                every { resolveFocusedProject() } returns project
                every { AyuVariant.detect() } returns variant
                isolateLifecycleEditor(testRootDisposable)
                val retryStartup = slot<() -> Unit>()
                val scheduler = mockk<LicenseRecheckScheduler>(relaxUnitFun = true)
                justRun { scheduler.schedule(LicenseRecheckSlot.STARTUP, any(), capture(retryStartup)) }
                ApplicationManager.getApplication().replaceService(
                    LicenseRecheckScheduler::class.java,
                    scheduler,
                    testRootDisposable,
                )
                PlatformTestUtil.callOnBgtSynchronously({
                    runBlocking { StudioStartupActivity().execute(project) }
                }, SETTINGS_TIMEOUT_SECONDS)
                if (variant != null) {
                    licensed.set(true)
                    retryStartup.captured()
                    PlatformTestUtil.waitWithEventsDispatching(
                        "The scheduled startup retry must apply the licensed startup defaults",
                        {
                            val accepted = studio.platform.studio.confirmedDocument()
                            val projected = accepted?.let { StudioLegacyProjection.project(it, StudioTarget.Global) }
                            projected?.settings?.proDefaultsApplied == true
                        },
                        SETTINGS_TIMEOUT_SECONDS,
                    )
                }
                assertTrue(
                    PlatformTestUtil.callOnBgtSynchronously(
                        { runBlocking { studio.platform.studio.publishedState() } },
                        SETTINGS_TIMEOUT_SECONDS,
                    ) is StudioApplicationState.Ready,
                )
                exercise()
            }
        } finally {
            unmockkStatic(::resolveActiveProject, ::resolveFocusedProject)
        }
    }

    private fun withStudioService(
        readLicense: () -> Boolean? = LicenseChecker::isLicensed,
        exercise: (StudioApplicationLifetime, Path) -> Unit,
    ) {
        val config = createTempDirectory("ayu-studio-settings-entry")
        val defaults = UIManager.getDefaults()
        val before = AccentUiKeys.managed.associateWith { readRawUiDefault(defaults, it) }
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            val lifetime = SupervisorJob()
            val storage = StudioPlatformStorage(io, config)
            val studio = StudioApplicationLifetime(CoroutineScope(lifetime), storage, readLicense)
            val service = mockk<StudioService> { every { application } returns studio }
            ApplicationManager.getApplication().replaceService(StudioService::class.java, service, testRootDisposable)
            try {
                exercise(studio, config)
            } finally {
                PlatformTestUtil.callOnBgtSynchronously(
                    {
                        runBlocking { lifetime.cancelAndJoin() }
                        config.toFile().deleteRecursively()
                    },
                    SETTINGS_TIMEOUT_SECONDS,
                )
                uiDefaultsOwner.restore(AccentUiKeys.managed)
                before.forEach(UIManager::put)
            }
        }
    }

    private fun writeLegacyOptions(options: Path): Map<Path, ByteArray> {
        val files =
            mapOf(
                "ayuIslands.xml" to
                    """
                    <application><component name="AyuIslandsSettings">
                        <option name="glowShape" value="WAVEFORM" />
                        <option name="accentRotationEnabled" value="true" />
                    </component></application>
                    """.trimIndent(),
                "ayu-islands-syntax-intensity.xml" to
                    """
                    <application><component name="AyuIslandsSyntaxIntensityState">
                        <option name="selectedPreset" value="CYBERPUNK" />
                    </component></application>
                    """.trimIndent(),
                "ayuIslandsAccentMappings.xml" to
                    """
                    <application><component name="AyuIslandsAccentMappings">
                        <option name="projectAccents"><map>
                            <entry key="/work/z" value="#5CCFE6" />
                            <entry key="/work/a" value="#F07178" />
                        </map></option>
                    </component></application>
                    """.trimIndent(),
            )
        return files.entries.associate {
            val bytes = it.value.encodeToByteArray()
            Files.write(options.resolve(it.key), bytes) to bytes
        }
    }

    private fun verifyStudioSettings(configurable: Configurable) {
        mockkStatic(ColorPicker::class)
        try {
            val content = requireNotNull(configurable.createComponent())
            assertSame(content, configurable.createComponent())
            val tabs = descendants(content, JTabbedPane::class.java).single()
            assertEquals(
                listOf("Accent", "Font", "Glow", "Syntax", "VCS", "Workspace", "Plugins"),
                List(tabs.tabCount, tabs::getTitleAt),
            )
            configurable.reset()
            assertTrue("Let the active page own scrolling in Settings", configurable is Configurable.NoScroll)
            verifyPageScrolling(content, tabs)
            assertTrue(
                "Studio Settings must show profile controls",
                descendants(content, StudioProfileControls::class.java).isNotEmpty(),
            )
            assertFalse(configurable.isModified)
            val palette =
                descendants(content, StudioAccentPalette::class.java).single { candidate ->
                    descendants(candidate, ActionLink::class.java).any { it.text == "Shuffle" }
                }
            val custom = descendants(palette, JLabel::class.java).single { it.text == "Custom" }.labelFor as JButton
            every {
                ColorPicker.showDialog(any(), "Choose Accent Color", any(), false, emptyList(), false)
            } returnsMany listOf(null, Color(0x5CCFE6))
            val accentSample =
                descendants(content, JComponent::class.java)
                    .single { it.accessibleContext?.accessibleName == "Global accent sample" }
                    .accessibleContext
            val current = accentSample.accessibleDescription
            custom.doClick()
            assertFalse(configurable.isModified)
            assertEquals(current, accentSample.accessibleDescription)
            custom.doClick()
            assertTrue(configurable.isModified)
            assertEquals("Global accent sample · #5CCFE6", accentSample.accessibleDescription)
            mockkObject(ContrastAwareColorGenerator) {
                every { ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE) } returns "#FFA659"
                descendants(palette, ActionLink::class.java).single { it.text == "Shuffle" }.doClick()
                assertEquals("Global accent sample · #FFA659", accentSample.accessibleDescription)
            }
            verifyExternalAccentPicker(content, palette)
            val saved = descendants(content, ActionLink::class.java).single { it.text == "Saved custom · #5CCFE6" }
            configurable.reset()
            assertFalse(configurable.isModified)
            assertEquals(current, accentSample.accessibleDescription)
            assertFalse(saved.isEnabled)
        } finally {
            configurable.disposeUIResources()
            unmockkStatic(ColorPicker::class)
        }
    }

    private fun verifyExternalAccentPicker(
        content: Container,
        profilePalette: StudioAccentPalette,
    ) {
        val sections = descendants(content, JTabbedPane::class.java).single()
        sections.selectedIndex = sections.indexOfTab("Plugins")
        val palette = descendants(content, StudioAccentPalette::class.java).single { it !== profilePalette }
        val custom = descendants(palette, JButton::class.java).single { it.text == "Custom…" }
        every { ColorPicker.showDialog(any(), "Choose External Accent", any(), false, emptyList(), false) } returns null
        custom.doClick()
        verify(exactly = 1) {
            ColorPicker.showDialog(any(), "Choose External Accent", any(), false, emptyList(), false)
        }
    }

    private fun verifyPageScrolling(
        content: JComponent,
        tabs: JTabbedPane,
    ) {
        for (index in 0 until tabs.tabCount) {
            assertTrue(tabs.getTitleAt(index), tabs.getComponentAt(index) is JScrollPane)
        }
        val page = tabs.selectedComponent as JScrollPane
        val groups = descendants(page, StudioAccentGroup::class.java)
        val headings = groups.map { group -> group.components.filterIsInstance<JToggleButton>().single() }
        val first = headings.first()
        val last = groups.last()
        val status = descendants(content, JLabel::class.java).single { it.text == "No pending changes" }

        fun layout(panel: Container) {
            panel.doLayout()
            panel.components.filterIsInstance<Container>().forEach(::layout)
        }

        fun scrollToEnd(): Int {
            repeat(4) { layout(content) }
            val bar = page.verticalScrollBar
            bar.value = bar.maximum
            layout(content)
            val visible = page.viewport.viewRect
            val tail = SwingUtilities.convertRectangle(last.parent, last.bounds, page.viewport.view)
            assertTrue("Last section should be reachable", visible.contains(tail))
            assertTrue("No blank page after the last section", visible.maxY - tail.maxY <= last.height)
            val label = SwingUtilities.convertRectangle(status.parent, status.bounds, content)
            val pageTop = SwingUtilities.convertPoint(page, 0, 0, content).y
            assertTrue("Status must stay above the page", label.maxY <= pageTop)
            return bar.value
        }

        for (width in listOf(829, 402, 829)) {
            content.setSize(width, 550)
            val collapsed = scrollToEnd()
            first.doClick(0)
            assertTrue(scrollToEnd() > collapsed)
            first.doClick(0)
            assertEquals(collapsed, scrollToEnd())
            verifyKeyboardScroll(page, headings.last())
        }
        page.verticalScrollBar.value = 0
    }

    private fun verifyKeyboardScroll(
        page: JScrollPane,
        last: JToggleButton,
    ) {
        fun focus(cause: FocusEvent.Cause) {
            val event = FocusEvent(last, FocusEvent.FOCUS_GAINED, false, null, cause)
            last.focusListeners.forEach { it.focusGained(event) }
        }

        val viewport = page.viewport
        val target = SwingUtilities.convertRectangle(last.parent, last.bounds, viewport.view)
        for (direction in listOf(FocusEvent.Cause.TRAVERSAL_FORWARD, FocusEvent.Cause.TRAVERSAL_BACKWARD)) {
            page.verticalScrollBar.value = 0
            focus(FocusEvent.Cause.ACTIVATION)
            focus(FocusEvent.Cause.MOUSE_EVENT)
            assertEquals(0, page.verticalScrollBar.value)
            assertFalse(viewport.viewRect.contains(target))
            focus(direction)
            assertTrue("Keep the focused heading in view on $direction", viewport.viewRect.contains(target))
        }
    }

    private fun <T : java.awt.Component> descendants(
        root: java.awt.Component,
        type: Class<T>,
        found: MutableList<T> = mutableListOf(),
    ): List<T> {
        if (type.isInstance(root)) {
            found += type.cast(root)
        }
        if (root is Container) {
            root.components.forEach { descendants(it, type, found) }
        }
        return found
    }

    private companion object {
        // A cold native startup can confirm several durable Apply journals before the settings open.
        const val SETTINGS_TIMEOUT_SECONDS = 45
        val SETTINGS_PROJECT = LightProjectDescriptor()
    }
}
