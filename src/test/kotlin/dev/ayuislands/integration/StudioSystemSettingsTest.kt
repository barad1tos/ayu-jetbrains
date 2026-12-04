package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.replaceService
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.studio.StudioApplication
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioTestThemeHost
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioIdeThemeHost
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioAccentSettingsScenarios
import dev.ayuislands.theme.AyuEditorSchemeBinder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioSystemSettingsTest {
    @get:Rule
    val app = ApplicationRule()

    @get:Rule
    val config = TemporaryFolder()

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
                val application =
                    platformApplication(directory, io) {
                        if (failBeforeCommit) {
                            withContext(Dispatchers.EDT) {
                                val written = nativeTheme.observe()
                                assertEquals(themes.light, written.theme)
                                assertTrue(AyuEditorSchemeBinder.matchesVariant(written.scheme.name, AyuVariant.LIGHT))
                            }
                            error("Test fault")
                        }
                    }
                mockkObject(AyuLaf)
                try {
                    every { AyuLaf.currentTheme(any()) } answers { themes.observe().theme }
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
                    val ready = assertIs<StudioApplicationState.Ready>(application.start())
                    val target = StudioPlatformTargets(ioDispatcher = io).observe(StudioTarget.Global)
                    val document = assertNotNull(ready.document)
                    val popup = StudioQuickSwitcherSession(document, target, ready.coordinator) { _, _, _ -> null }
                    val result = popup.chooseTheme(StudioThemeChoice(themes.mirage.name, themes.dark.name))
                    val first = assertIs<Submission.Admitted<ApplyExecution>>(result).result
                    val settled = assertIs<ApplySettlement.Accepted>(first.settlement, first.failure.toString())
                    val accepted = settled.document
                    val after = withContext(Dispatchers.EDT) { nativeTheme.observe() }
                    assertEquals(themes.dark, after.theme)
                    assertTrue(AyuEditorSchemeBinder.matchesVariant(after.scheme.name, AyuVariant.DARK))

                    failBeforeCommit = true
                    val rollback = popup.chooseTheme(StudioThemeChoice(themes.dark.name, themes.light.name))
                    val failed = assertIs<Submission.Admitted<ApplyExecution>>(rollback).result
                    assertIs<ApplySettlement.NotAccepted>(failed.settlement)
                    assertEquals("Test fault", assertIs<ApplyFailure.Native>(failed.failure).cause.message)
                    val restored = withContext(Dispatchers.EDT) { nativeTheme.observe() }
                    assertEquals(after.theme, restored.theme)
                    assertSame(after.scheme, restored.scheme)
                    assertEquals(accepted, ready.document)
                } finally {
                    try {
                        application.close()
                    } finally {
                        withContext(Dispatchers.EDT) { Disposer.dispose(services) }
                        unmockkObject(AyuLaf)
                    }
                }
            }
        }
    }

    private fun registerThemeSchemes(themes: StudioTestThemeHost) {
        val initial = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE)
        themes.selectScheme(themes.scheme(initial))
        themes.scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.DARK))
        themes.scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.LIGHT))
    }

    private fun editorSchemes(themes: StudioTestThemeHost): EditorColorsManager =
        mockk {
            every { globalScheme } answers { themes.active() }
            every { activeVisibleScheme } answers { themes.active() }
            every { getScheme(any()) } answers { themes.find(firstArg()) }
            every { EditorColorsManager::setGlobalScheme.invoke(this@mockk, any()) } answers {
                assertTrue(ApplicationManager.getApplication().isDispatchThread)
                themes.select(assertNotNull(firstArg()))
            }
        }

    private fun platformApplication(
        directory: Path,
        io: CoroutineDispatcher,
        beforeCommit: suspend () -> Unit,
    ): StudioApplication =
        createStudioPlatformApplication(
            ioDispatcher = io,
            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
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
            configDirectory = directory,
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
