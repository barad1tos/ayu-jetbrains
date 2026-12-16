package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import dev.ayuislands.settings.AyuIslandsConfigurable
import dev.ayuislands.settings.AyuIslandsEffectsPanel
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.studio.StudioApplicationLifetime
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.StudioStartupActivity
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.ui.StudioProfileControls
import dev.ayuislands.studio.ui.StudioSettingsConfigurable
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import java.awt.Container
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import javax.swing.JCheckBox
import javax.swing.JTabbedPane
import kotlin.io.path.createTempDirectory

class SettingsConfigurableIntegrationTest : BasePlatformTestCase() {
    fun testSettingsAdapterOpensStudio() =
        withStudioService { studio, configDir ->
            val options = Files.createDirectory(configDir.resolve("options"))
            val originals = writeLegacyOptions(options)
            PlatformTestUtil.callOnBgtSynchronously({
                runBlocking { StudioStartupActivity().execute(project) }
            }, SETTINGS_TIMEOUT_SECONDS)
            val accepted = requireNotNull(studio.platform.studio.confirmedDocument())
            val record = accepted.currents.projects.single()
            assertEquals(project.name, record.displayName)
            val imported = requireNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
            assertTrue(imported.settings.accentRotationEnabled)
            assertEquals("WAVEFORM", imported.settings.glowShape)
            assertEquals("CYBERPUNK", imported.syntax.selectedPreset)
            val projectAccents = imported.mappings.projectAccents
            assertEquals(listOf("/work/z", "/work/a"), projectAccents.keys.toList())
            verifyStudioSettings(StudioSettingsConfigurable())
            for ((file, original) in originals) {
                val saved = Files.readAllBytes(file)
                assertTrue("Opening Studio must preserve ${file.fileName}", original.contentEquals(saved))
            }
        }

    private fun withStudioService(exercise: (StudioApplicationLifetime, Path) -> Unit) {
        val config = createTempDirectory("ayu-studio-settings-entry")
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            val lifetime = SupervisorJob()
            val studio = StudioApplicationLifetime(CoroutineScope(lifetime), StudioPlatformStorage(io, config))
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
        try {
            val content = requireNotNull(configurable.createComponent())
            configurable.reset()
            assertTrue(
                "Studio Settings must show profile controls",
                descendants(content, StudioProfileControls::class.java).isNotEmpty(),
            )
            assertFalse(configurable.isModified)
        } finally {
            configurable.disposeUIResources()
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
    }
}
