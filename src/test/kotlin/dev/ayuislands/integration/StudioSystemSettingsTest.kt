package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.replaceService
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplication
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.StudioTestThemeHost
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogStage
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioCatalogStaging
import dev.ayuislands.studio.session.StudioIdeThemeHost
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioSessionRecords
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
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
                val appearance = migrated.currents.global.appearance
                val glow =
                    appearance.glow.records
                        .single { it.key.name == "glowShape" }
                        .value
                val rotation =
                    appearance.accent.records
                        .single { it.key.name == "accentRotationEnabled" }
                        .value
                assertEquals(RawValue.Text("WAVEFORM"), glow)
                assertEquals(RawValue.BooleanValue(true), rotation)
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
        )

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
        beforeCommit: suspend () -> Unit,
    ): StudioApplication =
        createStudioPlatformApplication(
            storage = StudioPlatformStorage(io, directory),
            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
            observeEntitlement = { LicenseEntitlement.UNLICENSED },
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
