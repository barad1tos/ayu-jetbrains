package dev.ayuislands.integration

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.testFramework.LightProjectDescriptor
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.ui.ColorPicker
import com.intellij.ui.components.ActionLink
import dev.ayuislands.accent.AccentApplicator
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
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.LicenseRecheckScheduler
import dev.ayuislands.licensing.LicenseRecheckSlot
import dev.ayuislands.onboarding.OnboardingUrls
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.settings.AyuIslandsConfigurable
import dev.ayuislands.settings.AyuIslandsEffectsPanel
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.studio.StudioApplicationLifetime
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.StudioStartupActivity
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.ui.StudioAccentPalette
import dev.ayuislands.studio.ui.StudioProfileControls
import dev.ayuislands.studio.ui.StudioSettingsConfigurable
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import java.awt.Color
import java.awt.Container
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JTabbedPane
import javax.swing.UIManager
import kotlin.io.path.createTempDirectory

class SettingsConfigurableIntegrationTest : BasePlatformTestCase() {
    override fun getProjectDescriptor(): LightProjectDescriptor = SETTINGS_PROJECT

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
            for ((file, original) in originals) {
                val saved = Files.readAllBytes(file)
                assertTrue("Opening Studio must preserve ${file.fileName}", original.contentEquals(saved))
            }
        }
    }

    fun testStudioSettingsOpensWithAnExternalTheme() {
        withStudioService(readLicense = { false }) { studio, _ ->
            val configurable = StudioSettingsConfigurable()
            try {
                mockkObject(AccentApplicator, AyuVariant.Companion) {
                    every { AccentApplicator.resolveFocusedProject() } returns null
                    every { AyuVariant.detect() } returns null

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
            }
        }
    }

    private fun verifyCommunityLinks(content: Container) {
        mockkStatic(BrowserUtil::class)
        try {
            justRun { BrowserUtil.browse(any<String>()) }
            val links = descendants(content, ActionLink::class.java)
            links.single { it.text == "Share Your Setup" }.doClick()
            links.single { it.text == "Request a Feature" }.doClick()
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
                    val after = requireNotNull(studio.platform.studio.confirmedDocument())
                    assertEquals(accepted.currents, after.currents)
                    assertEquals(accepted.shared.mappings, after.shared.mappings)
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
        mockkStatic(::resolveActiveProject)
        try {
            mockkObject(AccentApplicator, AyuVariant.Companion) {
                every { resolveActiveProject() } returns project
                every { AccentApplicator.resolveFocusedProject() } returns project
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
            unmockkStatic(::resolveActiveProject)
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
        return files.entries.associate { (name, xml) ->
            val bytes = xml.encodeToByteArray()
            Files.write(options.resolve(name), bytes) to bytes
        }
    }

    private fun verifyStudioSettings(configurable: Configurable) {
        mockkStatic(ColorPicker::class)
        try {
            val content = requireNotNull(configurable.createComponent())
            assertSame(content, configurable.createComponent())
            configurable.reset()
            assertTrue(
                "Studio Settings must show profile controls",
                descendants(content, StudioProfileControls::class.java).isNotEmpty(),
            )
            assertFalse(configurable.isModified)
            val palette =
                descendants(content, StudioAccentPalette::class.java).single { candidate ->
                    descendants(candidate, JButton::class.java).any { it.text == "Shuffle" }
                }
            val custom = descendants(palette, JButton::class.java).single { it.text == "Custom…" }
            every {
                ColorPicker.showDialog(any(), "Choose Accent Color", any(), false, emptyList(), false)
            } returnsMany listOf(null, Color(0x5CCFE6))
            val accentSample =
                descendants(content, JLabel::class.java).single { it.text.startsWith("Global accent sample ·") }
            val current = accentSample.text
            custom.doClick()
            assertFalse(configurable.isModified)
            assertEquals(current, accentSample.text)
            custom.doClick()
            assertTrue(configurable.isModified)
            assertTrue("Global accent sample · #5CCFE6".equals(accentSample.text, ignoreCase = true))
            mockkObject(ContrastAwareColorGenerator) {
                every { ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE) } returns "#FFA659"
                descendants(palette, JButton::class.java).single { it.text == "Shuffle" }.doClick()
                assertEquals("Global accent sample · #FFA659", accentSample.text)
            }
            verifyExternalAccentPicker(content, palette)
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

    fun testConfigurableCreatesComponent() {
        val configurable = AyuIslandsConfigurable()
        try {
            val component = configurable.createComponent()
            assertNotNull("Configurable must produce a non-null component", component)
        } finally {
            configurable.disposeUIResources()
        }
    }

    fun testConfigurableIsNotModifiedByDefault() {
        val configurable = AyuIslandsConfigurable()
        try {
            configurable.createComponent()
            assertFalse(
                "Fresh configurable must not report modified",
                configurable.isModified,
            )
        } finally {
            configurable.disposeUIResources()
        }
    }

    fun testConfigurableExposesPluginsTabByDefault() {
        val configurable = AyuIslandsConfigurable()
        try {
            val component = configurable.createComponent()
            val tabTitles =
                collectTabbedPanes(component)
                    .flatMap { tabbedPane ->
                        (0 until tabbedPane.tabCount).map(tabbedPane::getTitleAt)
                    }

            assertTrue(
                "Plugins tab must stay reachable when Settings opens outside an Ayu theme",
                tabTitles.contains("Plugins"),
            )
        } finally {
            configurable.disposeUIResources()
        }
    }

    fun testConfigurableDelegatesModifiedResetAndApplyToItsSession() {
        val settings = AyuIslandsSettings.getInstance()
        val storedIgnoreSetting = settings.state.ignorePluginSyntaxColorsEnabled
        val configurable = AyuIslandsConfigurable()
        try {
            val component = configurable.createComponent()
            val checkbox =
                descendants(component, JCheckBox::class.java)
                    .single { it.text == ".ignore syntax colors" }

            assertEquals(storedIgnoreSetting, checkbox.isSelected)
            checkbox.doClick()
            assertTrue(configurable.isModified)

            configurable.reset()
            assertEquals(storedIgnoreSetting, checkbox.isSelected)
            assertFalse(configurable.isModified)

            checkbox.doClick()
            configurable.apply()
            assertEquals(!storedIgnoreSetting, settings.state.ignorePluginSyntaxColorsEnabled)
            assertFalse(configurable.isModified)
        } finally {
            settings.state.ignorePluginSyntaxColorsEnabled = storedIgnoreSetting
            configurable.disposeUIResources()
        }
    }

    fun testConfigurableClosesReplacedAndDisposedSessions() {
        mockkConstructor(AyuIslandsEffectsPanel::class)
        val configurable = AyuIslandsConfigurable()
        try {
            configurable.createPanel()
            configurable.createPanel()

            verify(exactly = 1) { anyConstructed<AyuIslandsEffectsPanel>().dispose() }

            configurable.disposeUIResources()

            verify(exactly = 2) { anyConstructed<AyuIslandsEffectsPanel>().dispose() }
        } finally {
            configurable.disposeUIResources()
            unmockkConstructor(AyuIslandsEffectsPanel::class)
        }
    }

    fun testConfigurableCapturesEditorContextBeforeCancellingThePreviousSession() {
        val events = mutableListOf<String>()
        mockkConstructor(AyuIslandsEffectsPanel::class)
        every { anyConstructed<AyuIslandsEffectsPanel>().cancel() } answers {
            events += "cancel"
        }
        val configurable =
            AyuIslandsConfigurable {
                events += "capture"
                SettingsOpenContext(project = null, activeFile = null)
            }
        try {
            configurable.createPanel()
            events.clear()

            configurable.createPanel()

            assertEquals(listOf("capture", "cancel"), events.take(2))
        } finally {
            configurable.disposeUIResources()
            unmockkConstructor(AyuIslandsEffectsPanel::class)
        }
    }

    private fun collectTabbedPanes(
        root: java.awt.Component,
        found: MutableList<JTabbedPane> = mutableListOf(),
    ): List<JTabbedPane> {
        if (root is JTabbedPane) {
            found += root
        }
        if (root is Container) {
            root.components.forEach { collectTabbedPanes(it, found) }
        }
        return found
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
        const val SETTINGS_TIMEOUT_SECONDS = 10
        val SETTINGS_PROJECT = LightProjectDescriptor()
    }
}
