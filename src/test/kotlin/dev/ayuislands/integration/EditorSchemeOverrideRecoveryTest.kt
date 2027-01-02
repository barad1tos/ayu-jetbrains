package dev.ayuislands.integration

import com.intellij.configurationStore.SchemeExtensionProvider
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ex.ApplicationEx
import com.intellij.openapi.components.SettingsCategory
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.editor.markup.EffectType
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.options.Scheme
import com.intellij.openapi.options.SchemeManager
import com.intellij.openapi.options.SchemeManagerFactory
import com.intellij.openapi.options.SchemeProcessor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.JDOMUtil
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.WindowManager
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.replaceService
import com.intellij.ui.ColorUtil
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentEditorPalette
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.CgpViewport
import dev.ayuislands.accent.CgpViewportProvider
import dev.ayuislands.accent.ChromeBaseColors
import dev.ayuislands.accent.ChromeTintBlender
import dev.ayuislands.accent.TestCgpService
import dev.ayuislands.accent.TintIntensity
import dev.ayuislands.accent.UiDefaultsOwnership
import dev.ayuislands.accent.accentUiPolicy
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.accent.registeredChromeElements
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.indent.FakePaletteType
import dev.ayuislands.indent.IrHarness
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.indent.IrPaletteProvider
import dev.ayuislands.indent.IrPart
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplication
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioBootstrap
import dev.ayuislands.studio.StudioObservations
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.catalogTestWork
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioIntegrationSelection
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioSyntaxEdit
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.StudioVcsEdit
import dev.ayuislands.studio.persistence.CommitResolution
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.OwnerAcceptance
import dev.ayuislands.studio.session.OwnerApply
import dev.ayuislands.studio.session.OwnerRollback
import dev.ayuislands.studio.session.RestoreContinuation
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentObservation
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioApplySettlement
import dev.ayuislands.studio.session.StudioChromeTintEditing
import dev.ayuislands.studio.session.StudioEditorSchemeDomain
import dev.ayuislands.studio.session.StudioEditorSchemeFiles
import dev.ayuislands.studio.session.StudioEditorSchemeOperation
import dev.ayuislands.studio.session.StudioEditorSchemeReceipts
import dev.ayuislands.studio.session.StudioEditorSchemeTargets
import dev.ayuislands.studio.session.StudioEditorSchemes
import dev.ayuislands.studio.session.StudioElementEditing
import dev.ayuislands.studio.session.StudioGlowEditing
import dev.ayuislands.studio.session.StudioIndentRainbowOwnership
import dev.ayuislands.studio.session.StudioOwnerJournal
import dev.ayuislands.studio.session.StudioOwnerWork
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioSharedDraft
import dev.ayuislands.studio.session.StudioSyntaxEditing
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.StudioVcsEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.prepareAccentEditorPalette
import dev.ayuislands.studio.session.withAccent
import dev.ayuislands.studio.session.withSyntax
import dev.ayuislands.studio.session.withVcs
import dev.ayuislands.syntax.FontStyleOverride
import dev.ayuislands.syntax.PrimitiveCategory
import dev.ayuislands.syntax.SyntaxIntensityService
import dev.ayuislands.syntax.SyntaxPreparedChanges
import dev.ayuislands.syntax.SyntaxPreset
import dev.ayuislands.syntax.SyntaxSchemeChange
import dev.ayuislands.theme.AyuEditorSchemeBinder
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOverrides.Recovery
import dev.ayuislands.theme.EditorSchemeOverrides.SchemeEntry
import dev.ayuislands.theme.EditorSchemeOwner
import dev.ayuislands.theme.OverrideWriteResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jdom.Element
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.Font
import java.io.File
import java.nio.file.Path
import java.time.Instant
import java.util.Properties
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val ACCENT_SCHEME_ID = "dev.ayuislands.studio.accentSchemeId"

class EditorSchemeOverrideRecoveryTest {
    @get:Rule
    val applicationRule = ApplicationRule()

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var scheme: InterruptedColorScheme
    private lateinit var factory: SchemeManagerFactory
    private lateinit var schemeManager: SchemeManager<EditorColorsSchemeImpl>
    private lateinit var configDirectory: Path
    private val editorEdt = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()

    @Before
    fun setUp() {
        val parent =
            requireNotNull(EditorColorsManager.getInstance().getScheme(EditorColorsManager.getDefaultSchemeName()))
        scheme =
            InterruptedColorScheme(parent).apply {
                name = "Personal Accent"
                setSaveNeeded(true)
            }
        factory = SchemeManagerFactory.getInstance()
        configDirectory = temporaryFolder.newFolder("idea-config").toPath()
        schemeManager =
            factory.create(
                "editor-override-recovery",
                object : SchemeProcessor<EditorColorsSchemeImpl, EditorColorsSchemeImpl>(), SchemeExtensionProvider {
                    override val schemeExtension: String = EditorColorsManager.getColorSchemeFileExtension()

                    override fun writeScheme(scheme: EditorColorsSchemeImpl): Element = scheme.writeScheme()
                },
                null,
                configDirectory.resolve("colors"),
                SettingsCategory.UI,
            )
        schemeManager.addScheme(scheme)
    }

    @After
    fun tearDown() {
        if (::schemeManager.isInitialized) factory.dispose(schemeManager)
        EditorSchemeOverrides.reset()
    }

    private fun nextDocument(initial: StudioDocument): StudioDocument =
        initial.copy(
            header =
                initial.header.copy(
                    revision = initial.header.revision + 1,
                    transactionId = UUID.randomUUID().toString(),
                ),
        )

    private fun editorSchemes(
        target: EditorColorsScheme,
        io: CoroutineDispatcher,
        save: () -> Unit = ::saveApplicationSettings,
        active: () -> EditorColorsScheme? = { target },
        registered: () -> List<EditorColorsScheme> = { schemeManager.allSchemes },
    ): StudioEditorSchemes =
        StudioEditorSchemes(
            { StudioEditorSchemeTargets(active(), StudioList(registered())) },
            io,
            StudioEditorSchemeFiles.ide(io, configDirectory, save),
        )

    private suspend fun capture(
        color: Color,
        document: StudioDocument,
        schemes: StudioEditorSchemes,
        neutral: Color? = null,
    ): StudioEditorSchemeOperation? =
        StudioEditorSchemeOperation.capture(
            StudioEditorSchemeDomain.ACCENT,
            document.header.transactionId,
            editorEdt,
            schemes,
        ) { target -> prepareAccentEditorPalette(target, accentInput(color, neutral)) }

    private fun accentInput(
        color: Color,
        neutral: Color? = null,
    ): AccentUiInput {
        val mode = GlowTabMode.OFF
        val policy = accentUiPolicy(external = false, overrideEnabled = false, chromeAllowed = false, tabMode = mode)
        return AccentUiInput(color, neutral, mode, Color.WHITE.rgb, policy)
    }

    @Test
    fun studioRestoresSwingAndEditorAccentTogether() = verifyCombinedAccent(CombinedAccent.LIVE)

    @Test
    fun studioRecoversSavedEditorAccentAndKeepsStartupSwingDefaults() = verifyCombinedAccent(CombinedAccent.RESTART)

    @Test
    fun studioWaitsForEditorSchemeBeforeRestoringSwingAccent() = verifyCombinedAccent(CombinedAccent.SCHEME_UNAVAILABLE)

    @Test
    fun studioRollsBothSurfacesBackAfterEditorWriteFails() = verifyCombinedAccent(CombinedAccent.EDITOR_WRITE_FAILURE)

    @Test
    fun studioAccentApplyWritesAndRestoresTheIndentRainbowPalette() = verifyIndentRainbowRollback()

    @Test
    fun studioAccentRollbackPreservesAnEditedIndentRainbowPalette() = verifyIndentRainbowRollback("manual palette")

    @Test
    fun studioRestoresIndentAfterPartialWrite() = verifyIndentRainbowRollback(failAfterWrite = true)

    @Test
    fun acceptedIndentPaletteSettlesWithoutPlugin() = verifyIndentRestart(CommitResolution.Committed)

    @Test
    fun interruptedIndentPaletteKeepsManualEdits() = verifyIndentRestart(CommitResolution.NotCommitted)

    @Test
    fun tornIndentApplyKeepsUnprovenWrites() = verifyIndentRestart(CommitResolution.NotCommitted, torn = true)

    @Test
    fun indentApplyWaitsForItsOriginalProvider(): Unit =
        runBlocking {
            val editorKey = AccentEditorPalette.colorKeys.first()
            val swingKey = "Button.default.startBackground"
            val palette = IrHarness(FakePaletteType.RAINBOW, "original palette", 4)
            val replacement = IrHarness(FakePaletteType.DEFAULT, "replacement palette", 3)
            val original = palette.readPalette().palette
            val untouched = replacement.readPalette().palette
            val lifetime = Disposer.newDisposable()
            var active = palette
            palette.beforeWrite = { part -> if (part == IrPart.PALETTE) active = replacement }
            installIndentPalette(lifetime) { active }
            val defaults =
                withContext(editorEdt) {
                    val table = UIManager.getDefaults()
                    val snapshot = AccentUiKeys.colors.associateWith { readRawUiDefault(table, it) }
                    UIManager.put(swingKey, Color.BLUE)
                    scheme.setColor(editorKey, Color.CYAN)
                    snapshot
                }
            try {
                val initial = catalogTestDocument()
                val candidate = indentEnabledDocument(nextDocument(initial))
                val directory = temporaryFolder.newFolder("replaced-indent").toPath()
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val work = prepare(store, initial, candidate)
                        val leases = accentLeases(editorSchemes(scheme, io), StudioProcess(41, Instant.EPOCH))
                        val lease = leases.acquire(selectIndent(initial, candidate))
                        val journal = StudioOwnerJournal(store, io)
                        assertEquals(OwnerApply.LeaseLost, journal.apply(work, lease::qualifies, lease::capture))
                        assertEquals(FakePaletteType.CUSTOM, palette.type)
                        assertEquals(original.colorCount, palette.colorCount)
                        withContext(editorEdt) { assertEquals(Color.ORANGE.rgb, UIManager.getColor(swingKey).rgb) }
                        assertEquals(Color.ORANGE, readSavedScheme().getColor(editorKey))
                        assertEquals(OwnerRollback.Pending, journal.rollback(work))
                        assertEquals(Color.CYAN, readSavedScheme().getColor(editorKey))
                        withContext(editorEdt) { assertEquals(Color.BLUE.rgb, UIManager.getColor(swingKey).rgb) }
                        assertEquals(untouched, replacement.readPalette().palette)
                        withContext(editorEdt) {
                            palette.beforeWrite = {}
                            active = palette
                        }
                        assertEquals(OwnerRollback.Settled, journal.rollback(work))
                        assertEquals(original, palette.readPalette().palette)
                        assertEquals(untouched, replacement.readPalette().palette)
                    }
                }
            } finally {
                withContext(editorEdt) {
                    defaults.forEach { (key, value) -> UIManager.put(key, value) }
                    Disposer.dispose(lifetime)
                }
            }
        }

    @Test
    fun migratedIndentKeepsThePaletteWhenThePluginBecomesAvailable(): Unit =
        runBlocking {
            val palette = IrHarness(FakePaletteType.RAINBOW, "existing palette", 4)
            val original = palette.readPalette().palette
            val lifetime = Disposer.newDisposable()
            var installed = false
            installIndentPalette(lifetime) { palette.takeIf { installed } }
            try {
                val directory = temporaryFolder.newFolder("migrated-indent").toPath()
                val initial = indentEnabledDocument(catalogTestDocument())
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val unavailable = acceptIndent(store, io, initial, nextDocument(initial))
                        assertEquals(initial.runtime, unavailable.runtime)
                        withContext(editorEdt) {
                            installed = true
                            palette.beforeWrite = { error("An unclaimed palette must keep its settings") }
                        }
                        with(acceptIndent(store, io, unavailable, nextDocument(unavailable))) {
                            with(StudioIndentRainbowOwnership.read(runtime)) {
                                assertEquals(IntegrationOwnership.SUSPENDED, ownership)
                                assertTrue(migrated)
                            }
                            assertEquals(initial.shared.plugins, shared.plugins)
                        }
                        assertEquals(original, palette.readPalette().palette)
                    }
                }
            } finally {
                withContext(editorEdt) { Disposer.dispose(lifetime) }
            }
        }

    private fun verifyIndentRestart(
        decision: CommitResolution,
        torn: Boolean = false,
    ): Unit =
        runBlocking {
            val palette = IrHarness(FakePaletteType.RAINBOW, "original palette", 4)
            palette.shouldFailNextPalette = torn
            val original = palette.readPalette().palette
            val lifetime = Disposer.newDisposable()
            var installed = true
            installIndentPalette(lifetime) { palette.takeIf { installed } }
            try {
                val directory = temporaryFolder.newFolder("restarted-indent").toPath()
                val initial = catalogTestDocument()
                val candidate = indentEnabledDocument(nextDocument(initial))
                val plan = selectIndent(initial, candidate)
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val work = prepare(store, initial, candidate)
                        val lease = pluginLeases(41).acquire(plan)
                        val journal = StudioOwnerJournal(store, io)
                        val outcome = journal.apply(work, lease::qualifies, lease::capture)
                        if (torn) {
                            assertIs<OwnerApply.OwnerFailed>(outcome)
                        } else {
                            assertEquals(OwnerApply.Completed, outcome)
                        }
                        if (decision == CommitResolution.Committed) {
                            val runtime = lease.settledRuntime(candidate)
                            assertIs<CommitResult.Committed>(store.commit(work.journal.token, runtime))
                        }
                    }
                    withContext(editorEdt) {
                        installed = false
                        if (decision == CommitResolution.NotCommitted && !torn) palette.palette = "manual after restart"
                    }
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                        val recovery = assertNotNull(pluginLeases(42).recover(pending, decision))
                        val work = StudioOwnerWork(pending, recovery::recover)
                        val journal = StudioOwnerJournal(store, io)
                        if (decision == CommitResolution.NotCommitted) {
                            val surviving = palette.readPalette().palette
                            assertEquals(OwnerRollback.Pending, journal.rollback(work))
                            assertEquals(surviving, palette.readPalette().palette)
                            withContext(editorEdt) { installed = true }
                        }
                        if (decision == CommitResolution.Committed) {
                            assertEquals(OwnerAcceptance.Completed, journal.accept(work))
                            assertEquals(JournalResult.Acknowledged, store.finishAccepted(pending.token))
                            assertEquals(FakePaletteType.CUSTOM, palette.type)
                            withContext(editorEdt) {
                                installed = true
                                palette.beforeWrite = { error("An unchanged palette must keep its settings") }
                            }
                            val accepted = assertIs<StoreLoad.Ready>(store.load()).document
                            val beforeTint = palette.readPalette()
                            val refreshed = acceptIndent(store, io, accepted, nextDocument(accepted))
                            assertEquals(accepted.runtime, refreshed.runtime)
                            withContext(editorEdt) { palette.beforeWrite = {} }
                            val retinted = acceptIndent(store, io, refreshed, nextDocument(refreshed), Color.BLUE)
                            assertNotEquals(beforeTint.palette.palette, palette.palette)
                            assertEquals(beforeTint.palette.colorCount, palette.colorCount)
                            assertEquals(original, disableIndent(store, io, retinted, palette))
                        } else if (torn) {
                            val surviving = palette.readPalette().palette
                            assertEquals(FakePaletteType.CUSTOM, palette.type)
                            assertEquals(OwnerRollback.Pending, journal.rollback(work))
                            assertEquals(surviving, palette.readPalette().palette)
                            val receipt = work.journal.receipts.single { it.identity.field == "TYPE" }
                            assertEquals(RestoreStatus.PENDING, receipt.status)
                        } else {
                            assertEquals(OwnerRollback.Settled, journal.rollback(work))
                            assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
                            assertEquals(original.copy(palette = "manual after restart"), palette.readPalette().palette)
                        }
                    }
                }
            } finally {
                withContext(editorEdt) { Disposer.dispose(lifetime) }
            }
        }

    private fun verifyIndentRainbowRollback(
        foreignPalette: String? = null,
        failAfterWrite: Boolean = false,
    ): Unit =
        runBlocking {
            val lifetime = Disposer.newDisposable()
            val palette = IrHarness(FakePaletteType.RAINBOW, "original palette", 4)
            palette.shouldFailNextPalette = failAfterWrite
            val original = palette.readPalette()
            installIndentPalette(lifetime) { palette }
            try {
                val initial = catalogTestDocument()
                val candidate = indentEnabledDocument(nextDocument(initial))
                val selected = selectIndent(initial, candidate)
                val directory = temporaryFolder.newFolder("indent-appearance").toPath()
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val work = prepare(store, initial, candidate)
                        val lease = pluginLeases(41).acquire(selected)
                        val journal = StudioOwnerJournal(store, io)
                        try {
                            val outcome = journal.apply(work, lease::qualifies, lease::capture)
                            if (failAfterWrite) {
                                val failure = assertIs<OwnerApply.OwnerFailed>(outcome)
                                assertEquals("palette write rejected after mutation", failure.cause.message)
                            } else {
                                assertEquals(OwnerApply.Completed, outcome)
                                with(StudioIndentRainbowOwnership.read(lease.settledRuntime(candidate))) {
                                    assertEquals(IntegrationOwnership.OWNED, ownership)
                                    assertEquals(original.palette, base)
                                    assertEquals(palette.readPalette().palette, applied)
                                }
                                if (foreignPalette != null) {
                                    withContext(editorEdt) { palette.palette = foreignPalette }
                                    assertFailsWith<IllegalStateException> { lease.settledRuntime(candidate) }
                                }
                            }
                            assertEquals(FakePaletteType.CUSTOM, palette.type)
                            assertNotEquals(original.palette.palette, palette.palette)
                        } finally {
                            assertEquals(OwnerRollback.Settled, journal.rollback(work))
                        }
                        val expected = original.palette.copy(palette = foreignPalette ?: original.palette.palette)
                        assertEquals(expected, palette.readPalette().palette)
                    }
                }
            } finally {
                withContext(editorEdt) { Disposer.dispose(lifetime) }
            }
        }

    private suspend fun disableIndent(
        store: StudioAppearanceStore,
        io: CoroutineDispatcher,
        accepted: StudioDocument,
        palette: IrHarness,
    ): IrPalette {
        val preferences = accepted.shared.plugins
        val toggle = StudioPluginsToggle.INDENT_RAINBOW_INTEGRATION
        val edits = StudioPluginsEditing.edits(preferences, StudioPluginsEdit.Toggle(toggle, false))
        val plugins = StudioSharedDraft.project(preferences, edits)
        val disabled = nextDocument(accepted).copy(shared = accepted.shared.copy(plugins = plugins))
        with(acceptIndent(store, io, accepted, disabled)) {
            assertEquals(IntegrationOwnership.UNOWNED, StudioIndentRainbowOwnership.read(runtime).ownership)
            val unaffected = preferences.records.filterNot { it.key.name == toggle.field }
            assertEquals(unaffected, shared.plugins.records.filterNot { it.key.name == toggle.field })
        }
        return palette.readPalette().palette
    }

    private suspend fun acceptIndent(
        store: StudioAppearanceStore,
        io: CoroutineDispatcher,
        previous: StudioDocument,
        candidate: StudioDocument,
        accent: Color = Color.ORANGE,
    ): StudioDocument {
        val plan = effectPlan(previous, candidate, EffectOwner.ACCENT)
        val lease = pluginLeases(42, accent).acquire(plan)
        return acceptAccent(store, io, previous, candidate, lease)
    }

    private suspend fun acceptAccent(
        store: StudioAppearanceStore,
        io: CoroutineDispatcher,
        previous: StudioDocument,
        candidate: StudioDocument,
        lease: StudioApplyLease,
    ): StudioDocument {
        val work = prepare(store, previous, candidate)
        val journal = StudioOwnerJournal(store, io)
        assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
        val runtime = lease.settledRuntime(candidate)
        val committed = assertIs<CommitResult.Committed>(store.commit(work.journal.token, runtime)).document
        assertEquals(OwnerAcceptance.Completed, journal.accept(work))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(work.journal.token))
        return committed
    }

    @Test
    fun codeGlanceApplyAndDisableRestoreTheExactViewport(): Unit =
        runBlocking {
            val viewport = TestCgpService().getState()
            val original = CgpViewport("", "foreign-border", 7)
            viewport.setViewportColor(original.color)
            viewport.setViewportBorderColor(original.border)
            viewport.setViewportBorderThickness(original.thickness)
            val lifetime = Disposer.newDisposable()
            installViewport(lifetime) { viewport }
            try {
                val directory = temporaryFolder.newFolder("code-glance-appearance").toPath()
                val initial = catalogTestDocument()
                val candidate = setCodeGlance(nextDocument(initial), enabled = true)
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val lease = pluginLeases(42).acquire(selectCodeGlance(initial, candidate))
                        val accepted = acceptAccent(store, io, initial, candidate, lease)
                        assertEquals(CgpViewport("FFC800", "FFC800", 1), viewport.readViewport())
                        val baseline =
                            accepted.runtime.legacy.records
                                .single { it.key.name == "cgpBaseColor" }
                        assertEquals(RawValue.Text(original.color), baseline.value)
                        val unlicensed = selectEntitlement(nextDocument(accepted), LicenseEntitlement.UNLICENSED)
                        val retained = acceptIndent(store, io, accepted, unlicensed)
                        assertEquals(original, viewport.readViewport())
                        assertEquals(accepted.shared.plugins, retained.shared.plugins)

                        val licensed = selectEntitlement(nextDocument(retained), LicenseEntitlement.LICENSED)
                        val resumed = acceptIndent(store, io, retained, licensed)
                        assertEquals(CgpViewport("FFC800", "FFC800", 1), viewport.readViewport())
                        val disabled = setCodeGlance(nextDocument(resumed), enabled = false)
                        val released = acceptIndent(store, io, resumed, disabled)
                        assertEquals(original, viewport.readViewport())
                        val cleared =
                            released.runtime.legacy.records
                                .single { it.key.name == "cgpOwnership" }
                        assertEquals(RawValue.Text(IntegrationOwnership.UNOWNED.name), cleared.value)
                    }
                }
            } finally {
                withContext(editorEdt) { Disposer.dispose(lifetime) }
            }
        }

    @Test
    fun codeGlanceRestartRollbackKeepsManualViewportEdits(): Unit =
        runBlocking {
            val viewport = TestCgpService().getState()
            val original = viewport.readViewport()
            val lifetime = Disposer.newDisposable()
            var available = true
            installViewport(lifetime) { viewport.takeIf { available } }
            try {
                val directory = temporaryFolder.newFolder("code-glance-restart").toPath()
                val initial = catalogTestDocument()
                val candidate = setCodeGlance(nextDocument(initial), enabled = true)
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val work = prepare(store, initial, candidate)
                        val lease = pluginLeases(41).acquire(selectCodeGlance(initial, candidate))
                        val journal = StudioOwnerJournal(store, io)
                        assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                        assertEquals(CgpViewport("FFC800", "FFC800", 1), viewport.readViewport())
                    }
                    withContext(editorEdt) {
                        viewport.setViewportBorderColor("manual border")
                        available = false
                    }
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                        val recovery =
                            assertNotNull(pluginLeases(42).recover(pending, CommitResolution.NotCommitted))
                        val work = StudioOwnerWork(pending, recovery::recover)
                        val journal = StudioOwnerJournal(store, io)
                        assertEquals(OwnerRollback.Pending, journal.rollback(work))
                        assertEquals(CgpViewport("FFC800", "manual border", 1), viewport.readViewport())
                        withContext(editorEdt) { available = true }
                        assertEquals(OwnerRollback.Settled, journal.rollback(work))
                        assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
                        assertEquals(original.copy(border = "manual border"), viewport.readViewport())
                    }
                }
            } finally {
                withContext(editorEdt) { Disposer.dispose(lifetime) }
            }
        }

    @Test
    fun codeGlanceExplicitEnableSurvivesAnUnavailableViewport(): Unit =
        runBlocking {
            val viewport = TestCgpService().getState()
            val original = viewport.readViewport()
            val lifetime = Disposer.newDisposable()
            var available = false
            installViewport(lifetime) { viewport.takeIf { available } }
            try {
                val directory = temporaryFolder.newFolder("code-glance-opt-in").toPath()
                val initial = catalogTestDocument()
                val candidate = setCodeGlance(nextDocument(initial), enabled = true)
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val lease = pluginLeases(42).acquire(selectCodeGlance(initial, candidate))
                        val accepted = acceptAccent(store, io, initial, candidate, lease)
                        assertEquals(original, viewport.readViewport())
                        assertEquals(candidate.shared.plugins, accepted.shared.plugins)
                        withContext(editorEdt) { available = true }
                        acceptIndent(store, io, accepted, nextDocument(accepted))
                        assertEquals(CgpViewport("FFC800", "FFC800", 1), viewport.readViewport())
                    }
                }
            } finally {
                withContext(editorEdt) { Disposer.dispose(lifetime) }
            }
        }

    @Test
    fun codeGlanceResolutionFailureKeepsAccentRollbackIndependent(): Unit =
        runBlocking {
            val viewport = TestCgpService().getState()
            val original = viewport.readViewport()
            val lifetime = Disposer.newDisposable()
            val providerFailure = IllegalStateException("viewport provider unavailable")
            var fails = false
            installViewport(lifetime) { if (fails) throw providerFailure else viewport }
            val editorKey = AccentEditorPalette.colorKeys.first()
            val swingKey = "Button.default.startBackground"
            val defaults =
                withContext(editorEdt) {
                    val before = AccentUiKeys.colors.associateWith { readRawUiDefault(UIManager.getDefaults(), it) }
                    UIManager.put(swingKey, Color.BLUE)
                    scheme.setColor(editorKey, Color.CYAN)
                    before
                }
            try {
                val directory = temporaryFolder.newFolder("code-glance-provider-failure").toPath()
                val initial = catalogTestDocument()
                val candidate = setCodeGlance(nextDocument(initial), enabled = true)
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val work = prepare(store, initial, candidate)
                        val leases = accentLeases(editorSchemes(scheme, io), StudioProcess(41, Instant.EPOCH))
                        val lease = leases.acquire(selectCodeGlance(initial, candidate))
                        val journal = StudioOwnerJournal(store, io)
                        assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                        assertEquals(Color.ORANGE, readSavedScheme().getColor(editorKey))
                        withContext(editorEdt) { fails = true }
                        val rollback = assertIs<OwnerRollback.OwnerFailed>(journal.rollback(work))
                        assertEquals(providerFailure.message, rollback.cause.message)
                        assertEquals(Color.CYAN, readSavedScheme().getColor(editorKey))
                        withContext(editorEdt) {
                            assertEquals(Color.BLUE.rgb, UIManager.getColor(swingKey).rgb)
                            fails = false
                        }
                        assertEquals(OwnerRollback.Settled, journal.rollback(work))
                        assertEquals(original, viewport.readViewport())
                    }
                }
            } finally {
                withContext(editorEdt) {
                    defaults.forEach { (key, value) -> UIManager.put(key, value) }
                    Disposer.dispose(lifetime)
                }
            }
        }

    private suspend fun installViewport(
        lifetime: Disposable,
        provider: CgpViewportProvider,
    ) = withContext(editorEdt) {
        ApplicationManager.getApplication().replaceService(CgpViewportProvider::class.java, provider, lifetime)
    }

    private fun selectCodeGlance(
        initial: StudioDocument,
        candidate: StudioDocument,
    ): AcceptancePlan.Commit {
        val plan = effectPlan(initial, candidate, EffectOwner.ACCENT)
        val selection = StudioIntegrationSelection(enablesCodeGlance = true)
        return plan.copy(route = plan.route.copy(integrations = selection))
    }

    private fun setCodeGlance(
        document: StudioDocument,
        enabled: Boolean,
    ): StudioDocument {
        val fields = document.shared.plugins
        val edits =
            listOf(
                StudioPluginsEdit.Toggle(StudioPluginsToggle.CODE_GLANCE_INTEGRATION, enabled),
                StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS, true),
                StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_CODE_GLANCE, true),
            ).flatMap { StudioPluginsEditing.edits(fields, it) }
        return document.copy(shared = document.shared.copy(plugins = StudioSharedDraft.project(fields, edits)))
    }

    private fun selectEntitlement(
        document: StudioDocument,
        entitlement: LicenseEntitlement,
    ): StudioDocument {
        val legacy = document.runtime.legacy
        val records =
            legacy.records.map {
                if (it.key.name == "lastConfirmedEntitlement") it.copy(value = RawValue.Text(entitlement.name)) else it
            }
        return document.copy(runtime = document.runtime.copy(legacy = legacy.copy(records = StudioList(records))))
    }

    private fun selectIndent(
        initial: StudioDocument,
        candidate: StudioDocument,
    ): AcceptancePlan.Commit {
        val plan = effectPlan(initial, candidate, EffectOwner.ACCENT)
        val integrations = StudioIntegrationSelection(enablesIndentRainbow = true)
        return plan.copy(route = plan.route.copy(integrations = integrations))
    }

    private suspend fun installIndentPalette(
        lifetime: Disposable,
        provider: IrPaletteProvider,
    ) = withContext(editorEdt) {
        ApplicationManager.getApplication().replaceService(IrPaletteProvider::class.java, provider, lifetime)
    }

    private fun pluginLeases(
        pid: Long,
        accent: Color = Color.ORANGE,
    ): StudioApplyLeases {
        val mode = GlowTabMode.OFF
        val policy = accentUiPolicy(external = true, overrideEnabled = false, chromeAllowed = false, tabMode = mode)
        val input = AccentUiInput(accent, null, mode, Color.WHITE.rgb, policy)
        return testLeases().withAccent(
            editorEdt,
            { StudioAccentObservation(input) },
            UiDefaultsOwnership(),
            observeProcess = { Result.success(StudioProcess(pid, Instant.EPOCH)) },
        )
    }

    private fun indentEnabledDocument(document: StudioDocument): StudioDocument {
        val fields = document.shared.plugins
        val toggles =
            listOf(
                StudioPluginsToggle.INDENT_RAINBOW_INTEGRATION,
                StudioPluginsToggle.EXTERNAL_ENHANCEMENTS,
                StudioPluginsToggle.EXTERNAL_INDENT_RAINBOW,
            )
        val edits = toggles.flatMap { StudioPluginsEditing.edits(fields, StudioPluginsEdit.Toggle(it, true)) }
        return document.copy(shared = document.shared.copy(plugins = StudioSharedDraft.project(fields, edits)))
    }

    private enum class CombinedAccent { LIVE, RESTART, SCHEME_UNAVAILABLE, EDITOR_WRITE_FAILURE }

    private fun verifyCombinedAccent(scenario: CombinedAccent): Unit =
        runBlocking {
            val editorKey = AccentEditorPalette.colorKeys.first()
            val swingKey = "Button.default.startBackground"
            val original =
                withContext(editorEdt) {
                    val defaults = UIManager.getDefaults()
                    val snapshot = AccentUiKeys.colors.associateWith { readRawUiDefault(defaults, it) }
                    UIManager.put(swingKey, Color.BLUE)
                    scheme.setColor(editorKey, Color.CYAN)
                    snapshot
                }
            try {
                val initial = catalogTestDocument()
                val next = nextDocument(initial)
                val directory = temporaryFolder.newFolder("appearance").toPath()
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, initial)
                        val work = prepare(store, initial, next)
                        var schemeAvailable = true
                        val editor =
                            editorSchemes(scheme, io) {
                                if (schemeAvailable) schemeManager.allSchemes else emptyList()
                            }
                        val lease =
                            accentLeases(editor, StudioProcess(41, Instant.EPOCH))
                                .acquire(effectPlan(initial, next, EffectOwner.ACCENT))
                        val journal = StudioOwnerJournal(store, io)
                        applyCombinedAccent(journal, work, lease, scenario)
                        withContext(editorEdt) {
                            assertEquals(Color.ORANGE.rgb, UIManager.getColor(swingKey).rgb)
                            assertEquals(Color.ORANGE, scheme.getColor(editorKey))
                        }
                        if (scenario == CombinedAccent.SCHEME_UNAVAILABLE) {
                            schemeAvailable = false
                            assertEquals(OwnerRollback.Pending, journal.rollback(work))
                            withContext(editorEdt) { assertEquals(Color.ORANGE.rgb, UIManager.getColor(swingKey).rgb) }
                            schemeAvailable = true
                        }
                        if (scenario != CombinedAccent.RESTART) {
                            assertEquals(OwnerRollback.Settled, journal.rollback(work))
                        }
                    }
                    if (scenario == CombinedAccent.RESTART) recoverCombinedAccent(directory, io, original, swingKey)
                    val expectedSwing = if (scenario == CombinedAccent.RESTART) Color.GREEN else Color.BLUE
                    withContext(editorEdt) { assertEquals(expectedSwing.rgb, UIManager.getColor(swingKey).rgb) }
                    assertEquals(Color.CYAN, readSavedScheme().getColor(editorKey))
                }
            } finally {
                withContext(editorEdt) { original.forEach { (key, value) -> UIManager.put(key, value) } }
            }
        }

    private suspend fun applyCombinedAccent(
        journal: StudioOwnerJournal,
        work: StudioOwnerWork,
        lease: StudioApplyLease,
        scenario: CombinedAccent,
    ) {
        val fails = scenario == CombinedAccent.EDITOR_WRITE_FAILURE
        if (fails) withContext(editorEdt) { scheme.failOnColor = AccentEditorPalette.colorKeys[1] }
        val applied =
            try {
                journal.apply(work, lease::qualifies, lease::capture)
            } finally {
                if (fails) withContext(editorEdt) { scheme.failOnColor = null }
            }
        if (fails) assertIs<OwnerApply.OwnerFailed>(applied) else assertEquals(OwnerApply.Completed, applied)
        val expected = if (fails) Color.CYAN else Color.ORANGE
        assertEquals(expected, readSavedScheme().getColor(AccentEditorPalette.colorKeys.first()))
    }

    private suspend fun recoverCombinedAccent(
        directory: Path,
        io: CoroutineDispatcher,
        originalDefaults: Map<String, Any?>,
        swingKey: String,
    ) {
        val reopened =
            withContext(editorEdt) {
                originalDefaults.forEach { (key, value) -> UIManager.put(key, value) }
                UIManager.put(swingKey, Color.GREEN)
                val saved = readSavedScheme()
                schemeManager.addScheme(saved)
                EditorSchemeOverrides.reset()
                saved
            }
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
            val leases = accentLeases(editorSchemes(reopened, io), StudioProcess(42, Instant.EPOCH))
            val recovery = assertNotNull(leases.recover(pending, CommitResolution.NotCommitted))
            val work = StudioOwnerWork(pending, recovery::recover)
            val journal = StudioOwnerJournal(store, io)
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
        }
    }

    private fun effectPlan(
        initial: StudioDocument,
        next: StudioDocument,
        owner: EffectOwner,
    ): AcceptancePlan.Commit =
        AcceptancePlan.Commit(
            target = StudioTarget.Global,
            document = next,
            route = StudioEffectRoute(owners = StudioList(listOf(owner))),
            limitations = StudioList(emptyList()),
            native = StudioList(emptyList()),
            lease = AcceptanceLease(initial.header.revision, targetGeneration = 1, capabilityRevision = 1),
            rotation = null,
            trigger = AcceptanceTrigger.USER_APPLY,
        )

    private fun testLeases(beforeCommit: suspend () -> Unit = {}): StudioApplyLeases =
        StudioApplyLeases(
            acquire = {
                object : StudioApplyLease {
                    override suspend fun qualifies() = true

                    override suspend fun capture(owner: EffectOwner) = null

                    override suspend fun settledRuntime(candidate: StudioDocument) =
                        candidate.runtime.also { beforeCommit() }

                    override suspend fun release(accepted: StudioDocument?) = Unit
                }
            },
            recover = { _, _ -> null },
        )

    private fun accentLeases(
        editor: StudioEditorSchemes,
        process: StudioProcess,
    ): StudioApplyLeases =
        testLeases().withAccent(
            editorEdt,
            { StudioAccentObservation(accentInput(Color.ORANGE)) },
            UiDefaultsOwnership(),
            observeProcess = {
                check(!SwingUtilities.isEventDispatchThread())
                Result.success(process)
            },
            editorSchemes = editor,
        )

    @Test
    fun preparedSyntaxRecovery(): Unit =
        runBlocking {
            withContext(editorEdt) {
                val baseline = TextAttributesKey.createTextAttributesKey("AYU_TEST_SYNTAX_BASELINE")
                val active = TextAttributesKey.createTextAttributesKey("AYU_TEST_SYNTAX_ACTIVE", baseline)
                val retired = TextAttributesKey.createTextAttributesKey("AYU_TEST_SYNTAX_RETIRED", baseline)
                val added = TextAttributesKey.createTextAttributesKey("AYU_TEST_SYNTAX_ADDED", retired)
                val manual = TextAttributesKey.createTextAttributesKey("AYU_TEST_SYNTAX_MANUAL", baseline)
                val before = TextAttributes().apply { foregroundColor = Color.WHITE }
                val previous = TextAttributes().apply { foregroundColor = Color.GREEN }
                val selected = TextAttributes().apply { foregroundColor = Color.CYAN }
                val edited = TextAttributes().apply { foregroundColor = Color.PINK }
                val original = EditorColorsSchemeImpl(scheme.parentScheme).apply { setAttributes(baseline, before) }
                val target = EditorColorsSchemeImpl(original).apply { setAttributes(baseline, before) }
                listOf(active, retired, manual).forEach { key ->
                    target.setAttributes(key, AbstractColorsScheme.INHERITED_ATTRS_MARKER)
                    EditorSchemeOverrides.writeAttributes(target, EditorSchemeOwner.Syntax, key, previous)
                }
                target.setAttributes(added, AbstractColorsScheme.INHERITED_ATTRS_MARKER)
                target.setAttributes(manual, edited)

                val writes =
                    Recovery.prepareSyntaxAttributes(
                        target,
                        mapOf(baseline to selected, active to selected, added to selected),
                        setOf(active.externalName, added.externalName),
                    )
                val records = writes.map { assertNotNull(it.recovery) }
                assertEquals(5, records.size)
                records.forEach { assertEquals(it.before, Recovery.observe(target, it)) }
                writes.forEach { assertEquals(OverrideWriteResult.APPLIED, it.apply()) }
                assertEquals(selected, target.getAttributes(baseline))
                assertEquals(selected, target.getAttributes(active))
                assertEquals(selected, target.getAttributes(added))
                assertSame(AbstractColorsScheme.INHERITED_ATTRS_MARKER, target.getDirectlyDefinedAttributes(retired))
                assertEquals(edited, target.getAttributes(manual))
                assertNull(target.metaProperties.getProperty(SchemeEntry.AttributesEntry(manual).metadataKey))

                records.asReversed().forEach {
                    assertEquals(Recovery.Status.RESTORED, Recovery.restore(target, it))
                    assertEquals(it.before, Recovery.observe(target, it))
                }
                assertEquals(before, target.getAttributes(baseline))
                assertEquals(previous, target.getAttributes(active))
                assertEquals(previous, target.getAttributes(retired))
                assertSame(AbstractColorsScheme.INHERITED_ATTRS_MARKER, target.getDirectlyDefinedAttributes(added))
                assertEquals(edited, target.getAttributes(manual))
            }
        }

    @Test
    fun studioSyntaxRestartRecovery(): Unit =
        runBlocking {
            val initial = catalogTestDocument()
            val candidate = withSyntaxSelection(nextDocument(initial))
            val key = DefaultLanguageHighlighterColors.KEYWORD
            val previous = TextAttributes().apply { foregroundColor = Color.WHITE }
            val selected = TextAttributes().apply { foregroundColor = Color.CYAN }
            val foreign =
                EditorColorsSchemeImpl(scheme.parentScheme).apply {
                    name = "Unregistered Syntax"
                    setAttributes(key, previous)
                }
            withContext(editorEdt) { scheme.setAttributes(key, previous) }
            val directory = temporaryFolder.newFolder("syntax-apply").toPath()

            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val work = prepare(store, initial, candidate, EffectOwner.SYNTAX)
                    var entitlement = LicenseEntitlement.LICENSED
                    val leases =
                        testLeases().withSyntax(
                            editorEdt,
                            editorSchemes(scheme, io),
                            observeEntitlement = { entitlement },
                        ) { config, licensed, ignoreColors ->
                            assertEquals(SyntaxPreset.NEON.name, config.selectedPreset)
                            assertTrue(licensed)
                            assertTrue(ignoreColors)
                            SyntaxPreparedChanges(
                                listOf(scheme, foreign).map { target ->
                                    SyntaxSchemeChange(target, target.name, mapOf(key to selected), emptySet())
                                },
                                emptyMap(),
                            )
                        }
                    val plan = effectPlan(initial, candidate, EffectOwner.SYNTAX)
                    val lease = leases.acquire(plan)
                    val journal = StudioOwnerJournal(store, io)
                    assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                    assertEquals(selected, scheme.getAttributes(key))
                    assertEquals(previous, foreign.getAttributes(key))
                    assertEquals(selected, readSavedScheme().getAttributes(key))
                    entitlement = LicenseEntitlement.UNLICENSED
                    assertFalse(lease.qualifies())
                }

                val reopened =
                    withContext(editorEdt) {
                        val saved = readSavedScheme()
                        schemeManager.addScheme(saved)
                        EditorSchemeOverrides.reset()
                        saved
                    }
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                    assertEquals(setOf(EffectOwner.SYNTAX), pending.receipts.map { it.owner }.toSet())
                    val leases =
                        testLeases().withSyntax(
                            editorEdt,
                            editorSchemes(reopened, io),
                            observeEntitlement = { LicenseEntitlement.LICENSED },
                        ) { _, _, _ ->
                            error("Recovery must use the saved receipts")
                        }
                    val recovery = assertNotNull(leases.recover(pending, CommitResolution.NotCommitted))
                    val work = StudioOwnerWork(pending, recovery::recover)
                    assertEquals(OwnerRollback.Settled, StudioOwnerJournal(store, io).rollback(work))
                    assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
                }
                val saved = readSavedScheme()
                assertEquals(previous, saved.getAttributes(key))
                assertNull(saved.metaProperties[StudioEditorSchemeDomain.SYNTAX.metadataKey])
                assertEquals(previous, foreign.getAttributes(key))
            }
        }

    @Test
    fun platformEditorEffectsRestoreSyntaxAndVcsTogether(): Unit =
        runBlocking {
            val original = catalogTestDocument()
            val syntax = DefaultLanguageHighlighterColors.KEYWORD
            val vcs = ColorKey.find("DIFF_MODIFIED")
            val keyword = TextAttributes().apply { foregroundColor = Color.WHITE }
            withContext(Dispatchers.EDT) {
                scheme.name = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE)
                scheme.setAttributes(syntax, keyword)
                scheme.setColor(vcs, Color.YELLOW)
            }

            withPlatformSchemeService {
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    withContext(io) {
                        StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio")))
                            .use { store -> seed(store, original) }
                    }
                    val stopBeforeCommit = "Interrupt platform editor Apply"
                    var preApply: StudioDocument? = null
                    var nativeWrites: Pair<TextAttributes?, Color?>? = null
                    val application =
                        createStudioPlatformApplication(
                            storage =
                                StudioPlatformStorage(
                                    io,
                                    configDirectory,
                                    StudioEditorSchemeFiles.ide(io, configDirectory, schemeManager::save),
                                ),
                            observeEffects = { _, document ->
                                preApply = document
                                EffectObservation(capabilityRevision = 1)
                            },
                            observeEntitlement = { LicenseEntitlement.LICENSED },
                            applyLeases =
                                testLeases {
                                    nativeWrites =
                                        withContext(Dispatchers.EDT) {
                                            scheme.getAttributes(syntax) to scheme.getColor(vcs)
                                        }
                                    error(stopBeforeCommit)
                                },
                        ).studio
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(application.start())
                        with(applyPlatformEditorDraft(ready, original)) {
                            assertIs<ApplySettlement.NotAccepted>(settlement)
                            assertEquals(stopBeforeCommit, assertIs<ApplyFailure.Native>(failure).cause.message)
                        }
                        with(assertNotNull(nativeWrites)) {
                            assertNotEquals(keyword, first, "Apply must update the native Syntax scheme")
                            assertNotEquals(Color.YELLOW, second, "Apply must update the native VCS color")
                        }
                        val savedDraft = assertNotNull(preApply)
                        assertEquals(original.currents, savedDraft.currents)
                        assertEquals(original.header.revision + 1, savedDraft.header.revision)
                        assertEquals(savedDraft, ready.document)
                        withContext(Dispatchers.EDT) {
                            assertEquals(keyword, scheme.getAttributes(syntax))
                            assertEquals(Color.YELLOW, scheme.getColor(vcs))
                        }
                        val saved = withContext(io) { readSavedScheme() }
                        assertEquals(keyword, saved.getAttributes(syntax))
                        assertEquals(Color.YELLOW, saved.getColor(vcs))
                    } finally {
                        application.close()
                    }
                }
            }
        }

    @Test
    fun platformAccentApplyRestoresBothSurfacesOnAbortAndAcceptsRetry(): Unit =
        runBlocking {
            val original = catalogTestDocument()
            val accent = AccentHex.unsafeOf("#FF55AD")
            val editorKey = AccentEditorPalette.colorKeys.first()
            val swingKey = "Button.default.startBackground"
            val underlineHeightKey = AccentUiKeys.TAB_UNDERLINE_HEIGHT
            val underlineArcKey = AccentUiKeys.TAB_UNDERLINE_ARC
            val islandArcKey = "Island.arc"
            val originalDefaults =
                withContext(Dispatchers.EDT) {
                    uiDefaultsOwner.restore(AccentUiKeys.managed)
                    val defaults = UIManager.getDefaults()
                    val keys = AccentUiKeys.managed + islandArcKey
                    val snapshot = keys.associateWith { readRawUiDefault(defaults, it) }
                    UIManager.put(swingKey, Color.BLUE)
                    UIManager.put(underlineHeightKey, 4)
                    UIManager.put(underlineArcKey, 3)
                    UIManager.put(islandArcKey, 14)
                    scheme.setColor(editorKey, Color.CYAN)
                    scheme.applyAccentAttributes(Color.CYAN, scheme::getAttributes)
                    snapshot
                }
            try {
                withPlatformSchemeService {
                    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                        withContext(io) {
                            StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio")))
                                .use { store -> seed(store, original) }
                        }
                        var interrupt = true
                        var entitlement = LicenseEntitlement.LICENSED
                        var nativeWrites: Triple<Int, Color?, Pair<Int, Int>>? = null
                        val application =
                            createStudioPlatformApplication(
                                storage = StudioPlatformStorage(io, configDirectory, editorSchemes(scheme, io).files),
                                observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                                observeEntitlement = { entitlement },
                                applyLeases =
                                    testLeases {
                                        nativeWrites =
                                            withContext(Dispatchers.EDT) {
                                                val height = UIManager.getInt(underlineHeightKey)
                                                val arc = UIManager.getInt(underlineArcKey)
                                                Triple(
                                                    UIManager.getColor(swingKey).rgb,
                                                    scheme.getColor(editorKey),
                                                    height to arc,
                                                )
                                            }
                                        if (interrupt) entitlement = LicenseEntitlement.UNLICENSED
                                    },
                            ).studio
                        try {
                            val ready = assertIs<StudioApplicationState.Ready>(application.start())
                            val editAccent: (DraftRecord) -> DraftRecord = { draft ->
                                StudioElementEditing.setUnderlineHeight(
                                    StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, accent),
                                    9,
                                )
                            }
                            with(applyPlatformDraft(ready, editAccent)) {
                                assertIs<ApplySettlement.NotAccepted>(settlement)
                                assertEquals(ApplyFailure.LeaseLost, failure)
                            }
                            val requested = accent.toColor()
                            assertEquals(Triple(requested.rgb, requested, 9 to 14), nativeWrites)
                            val draft =
                                with(assertNotNull(ready.document)) {
                                    assertEquals(original.currents, currents)
                                    val session = sessions.single()
                                    session.work.drafts.single()
                                }
                            assertEquals(accent, StudioAccentEditing.sample(draft.appearance, AyuVariant.MIRAGE))
                            withContext(Dispatchers.EDT) {
                                assertEquals(Color.BLUE.rgb, UIManager.getColor(swingKey).rgb)
                                assertEquals(Color.CYAN, scheme.getColor(editorKey))
                                assertEquals(4, UIManager.getInt(underlineHeightKey))
                                assertEquals(3, UIManager.getInt(underlineArcKey))
                            }
                            assertEquals(Color.CYAN, withContext(io) { readSavedScheme() }.getColor(editorKey))

                            interrupt = false
                            entitlement = LicenseEntitlement.LICENSED
                            val accepted = applyPlatformDraft(ready, editAccent)
                            assertIs<ApplySettlement.Accepted>(accepted.settlement)
                            withContext(Dispatchers.EDT) {
                                assertEquals(requested.rgb, UIManager.getColor(swingKey).rgb)
                                assertEquals(requested, scheme.getColor(editorKey))
                            }
                            assertEquals(requested, withContext(io) { readSavedScheme() }.getColor(editorKey))
                            val current = assertNotNull(ready.document).currents.global.appearance
                            assertEquals(accent, StudioAccentEditing.sample(current, AyuVariant.MIRAGE))
                            assertEquals(9, StudioElementEditing.settings(current).underlineHeight)
                            withContext(Dispatchers.EDT) {
                                assertEquals(
                                    9,
                                    UIManager.getInt(underlineHeightKey),
                                    "Apply must update the editor tab",
                                )
                                assertEquals(14, UIManager.getInt(underlineArcKey))
                            }
                            verifySyncedTabWidth(ready, swingKey)
                        } finally {
                            application.close()
                        }
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) {
                    uiDefaultsOwner.restore(AccentUiKeys.managed)
                    originalDefaults.forEach(UIManager::put)
                }
            }
        }

    @Test
    fun platformBracketMatchRestoresItsEditorAttributesAfterInterruptedApply(): Unit =
        runBlocking {
            val initial = catalogTestDocument()
            val accent = AccentHex.unsafeOf("#FF55AD")
            val bracket = TextAttributesKey.find("MATCHED_BRACE_ATTRIBUTES")
            val baseline =
                TextAttributes().apply {
                    foregroundColor = Color.CYAN
                    backgroundColor = Color.BLUE
                    fontType = Font.PLAIN
                }
            withContext(Dispatchers.EDT) {
                scheme.name = "Ayu Islands Mirage"
                scheme.applyAccentAttributes(Color.CYAN, scheme::getAttributes)
                seedEditorAccentAttributes(scheme)
                scheme.setAttributes(bracket, baseline)
            }
            withPlatformSchemeService {
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    withContext(io) {
                        StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio")))
                            .use { store -> seed(store, initial) }
                    }
                    var interrupt = true
                    var entitlement = LicenseEntitlement.LICENSED
                    var applied: TextAttributes? = null
                    val application =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, configDirectory, editorSchemes(scheme, io).files),
                            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                            observeEntitlement = { entitlement },
                            applyLeases =
                                testLeases {
                                    applied = withContext(Dispatchers.EDT) { scheme.getAttributes(bracket).clone() }
                                    if (interrupt) entitlement = LicenseEntitlement.UNLICENSED
                                },
                        ).studio
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(application.start())
                        val edit: (DraftRecord) -> DraftRecord = { draft ->
                            val colored = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, accent)
                            StudioElementEditing.select(colored, AccentElementId.BRACKET_MATCH, enabled = true)
                        }
                        val aborted = applyPlatformDraft(ready, edit)
                        (aborted.failure as? ApplyFailure.Native)?.let { throw it.cause }
                        assertEquals(ApplyFailure.LeaseLost, aborted.failure)
                        val expected =
                            baseline.clone().apply {
                                foregroundColor = accent.toColor()
                                fontType = Font.BOLD
                            }
                        assertEquals(expected, applied)
                        assertEquals(baseline, withContext(Dispatchers.EDT) { scheme.getAttributes(bracket) })
                        assertEquals(baseline, withContext(io) { readSavedScheme().getAttributes(bracket) })

                        interrupt = false
                        entitlement = LicenseEntitlement.LICENSED
                        assertIs<ApplySettlement.Accepted>(applyPlatformDraft(ready, edit).settlement)
                        assertEquals(expected, withContext(io) { readSavedScheme().getAttributes(bracket) })

                        val disabled =
                            applyPlatformDraft(ready) {
                                StudioElementEditing.select(it, AccentElementId.BRACKET_MATCH, enabled = false)
                            }
                        assertIs<ApplySettlement.Accepted>(disabled.settlement)
                        assertEquals(baseline, withContext(io) { readSavedScheme().getAttributes(bracket) })

                        assertIs<ApplySettlement.Accepted>(applyPlatformDraft(ready, edit).settlement)
                        val foreign = baseline.clone().apply { foregroundColor = Color.GREEN }
                        withContext(Dispatchers.EDT) { scheme.setAttributes(bracket, foreign) }
                        val recolored =
                            applyPlatformDraft(ready) { draft ->
                                StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, AccentHex.unsafeOf("#80CBC4"))
                            }
                        assertIs<ApplySettlement.Accepted>(recolored.settlement)
                        assertEquals(foreign, withContext(Dispatchers.EDT) { scheme.getAttributes(bracket) })
                        verifyInactiveBracketRestoration(ready, bracket, foreign)
                    } finally {
                        application.close()
                    }
                }
            }
        }

    @Test
    fun platformEditorAccentElementsRestoreTheirValuesAfterInterruptedApply(): Unit =
        runBlocking {
            val accent = AccentHex.unsafeOf("#FF55AD")
            val requested = accent.toColor()
            val keys = EditorAccentKeys()
            val attributes =
                TextAttributes(Color.CYAN, Color.BLUE, Color.GREEN, EffectType.LINE_UNDERSCORE, Font.ITALIC)
            val baselineInlay = attributes.clone().apply { foregroundColor = ColorUtil.toAlpha(Color.CYAN, 112) }
            val baselineTag = attributes.clone().apply { foregroundColor = ColorUtil.toAlpha(Color.CYAN, 96) }
            val baseline = EditorAccentValues(baselineInlay, baselineTag, Color.RED, Color.WHITE, Color.YELLOW)
            val expected =
                EditorAccentValues(
                    attributes.clone().apply { foregroundColor = ColorUtil.toAlpha(requested, 140) },
                    attributes.clone().apply {
                        foregroundColor = null
                        backgroundColor = Color(0x4A2E43)
                    },
                    ColorUtil.toAlpha(requested, 0x1A),
                    requested,
                    requested,
                )
            val originalDefaults =
                withContext(Dispatchers.EDT) {
                    uiDefaultsOwner.restore(AccentUiKeys.managed)
                    val defaults = AccentUiKeys.managed.associateWith { readRawUiDefault(UIManager.getDefaults(), it) }
                    scheme.name = "Ayu Islands Mirage"
                    scheme.applyAccentAttributes(Color.CYAN, scheme::getAttributes)
                    scheme.setAttributes(
                        HighlighterColors.TEXT,
                        TextAttributes().apply { backgroundColor = Color(0x20252A) },
                    )
                    scheme.setAttributes(keys.inlay, baseline.inlay)
                    scheme.setAttributes(keys.tag, baseline.tag)
                    scheme.setColor(keys.caretRow, baseline.caretRow)
                    scheme.setColor(keys.caret, baseline.caret)
                    scheme.setColor(keys.lineNumber, baseline.lineNumber)
                    defaults
                }
            try {
                withPlatformSchemeService {
                    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                        verifyEditorAccentApply(io, keys, baseline, expected, accent)
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) {
                    uiDefaultsOwner.restore(AccentUiKeys.managed)
                    originalDefaults.forEach(UIManager::put)
                }
            }
        }

    private suspend fun verifyEditorAccentApply(
        io: CoroutineDispatcher,
        keys: EditorAccentKeys,
        baseline: EditorAccentValues,
        expected: EditorAccentValues,
        accent: AccentHex,
    ) {
        withContext(io) {
            StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio")))
                .use { store -> seed(store, catalogTestDocument()) }
        }
        var interrupt = true
        var entitlement = LicenseEntitlement.LICENSED
        var applied: EditorAccentValues? = null
        val application =
            createStudioPlatformApplication(
                storage = StudioPlatformStorage(io, configDirectory, editorSchemes(scheme, io).files),
                observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                observeEntitlement = { entitlement },
                applyLeases =
                    testLeases {
                        applied = withContext(Dispatchers.EDT) { keys.read(scheme) }
                        if (interrupt) entitlement = LicenseEntitlement.UNLICENSED
                    },
            ).studio
        try {
            val ready = assertIs<StudioApplicationState.Ready>(application.start())
            val edit: (DraftRecord) -> DraftRecord = { draft ->
                val colored = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, accent)
                val inlay = StudioElementEditing.select(colored, AccentElementId.INLAY_HINTS, enabled = true)
                val caret = StudioElementEditing.select(inlay, AccentElementId.CARET_ROW, enabled = true)
                StudioElementEditing.select(caret, AccentElementId.MATCHING_TAG, enabled = true)
            }
            val aborted = applyPlatformDraft(ready, edit)
            val savedBaselineInlay = baseline.inlay.clone().apply { foregroundColor = Color.CYAN }
            val savedBaselineTag = baseline.tag.clone().apply { foregroundColor = Color.CYAN }
            (aborted.failure as? ApplyFailure.Native)?.let { throw it.cause }
            assertEquals(ApplyFailure.LeaseLost, aborted.failure)
            assertEquals(expected, applied, "All three elements must be applied before settlement")
            assertEquals(baseline, withContext(Dispatchers.EDT) { keys.read(scheme) })
            assertEquals(
                baseline.copy(inlay = savedBaselineInlay, tag = savedBaselineTag),
                withContext(io) { keys.read(readSavedScheme()) },
            )

            interrupt = false
            entitlement = LicenseEntitlement.LICENSED
            assertIs<ApplySettlement.Accepted>(applyPlatformDraft(ready, edit).settlement)
            val savedInlay = expected.inlay.clone().apply { foregroundColor = accent.toColor() }
            val saved = expected.copy(inlay = savedInlay)
            assertEquals(expected, withContext(Dispatchers.EDT) { keys.read(scheme) })
            assertEquals(saved, withContext(io) { keys.read(readSavedScheme()) })

            interrupt = true
            val rejectedAccent = AccentHex.unsafeOf("#73D0FF")
            val recolored =
                applyPlatformDraft(ready) {
                    StudioAccentEditing.choose(it, AyuVariant.MIRAGE, rejectedAccent)
                }
            (recolored.failure as? ApplyFailure.Native)?.let { throw it.cause }
            assertEquals(ApplyFailure.LeaseLost, recolored.failure)
            assertNotEquals(expected.tag, assertNotNull(applied).tag)
            assertEquals(expected, withContext(Dispatchers.EDT) { keys.read(scheme) })
            assertEquals(saved, withContext(io) { keys.read(readSavedScheme()) })
            val retained =
                assertNotNull(ready.document)
                    .sessions
                    .single()
                    .work.drafts
                    .single()
            assertEquals(rejectedAccent, StudioAccentEditing.sample(retained.appearance, AyuVariant.MIRAGE))

            interrupt = false
            entitlement = LicenseEntitlement.LICENSED
            val disabled =
                applyPlatformDraft(ready) { draft ->
                    val acceptedAccent = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, accent)
                    StudioElementEditing.select(acceptedAccent, AccentElementId.INLAY_HINTS, enabled = false)
                }
            assertIs<ApplySettlement.Accepted>(disabled.settlement)
            assertEquals(expected.copy(inlay = baseline.inlay), withContext(Dispatchers.EDT) { keys.read(scheme) })
            assertEquals(saved.copy(inlay = savedBaselineInlay), withContext(io) { keys.read(readSavedScheme()) })

            withContext(Dispatchers.EDT) { scheme.setColor(keys.caret, Color.GREEN) }
            assertIs<ApplySettlement.Accepted>(applyPlatformDraft(ready, edit).settlement)
            assertEquals(expected.copy(caret = Color.GREEN), withContext(Dispatchers.EDT) { keys.read(scheme) })
            assertEquals(saved.copy(caret = Color.GREEN), withContext(io) { keys.read(readSavedScheme()) })
        } finally {
            application.close()
        }
    }

    @Test
    fun platformMixedAccentElementsApplyTogetherAndRestoreOnlyOwnedValues(): Unit =
        runBlocking {
            val keys = MixedAccentKeys()
            val defaults =
                withContext(Dispatchers.EDT) {
                    uiDefaultsOwner.restore(AccentUiKeys.managed)
                    val snapshot =
                        buildSet {
                            addAll(AccentUiKeys.managed)
                            addAll(keys.ui)
                            add("List.background")
                        }.associateWith {
                            readRawUiDefault(UIManager.getDefaults(), it)
                        }
                    keys.ui.forEach { UIManager.put(it, Color.BLUE) }
                    UIManager.put("List.background", Color(0x202020))
                    scheme.name = "Ayu Islands Mirage"
                    seedEditorAccentAttributes(scheme)
                    scheme.applyAccentAttributes(Color.CYAN) { TextAttributes() }
                    keys.editor.forEach { scheme.setColor(it, Color.BLUE) }
                    scheme.setAttributes(keys.linkAttributes, keys.originalLink)
                    snapshot
                }
            try {
                withPlatformSchemeService {
                    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                        verifyMixedAccentApply(io, keys)
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) {
                    uiDefaultsOwner.restore(AccentUiKeys.managed)
                    defaults.forEach(UIManager::put)
                }
            }
        }

    private suspend fun verifyMixedAccentApply(
        io: CoroutineDispatcher,
        keys: MixedAccentKeys,
    ) {
        withContext(io) {
            StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio")))
                .use { store -> seed(store, catalogTestDocument()) }
        }
        val baseline = withContext(Dispatchers.EDT) { keys.read(scheme) }
        val accent = AccentHex.unsafeOf("#80CBC4")
        val color = accent.toColor()
        val thumb = ColorUtil.toAlpha(color, 0x59)
        val expected =
            MixedAccentValues(
                listOf(color, thumb, color, Color(0x2E3938)),
                listOf(color, thumb, color),
                keys.originalLink.clone().apply {
                    foregroundColor = color
                    effectColor = color
                },
            )
        var interrupt = true
        var entitlement = LicenseEntitlement.LICENSED
        var painted: MixedAccentValues? = null
        val application =
            createStudioPlatformApplication(
                storage = StudioPlatformStorage(io, configDirectory, editorSchemes(scheme, io).files),
                observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                observeEntitlement = { entitlement },
                applyLeases =
                    testLeases {
                        painted = withContext(Dispatchers.EDT) { keys.read(scheme) }
                        if (interrupt) entitlement = LicenseEntitlement.UNLICENSED
                    },
            ).studio
        try {
            val ready = assertIs<StudioApplicationState.Ready>(application.start())
            val edit: (DraftRecord) -> DraftRecord = { draft ->
                val colored = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, accent)
                keys.elements.fold(colored) { selected, element ->
                    StudioElementEditing.select(selected, element, enabled = true)
                }
            }
            val aborted = applyPlatformDraft(ready, edit)
            (aborted.failure as? ApplyFailure.Native)?.let { throw it.cause }
            assertEquals(ApplyFailure.LeaseLost, aborted.failure)
            assertEquals(expected, painted)
            assertEquals(baseline, withContext(Dispatchers.EDT) { keys.read(scheme) })

            interrupt = false
            entitlement = LicenseEntitlement.LICENSED
            assertIs<ApplySettlement.Accepted>(applyPlatformDraft(ready, edit).settlement)
            assertEquals(expected, withContext(Dispatchers.EDT) { keys.read(scheme) })
            assertEquals(expected.editor, withContext(io) { keys.readEditor(readSavedScheme()) })

            withContext(Dispatchers.EDT) { UIManager.put(keys.ui.first(), Color.GREEN) }
            val disabled =
                applyPlatformDraft(
                    ready,
                ) { StudioElementEditing.select(it, AccentElementId.SCROLLBAR, enabled = false) }
            assertIs<ApplySettlement.Accepted>(disabled.settlement)
            val disabledValues =
                expected.copy(
                    ui = listOf(Color.GREEN, Color.BLUE, color, Color(0x2E3938)),
                    editor = listOf(color, Color.BLUE, color),
                )
            assertEquals(disabledValues, withContext(Dispatchers.EDT) { keys.read(scheme) })
            assertEquals(disabledValues.editor, withContext(io) { keys.readEditor(readSavedScheme()) })

            assertIs<ApplySettlement.Accepted>(applyPlatformDraft(ready, edit).settlement)
            assertEquals(
                expected.copy(ui = listOf(Color.GREEN, thumb, color, Color(0x2E3938))),
                withContext(Dispatchers.EDT) { keys.read(scheme) },
            )
        } finally {
            application.close()
        }
    }

    @Test
    fun platformChromeTintRestoresDefaultsWhenApplyLosesItsLease(): Unit = verifyPlatformChromeTint(external = false)

    @Test
    fun externalChromeTintWorksWithNativeAccentOverrideOff(): Unit = verifyPlatformChromeTint(external = true)

    private fun verifyPlatformChromeTint(external: Boolean): Unit =
        runBlocking {
            val backgroundKey = "StatusBar.background"
            val foregroundKey = "StatusBar.Widget.foreground"
            val baseline = Color(0x20252A)
            val initialBackground = if (external) null else Color.BLUE
            val peer = withContext(Dispatchers.EDT) { JPanel().apply { background = initialBackground } }
            val original =
                withContext(Dispatchers.EDT) {
                    val chromeKeys = registeredChromeElements().flatMap { it.tintKeys }
                    val keys = AccentUiKeys.managed + chromeKeys
                    uiDefaultsOwner.restore(keys)
                    val defaults = keys.associateWith { readRawUiDefault(UIManager.getDefaults(), it) }
                    UIManager.put(backgroundKey, baseline)
                    UIManager.put(foregroundKey, Color.GRAY)
                    ChromeBaseColors.refresh()
                    scheme.name = "Ayu Islands Mirage"
                    seedEditorAccentAttributes(scheme)
                    scheme.applyAccentAttributes(Color.CYAN) { TextAttributes() }
                    defaults
                }
            try {
                withPlatformSchemeService {
                    if (external) every { AyuLaf.currentThemeName(any()) } returns "Darcula"
                    withStatusBar(peer) {
                        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                            verifyChromeTint(io, backgroundKey, foregroundKey, external, peer)
                        }
                    }
                }
            } finally {
                withContext(Dispatchers.EDT) {
                    uiDefaultsOwner.restore(original.keys)
                    original.forEach(UIManager::put)
                    for (element in registeredChromeElements()) {
                        element.tintBackgroundKeys.forEach(ChromeBaseColors::forgetPluginTint)
                    }
                    ChromeBaseColors.refresh()
                }
            }
        }

    private suspend fun verifyChromeTint(
        io: CoroutineDispatcher,
        backgroundKey: String,
        foregroundKey: String,
        external: Boolean,
        peer: JPanel,
    ) {
        val baseline = withContext(Dispatchers.EDT) { UIManager.getColor(backgroundKey) }
        val originalPeer = withContext(Dispatchers.EDT) { peer.background }
        val accent = AccentHex.unsafeOf("#80CBC4")
        val initial = catalogTestDocument().let { if (external) withExternalChrome(it, accent) else it }
        withContext(io) {
            StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio")))
                .use { store -> seed(store, initial) }
        }
        var interrupt = true
        var entitlement = LicenseEntitlement.LICENSED
        var painted: Color? = null
        var peerPainted: Color? = null
        val application =
            createStudioPlatformApplication(
                storage = StudioPlatformStorage(io, configDirectory, editorSchemes(scheme, io).files),
                observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
                observeEntitlement = { entitlement },
                applyLeases =
                    testLeases {
                        withContext(Dispatchers.EDT) {
                            painted = UIManager.getColor(backgroundKey)
                            peerPainted = peer.background
                        }
                        if (interrupt) entitlement = LicenseEntitlement.UNLICENSED
                    },
            ).studio
        try {
            val ready = assertIs<StudioApplicationState.Ready>(application.start())
            val expected = ChromeTintBlender.blend(accent.toColor(), baseline, TintIntensity.of(32))
            val edit: (DraftRecord) -> DraftRecord = { draft ->
                val colored = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, accent)
                val enabled = StudioChromeTintEditing.setEnabled(colored, enabled = true)
                val selected = StudioChromeTintEditing.select(enabled, AccentElementId.STATUS_BAR, checked = true)
                StudioChromeTintEditing.setIntensity(selected, percent = 32)
            }
            val aborted = applyPlatformDraft(ready, edit)
            (aborted.failure as? ApplyFailure.Native)?.let { throw it.cause }
            assertEquals(ApplyFailure.LeaseLost, aborted.failure)
            assertEquals(expected, painted)
            assertEquals(expected, peerPainted)
            withContext(Dispatchers.EDT) {
                assertSame(originalPeer, peer.background)
                assertSame(baseline, UIManager.getColor(backgroundKey))
                assertSame(Color.GRAY, UIManager.getColor(foregroundKey))
            }

            interrupt = false
            entitlement = LicenseEntitlement.LICENSED
            assertIs<ApplySettlement.Accepted>(applyPlatformDraft(ready, edit).settlement)
            withContext(Dispatchers.EDT) {
                assertEquals(expected, peer.background)
                assertEquals(expected, UIManager.getColor(backgroundKey))
                ChromeBaseColors.refresh()
                assertSame(baseline, ChromeBaseColors[backgroundKey])
                UIManager.put(foregroundKey, Color.GREEN)
            }
            val adjusted = applyPlatformDraft(ready) { StudioChromeTintEditing.setIntensity(it, percent = 48) }
            assertIs<ApplySettlement.Accepted>(adjusted.settlement)
            val adjustedTint = ChromeTintBlender.blend(accent.toColor(), baseline, TintIntensity.of(48))
            assertEquals(adjustedTint, withContext(Dispatchers.EDT) { peer.background })
            val disabled = applyPlatformDraft(ready) { StudioChromeTintEditing.setEnabled(it, enabled = false) }
            assertIs<ApplySettlement.Accepted>(disabled.settlement)
            withContext(Dispatchers.EDT) {
                assertSame(originalPeer, peer.background)
                assertSame(baseline, UIManager.getColor(backgroundKey))
                assertSame(Color.GREEN, UIManager.getColor(foregroundKey))
            }
            val tintEnabled = applyPlatformDraft(ready) { StudioChromeTintEditing.setEnabled(it, enabled = true) }
            assertIs<ApplySettlement.Accepted>(tintEnabled.settlement)
            withContext(Dispatchers.EDT) {
                assertEquals(adjustedTint, UIManager.getColor(backgroundKey))
                assertEquals(adjustedTint, peer.background)
                peer.background = Color.MAGENTA
            }
            val disabledAgain = applyPlatformDraft(ready) { StudioChromeTintEditing.setEnabled(it, enabled = false) }
            assertIs<ApplySettlement.Accepted>(disabledAgain.settlement)
            assertSame(Color.MAGENTA, withContext(Dispatchers.EDT) { peer.background })
        } finally {
            application.close()
        }
    }

    private suspend fun withStatusBar(
        peer: JPanel,
        action: suspend () -> Unit,
    ) {
        val project = mockk<Project>(relaxed = true) { every { basePath } returns null }
        val statusBar = mockk<StatusBar> { every { component } returns peer }
        val projects = mockk<ProjectManager> { every { openProjects } returns arrayOf(project) }
        val windows = mockk<WindowManager>(relaxed = true) { every { getStatusBar(project) } returns statusBar }
        mockkStatic(ProjectManager::class, WindowManager::class)
        try {
            every { ProjectManager.getInstance() } returns projects
            every { WindowManager.getInstance() } returns windows
            action()
        } finally {
            unmockkStatic(WindowManager::class, ProjectManager::class)
        }
    }

    private fun withExternalChrome(
        document: StudioDocument,
        accent: AccentHex,
    ): StudioDocument {
        val fields = document.shared.plugins
        val edits =
            listOf(
                StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS, true),
                StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_CHROME_TINT, true),
                StudioPluginsEdit.Toggle(StudioPluginsToggle.OVERRIDE_NATIVE_ACCENT, false),
                StudioPluginsEdit.Accent(accent),
            ).flatMap { StudioPluginsEditing.edits(fields, it) }
        return document.copy(shared = document.shared.copy(plugins = StudioSharedDraft.project(fields, edits)))
    }

    private class MixedAccentKeys {
        val ui =
            listOf(
                "ProgressBar.foreground",
                "ScrollBar.thumbColor",
                "Link.activeForeground",
                "List.selectionBackground",
            )
        val editor = listOf("PROGRESS_BAR_TRACK", "ScrollBar.thumbColor", "HYPERLINK_COLOR").map(ColorKey::find)
        val linkAttributes = TextAttributesKey.find("HYPERLINK_ATTRIBUTES")
        val originalLink = TextAttributes(Color.BLUE, Color.GRAY, Color.CYAN, EffectType.LINE_UNDERSCORE, Font.ITALIC)
        val elements =
            listOf(
                AccentElementId.PROGRESS_BAR,
                AccentElementId.SCROLLBAR,
                AccentElementId.LINKS,
                AccentElementId.SEARCH_RESULTS,
            )

        fun read(scheme: EditorColorsScheme): MixedAccentValues =
            MixedAccentValues(
                ui.map(UIManager::getColor),
                readEditor(scheme),
                scheme.getAttributes(linkAttributes).clone(),
            )

        fun readEditor(scheme: EditorColorsScheme): List<Color?> = editor.map(scheme::getColor)
    }

    private data class MixedAccentValues(
        val ui: List<Color?>,
        val editor: List<Color?>,
        val link: TextAttributes,
    )

    private class EditorAccentKeys {
        val inlay = TextAttributesKey.find("INLAY_TEXT_WITHOUT_BACKGROUND")
        val tag = TextAttributesKey.find("MATCHED_TAG_NAME")
        val caretRow = ColorKey.find("CARET_ROW_COLOR")
        val caret = ColorKey.find("CARET_COLOR")
        val lineNumber = ColorKey.find("LINE_NUMBER_ON_CARET_ROW_COLOR")

        fun read(scheme: EditorColorsScheme): EditorAccentValues =
            EditorAccentValues(
                scheme.getAttributes(inlay).clone(),
                scheme.getAttributes(tag).clone(),
                scheme.getColor(caretRow),
                scheme.getColor(caret),
                scheme.getColor(lineNumber),
            )
    }

    private data class EditorAccentValues(
        val inlay: TextAttributes,
        val tag: TextAttributes,
        val caretRow: Color?,
        val caret: Color?,
        val lineNumber: Color?,
    )

    private suspend fun verifyInactiveBracketRestoration(
        ready: StudioApplicationState.Ready,
        bracket: TextAttributesKey,
        foreign: TextAttributes,
    ) {
        val mirage = scheme
        val baseline = foreign.clone().apply { foregroundColor = Color.ORANGE }
        val dark =
            withContext(Dispatchers.EDT) {
                InterruptedColorScheme(scheme.parentScheme).apply {
                    name = "Ayu Islands Dark"
                    seedEditorAccentAttributes(this)
                    applyAccentAttributes(Color.ORANGE) { TextAttributes() }
                    setAttributes(bracket, baseline)
                    schemeManager.addScheme(this)
                }
            }
        scheme = dark
        every { AyuLaf.currentThemeName(any()) } returns "Ayu Dark"
        val accent = AccentHex.unsafeOf("#C792EA")
        try {
            val enabled = applyPlatformDraft(ready) { StudioAccentEditing.choose(it, AyuVariant.DARK, accent) }
            assertIs<ApplySettlement.Accepted>(enabled.settlement)
            assertEquals(accent.toColor(), withContext(Dispatchers.EDT) { dark.getAttributes(bracket).foregroundColor })
        } finally {
            scheme = mirage
            every { AyuLaf.currentThemeName(any()) } returns "Ayu Mirage"
        }

        val disabled =
            applyPlatformDraft(ready) {
                StudioElementEditing.select(it, AccentElementId.BRACKET_MATCH, enabled = false)
            }
        assertIs<ApplySettlement.Accepted>(disabled.settlement)
        withContext(Dispatchers.EDT) {
            assertEquals(baseline, dark.getAttributes(bracket))
            assertEquals(foreign, mirage.getAttributes(bracket))
        }
    }

    private fun EditorColorsScheme.applyAccentAttributes(
        accent: Color,
        readAttributes: (TextAttributesKey) -> TextAttributes?,
    ) {
        for (attribute in AccentEditorPalette.attributes(accent, readAttributes)) {
            with(attribute) { setAttributes(first, second) }
        }
    }

    private fun seedEditorAccentAttributes(target: EditorColorsScheme) {
        val keys = EditorAccentKeys()
        val attributes = TextAttributes().apply { foregroundColor = Color.CYAN }
        target.setAttributes(keys.inlay, attributes)
        target.setAttributes(keys.tag, attributes)
    }

    private suspend fun verifySyncedTabWidth(
        ready: StudioApplicationState.Ready,
        accentKey: String,
    ) {
        val enabled =
            applyPlatformDraft(ready) { draft ->
                val synced = StudioElementEditing.syncGlowWidth(draft, enabled = true)
                val glow = StudioGlowEditing.edit(synced, StudioGlowEdit.Enable(true))
                StudioGlowEditing.edit(glow, StudioGlowEdit.Width(12))
            }
        assertIs<ApplySettlement.Accepted>(enabled.settlement)
        val accentBefore = withContext(Dispatchers.EDT) { readRawUiDefault(UIManager.getDefaults(), accentKey) }
        val heightKey = AccentUiKeys.TAB_UNDERLINE_HEIGHT
        withContext(Dispatchers.EDT) { assertEquals(12, UIManager.getInt(heightKey)) }

        val resized = applyPlatformDraft(ready) { StudioGlowEditing.edit(it, StudioGlowEdit.Width(16)) }
        assertIs<ApplySettlement.Accepted>(resized.settlement)
        withContext(Dispatchers.EDT) {
            assertEquals(16, UIManager.getInt(heightKey))
            assertSame(accentBefore, readRawUiDefault(UIManager.getDefaults(), accentKey))
        }

        val disabled = applyPlatformDraft(ready) { StudioGlowEditing.edit(it, StudioGlowEdit.Enable(false)) }
        assertIs<ApplySettlement.Accepted>(disabled.settlement)
        withContext(Dispatchers.EDT) { assertEquals(9, UIManager.getInt(heightKey)) }
        val glowEnabled = applyPlatformDraft(ready) { StudioGlowEditing.edit(it, StudioGlowEdit.Enable(true)) }
        assertIs<ApplySettlement.Accepted>(glowEnabled.settlement)
        withContext(Dispatchers.EDT) { assertEquals(16, UIManager.getInt(heightKey)) }
    }

    private suspend fun applyPlatformDraft(
        ready: StudioApplicationState.Ready,
        edit: (DraftRecord) -> DraftRecord,
    ): ApplyExecution {
        val document = assertNotNull(ready.document)
        val target = StudioTarget.Global
        val id = DraftId("platform-accent")
        val retained = document.sessions.singleOrNull { it.target == target }
        val session = retained ?: assertNotNull(StudioSessionRecords.current(document, target, "settings", id))
        val edited = edit(session.work.drafts.single())
        val pending =
            session.copy(
                generation = session.generation + 1,
                work = session.work.copy(drafts = StudioList(listOf(edited))),
            )
        val submission = ready.coordinator.submit(ApplyRequest(pending, targetGeneration = 0), UUID.randomUUID())
        return assertIs<Submission.Admitted<ApplyExecution>>(submission, submission.toString()).result
    }

    private suspend fun applyPlatformEditorDraft(
        ready: StudioApplicationState.Ready,
        original: StudioDocument,
    ): ApplyExecution {
        val target = StudioTarget.Global
        val id = DraftId("editor-effects")
        val session = assertNotNull(StudioSessionRecords.current(original, target, "settings", id))
        val syntax = StudioSyntaxEditing.edit(session.work.drafts.single(), StudioSyntaxEdit.Preset(SyntaxPreset.NEON))
        val edited = StudioVcsEditing.edit(syntax, StudioVcsEdit.Enable(enabled = true))
        val pending = session.copy(work = session.work.copy(drafts = StudioList(listOf(edited))))
        val submission = ready.coordinator.submit(ApplyRequest(pending, targetGeneration = 0), UUID.randomUUID())
        return assertIs<Submission.Admitted<ApplyExecution>>(submission).result
    }

    private suspend fun withPlatformSchemeService(action: suspend () -> Unit) {
        val lifetime = Disposer.newDisposable()
        mockkObject(AyuLaf)
        try {
            every { AyuLaf.currentThemeName(any()) } returns "Ayu Mirage"
            withContext(Dispatchers.EDT) {
                val services =
                    mockk<EditorColorsManager> {
                        every { activeVisibleScheme } answers {
                            assertTrue(ApplicationManager.getApplication().isDispatchThread)
                            scheme
                        }
                        every { globalScheme } answers { scheme }
                        every { allSchemes } answers {
                            assertTrue(ApplicationManager.getApplication().isDispatchThread)
                            schemeManager.allSchemes.toTypedArray()
                        }
                        every { getScheme(any()) } answers { schemeManager.findSchemeByName(firstArg()) }
                    }
                ApplicationManager.getApplication().replaceService(EditorColorsManager::class.java, services, lifetime)
            }
            action()
        } finally {
            try {
                withContext(Dispatchers.EDT) { Disposer.dispose(lifetime) }
            } finally {
                unmockkObject(AyuLaf)
            }
        }
    }

    @Test
    fun studioSyntaxWaitsForEntitlement(): Unit =
        runBlocking {
            val initial = catalogTestDocument()
            val candidate = withSyntaxSelection(nextDocument(initial))
            val directory = temporaryFolder.newFolder("syntax-entitlement").toPath()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val work = prepare(store, initial, candidate, EffectOwner.SYNTAX)
                    val leases =
                        testLeases().withSyntax(
                            editorEdt,
                            editorSchemes(scheme, io),
                            observeEntitlement = { LicenseEntitlement.UNKNOWN },
                        ) { _, _, _ ->
                            error("Syntax must wait for the license result")
                        }
                    val lease = leases.acquire(effectPlan(initial, candidate, EffectOwner.SYNTAX))
                    val journal = StudioOwnerJournal(store, io)
                    assertEquals(OwnerApply.LeaseLost, journal.apply(work, lease::qualifies, lease::capture))
                    assertEquals(OwnerRollback.Settled, journal.rollback(work))
                    assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
                    assertEquals(initial, assertIs<StoreLoad.Ready>(store.load()).document)
                }
            }
        }

    private fun withSyntaxSelection(document: StudioDocument): StudioDocument {
        val draft = catalogTestWork(document).drafts.single()
        val appearance = StudioSyntaxEditing.edit(draft, StudioSyntaxEdit.Preset(SyntaxPreset.NEON)).appearance
        val accepted = document.currents.global.copy(appearance = appearance)
        val plugins = document.shared.plugins
        val intent = StudioPluginsEdit.Toggle(StudioPluginsToggle.IGNORE_SYNTAX_COLORS, true)
        val patched = StudioSharedDraft.project(plugins, StudioPluginsEditing.edits(plugins, intent))
        val candidate = document.copy(shared = document.shared.copy(plugins = patched))
        return StudioTargets.replace(candidate, StudioTarget.Global, accepted)
    }

    @Test
    fun studioSyntaxPublishesAcceptedFonts(): Unit =
        runBlocking {
            val initial = catalogTestDocument()
            val service = SyntaxIntensityService()
            val directory = temporaryFolder.newFolder("syntax-fonts").toPath()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val candidate = withSyntaxFont(nextDocument(initial), FontStyleOverride.BOLD)
                    val leases = syntaxFontLeases(service, io)
                    val work = prepare(store, initial, candidate, EffectOwner.SYNTAX)
                    val lease = leases.acquire(effectPlan(initial, candidate, EffectOwner.SYNTAX))
                    val journal = StudioOwnerJournal(store, io)
                    assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                    assertNull(service.replacementFontType("Swift", PrimitiveCategory.OPERATOR))
                    assertIs<CommitResult.Committed>(store.commit(work.journal.token, candidate.runtime))
                    assertNull(service.replacementFontType("Swift", PrimitiveCategory.OPERATOR))
                    val acceptance = StudioApplySettlement(store, journal, io, work, release = lease::release)
                    assertIs<ApplySettlement.Accepted>(acceptance.settle())
                    assertEquals(Font.BOLD, service.replacementFontType("Swift", PrimitiveCategory.OPERATOR))

                    val abandoned = withSyntaxFont(nextDocument(candidate), FontStyleOverride.ITALIC)
                    val next = prepare(store, candidate, abandoned, EffectOwner.SYNTAX)
                    val nextLease = leases.acquire(effectPlan(candidate, abandoned, EffectOwner.SYNTAX))
                    assertEquals(OwnerApply.Completed, journal.apply(next, nextLease::qualifies, nextLease::capture))
                    val cancellation = StudioApplySettlement(store, journal, io, next, release = nextLease::release)
                    assertEquals(ApplySettlement.NotAccepted, cancellation.settle())
                    assertEquals(Font.BOLD, service.replacementFontType("Swift", PrimitiveCategory.OPERATOR))
                }
            }
        }

    @Test
    fun studioSyntaxRestoresAcceptedFonts(): Unit =
        runBlocking {
            val initial = catalogTestDocument()
            val service = SyntaxIntensityService()
            val directory = temporaryFolder.newFolder("syntax-fonts-restart").toPath()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val candidate = withSyntaxFont(nextDocument(initial), FontStyleOverride.BOLD)
                    val work = prepare(store, initial, candidate, EffectOwner.SYNTAX)
                    val plan = effectPlan(initial, candidate, EffectOwner.SYNTAX)
                    val lease = syntaxFontLeases(service, io).acquire(plan)
                    val journal = StudioOwnerJournal(store, io)
                    assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                    assertIs<CommitResult.Committed>(store.commit(work.journal.token, candidate.runtime))
                    assertNull(service.replacementFontType("Swift", PrimitiveCategory.OPERATOR))
                }

                val recovered = startSyntaxApplication(directory, io, service)
                assertEquals(Font.BOLD, service.replacementFontType("Swift", PrimitiveCategory.OPERATOR))
                recovered.close()

                val restartedService = SyntaxIntensityService()
                val restarted = startSyntaxApplication(directory, io, restartedService)
                assertEquals(Font.BOLD, restartedService.replacementFontType("Swift", PrimitiveCategory.OPERATOR))
                restarted.close()
            }
        }

    private suspend fun startSyntaxApplication(
        directory: Path,
        io: CoroutineDispatcher,
        service: SyntaxIntensityService,
    ): StudioApplication {
        val application =
            StudioApplication(
                openStore = { StudioAppearanceStore(openStudioFiles(directory)) },
                bootstrap = { store -> StudioBootstrap(store, configDirectory, configDirectory.toString()) },
                ioDispatcher = io,
                observations =
                    StudioObservations(applyInputs = { _, _ -> error("Startup must use the accepted document") }),
                applyLeases = syntaxFontLeases(service, io),
                transactionId = { UUID.randomUUID().toString() },
            )
        assertIs<StudioApplicationState.Ready>(application.start())
        return application
    }

    private fun withSyntaxFont(
        document: StudioDocument,
        style: FontStyleOverride,
    ): StudioDocument {
        val draft = catalogTestWork(document).drafts.single()
        val custom = StudioSyntaxEditing.edit(draft, StudioSyntaxEdit.Preset(SyntaxPreset.CUSTOM))
        val edit = StudioSyntaxEdit.Style("Swift", PrimitiveCategory.OPERATOR, style)
        val appearance = StudioSyntaxEditing.edit(custom, edit).appearance
        val accepted = document.currents.global.copy(appearance = appearance)
        return StudioTargets.replace(document, StudioTarget.Global, accepted)
    }

    private fun syntaxFontLeases(
        service: SyntaxIntensityService,
        io: CoroutineDispatcher,
    ): StudioApplyLeases =
        testLeases().withSyntax(
            editorEdt,
            editorSchemes(scheme, io),
            observeEntitlement = { LicenseEntitlement.LICENSED },
            publishStyles = service::publishAcceptedFontStyles,
        ) { _, _, _ -> SyntaxPreparedChanges(emptyList(), emptyMap()) }

    @Test
    fun studioVcsApplyWritesOnlyTheSelectedAyuSchemeAndRollsBack() = verifyVcsApply(alreadyOwned = false)

    @Test
    fun studioVcsRepeatedApplyRollsBackToAnOwnerThatCanStillRestoreTheOriginalBackground() =
        verifyVcsApply(alreadyOwned = true)

    @Test
    fun studioVcsApplyTracksTheMatchingEditorScheme(): Unit =
        runBlocking {
            val initial = catalogTestDocument()
            val plan = effectPlan(initial, withVcsEnabled(nextDocument(initial), true), EffectOwner.VCS)
            var variant: AyuVariant? = null
            val editor = editorSchemes(scheme, editorEdt)
            val leases = testLeases().withVcs(editorEdt, editor, { variant }) { LicenseEntitlement.LICENSED }
            assertNull(leases.acquire(plan).capture(EffectOwner.VCS))
            variant = AyuVariant.MIRAGE
            assertNull(leases.acquire(plan).capture(EffectOwner.VCS))

            withContext(editorEdt) {
                scheme.name = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE)
                scheme.setColor(ColorKey.find("DIFF_MODIFIED"), Color.YELLOW)
            }
            val lease = leases.acquire(plan)
            assertTrue(lease.qualifies())
            assertNotNull(lease.capture(EffectOwner.VCS))
            assertTrue(lease.qualifies())
            withContext(editorEdt) { scheme.name = "Personal Accent" }
            assertFalse(lease.qualifies())
            withContext(editorEdt) { scheme.name = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE) }
            variant = null
            assertFalse(lease.qualifies())
        }

    private fun verifyVcsApply(alreadyOwned: Boolean): Unit =
        runBlocking {
            val initial = withVcsEnabled(catalogTestDocument(), alreadyOwned)
            val candidate = withVcsEnabled(nextDocument(initial), true)
            val variant = AyuVariant.MIRAGE
            val key = ColorKey.find("DIFF_MODIFIED")
            val attributesKey = TextAttributesKey.find("DIFF_MODIFIED")
            val annotations = EditorColors.ANNOTATIONS_COLOR
            val lastCommit = EditorColors.ANNOTATIONS_LAST_COMMIT_COLOR
            val userAttributes = vcsSampleAttributes()
            val priorAttributes =
                if (alreadyOwned) userAttributes.clone().apply { backgroundColor = Color.ORANGE } else userAttributes
            val inactive = registerInactiveVcsScheme(key)
            withContext(editorEdt) {
                scheme.name = AyuEditorSchemeBinder.targetSchemeName(variant)
                scheme.setColor(key, Color.YELLOW)
                scheme.setAttributes(attributesKey, userAttributes)
                scheme.setColor(annotations, Color.CYAN)
                assertEquals(Color.CYAN, scheme.getColor(lastCommit))
                if (alreadyOwned) {
                    EditorSchemeOverrides.writeAttributes(scheme, EditorSchemeOwner.Vcs, attributesKey, priorAttributes)
                }
            }

            val directory = temporaryFolder.newFolder("apply-vcs").toPath()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val work = prepare(store, initial, candidate, EffectOwner.VCS)
                    val journal = StudioOwnerJournal(store, io)
                    val lease =
                        testLeases()
                            .withVcs(editorEdt, editorSchemes(scheme, io), { variant }, { LicenseEntitlement.LICENSED })
                            .acquire(effectPlan(initial, candidate, EffectOwner.VCS))
                    assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                    assertNotEquals(Color.YELLOW, scheme.getColor(key))
                    assertNotEquals(Color.CYAN, scheme.getColor(lastCommit))
                    assertNotEquals(scheme.getColor(annotations), scheme.getColor(lastCommit))
                    val appliedBackground = scheme.getAttributes(attributesKey)?.backgroundColor
                    assertNotEquals(priorAttributes.backgroundColor, appliedBackground)
                    assertEquals(Color.BLUE, inactive.getColor(key))
                    assertEquals(OwnerRollback.Settled, journal.rollback(work))
                    assertEquals(Color.YELLOW, scheme.getColor(key))
                    assertEquals(Color.CYAN, scheme.getColor(lastCommit))
                    withContext(editorEdt) { scheme.setColor(annotations, Color.GREEN) }
                    assertEquals(Color.GREEN, scheme.getColor(lastCommit))
                    assertEquals(priorAttributes, scheme.getAttributes(attributesKey))
                    assertEquals(Color.BLUE, inactive.getColor(key))
                    if (alreadyOwned) {
                        withContext(editorEdt) {
                            val restore = Recovery.prepareRestore(scheme, EditorSchemeOwner.Vcs).single()
                            assertEquals(OverrideWriteResult.APPLIED, restore.apply())
                            assertEquals(userAttributes, scheme.getAttributes(attributesKey))
                        }
                    }
                }
            }
        }

    @Test
    fun preparedVcsBackgroundReturnRestoresInheritedComposedStyle() =
        verifyVcsInheritedReturn(VcsInheritedReturn.ABORT_APPLY)

    @Test
    fun preparedVcsDisablePreservesAnEffectAddedToTheInheritedStyleAfterApply() =
        verifyVcsInheritedReturn(VcsInheritedReturn.DISABLE_AFTER_EDIT)

    @Test
    fun preparedVcsAbortDisableRestoresTintAndKeepsInheritedEffects() =
        verifyVcsInheritedReturn(VcsInheritedReturn.ABORT_DISABLE)

    @Test
    fun preparedVcsAbortDisableRetainsOwnershipAfterMetadataRetry() =
        verifyVcsInheritedReturn(VcsInheritedReturn.ABORT_DISABLE, interruptMetadata = true)

    @Test
    fun preparedVcsAbortRepeatedApplyRetainsInheritedOwnership() =
        verifyVcsInheritedReturn(VcsInheritedReturn.ABORT_REAPPLY)

    @Test
    fun preparedVcsInterruptedRepeatedApplyRetainsInheritedOwnership() =
        verifyVcsInheritedReturn(VcsInheritedReturn.ABORT_PARTIAL_REAPPLY)

    @Test
    fun preparedVcsInterruptedRepeatedApplyPreservesEffectRemoval() =
        verifyVcsInheritedReturn(VcsInheritedReturn.ABORT_PARTIAL_REAPPLY, removeSecondaryEffect = true)

    private enum class VcsInheritedReturn {
        ABORT_APPLY,
        DISABLE_AFTER_EDIT,
        ABORT_DISABLE,
        ABORT_REAPPLY,
        ABORT_PARTIAL_REAPPLY,
    }

    private fun verifyVcsInheritedReturn(
        mode: VcsInheritedReturn,
        interruptMetadata: Boolean = false,
        removeSecondaryEffect: Boolean = false,
    ) {
        val key = TextAttributesKey.createTextAttributesKey("AYU_TEST_VCS_COMPOSED_PARENT")
        val inherited = vcsSampleAttributes()
        val parent = EditorColorsSchemeImpl(scheme.parentScheme).apply { setAttributes(key, inherited) }
        val properties =
            object : Properties() {
                var failOnWrite = false

                override fun setProperty(
                    propertyName: String,
                    value: String,
                ): Any? {
                    check(!failOnWrite) { "Interrupted before restoring editor metadata" }
                    return super.setProperty(propertyName, value)
                }
            }
        val child =
            object : EditorColorsSchemeImpl(parent) {
                var failOnAttributes = false

                override fun getMetaProperties(): Properties = properties

                override fun setAttributes(
                    attributesKey: TextAttributesKey,
                    attributes: TextAttributes,
                ) {
                    check(!failOnAttributes) { "Interrupted before writing editor attributes" }
                    super.setAttributes(attributesKey, attributes)
                }
            }.apply {
                setAttributes(key, AbstractColorsScheme.INHERITED_ATTRS_MARKER)
            }
        val tint = inherited.clone().apply { backgroundColor = Color.CYAN }
        val prepared = EditorSchemeOverrides.prepareAttributeOverride(child, EditorSchemeOwner.Vcs, key, tint)
        val record = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        assertEquals(tint, child.getAttributes(key))

        if (mode == VcsInheritedReturn.DISABLE_AFTER_EDIT) {
            val manual =
                if (tint.effectType == EffectType.BOXED) {
                    vcsSampleAttributes(underlineColor = Color.ORANGE)
                } else {
                    vcsSampleAttributes(boxColor = Color.ORANGE)
                }
            manual.backgroundColor = tint.backgroundColor
            assertNotEquals(tint, manual)
            assertEquals(tint.backgroundColor, manual.backgroundColor)
            assertEquals(tint.effectType, manual.effectType)
            assertEquals(tint.effectColor, manual.effectColor)
            child.setAttributes(key, manual)
            val disable = Recovery.prepareRestore(child, EditorSchemeOwner.Vcs, rearm = true).single()
            assertEquals(OverrideWriteResult.APPLIED, disable.apply())
            assertEquals(manual, child.getAttributes(key))
            return
        }

        if (mode == VcsInheritedReturn.ABORT_APPLY) {
            assertEquals(Recovery.Status.RESTORED, Recovery.restore(child, record))
            assertEquals(inherited, child.getAttributes(key))
            assertSame(AbstractColorsScheme.INHERITED_ATTRS_MARKER, child.getDirectlyDefinedAttributes(key))
            return
        }

        val rollback =
            if (mode == VcsInheritedReturn.ABORT_REAPPLY || mode == VcsInheritedReturn.ABORT_PARTIAL_REAPPLY) {
                val newTint = tint.clone().apply { backgroundColor = Color.PINK }
                val reapply = EditorSchemeOverrides.prepareAttributeOverride(child, EditorSchemeOwner.Vcs, key, newTint)
                val reapplyRecord = assertNotNull(reapply.recovery)
                if (mode == VcsInheritedReturn.ABORT_PARTIAL_REAPPLY) {
                    child.failOnAttributes = true
                    assertFailsWith<IllegalStateException> { reapply.apply() }
                    assertEquals(tint, child.getAttributes(key))
                    assertEquals(reapplyRecord.written.metadata, properties.getProperty(reapplyRecord.metadataKey))
                    child.failOnAttributes = false
                } else {
                    assertEquals(OverrideWriteResult.APPLIED, reapply.apply())
                    assertEquals(newTint, child.getAttributes(key))
                }
                reapplyRecord
            } else {
                val disable = Recovery.prepareRestore(child, EditorSchemeOwner.Vcs, rearm = true).single()
                assertEquals(OverrideWriteResult.APPLIED, disable.apply())
                assertEquals(inherited, child.getAttributes(key))
                assertSame(AbstractColorsScheme.INHERITED_ATTRS_MARKER, child.getDirectlyDefinedAttributes(key))
                assertNotNull(disable.recovery)
            }
        if (removeSecondaryEffect) {
            val manual =
                TextAttributes(
                    tint.foregroundColor,
                    tint.backgroundColor,
                    tint.effectColor,
                    tint.effectType,
                    tint.fontType,
                )
            assertNotEquals(tint, manual)
            child.setAttributes(key, manual)
            val result = Recovery.restore(child, rollback)
            val disable = Recovery.prepareRestore(child, EditorSchemeOwner.Vcs, rearm = true).single()
            assertEquals(OverrideWriteResult.APPLIED, disable.apply())
            assertEquals(manual, child.getAttributes(key))
            assertEquals(Recovery.Status.FOREIGN, result)
            return
        }
        if (interruptMetadata) {
            properties.failOnWrite = true
            assertFailsWith<IllegalStateException> { Recovery.restore(child, rollback) }
            assertEquals(tint, child.getAttributes(key))
            assertNull(properties.getProperty(rollback.metadataKey))
            properties.failOnWrite = false
        }
        assertEquals(Recovery.Status.RESTORED, Recovery.restore(child, rollback))
        assertEquals(tint, child.getAttributes(key))

        val finalDisable = Recovery.prepareRestore(child, EditorSchemeOwner.Vcs, rearm = true).single()
        assertEquals(OverrideWriteResult.APPLIED, finalDisable.apply())
        assertEquals(inherited, child.getAttributes(key))
        assertSame(AbstractColorsScheme.INHERITED_ATTRS_MARKER, child.getDirectlyDefinedAttributes(key))
    }

    private fun vcsSampleAttributes(
        boxColor: Color = Color.MAGENTA,
        underlineColor: Color = Color.GREEN,
    ): TextAttributes {
        val underline =
            TextAttributes(
                Color.WHITE,
                Color.BLACK,
                underlineColor,
                EffectType.LINE_UNDERSCORE,
                Font.PLAIN,
            )
        val box = TextAttributes(null, null, boxColor, EffectType.BOXED, Font.PLAIN)
        return TextAttributes.merge(underline, box)
    }

    @Test
    fun studioVcsDisableRestoresRegisteredSchemesAndRearmsManualColors() = verifyVcsRelease(VcsRelease.DISABLE)

    @Test
    fun studioVcsLicenseLossPreservesManualColorProtection() = verifyVcsRelease(VcsRelease.ENTITLEMENT_LOSS)

    @Test
    fun studioThemeSwitchPreservesManualVcsColorProtection() = verifyVcsRelease(VcsRelease.THEME_SWITCH)

    @Test
    fun studioVcsAbortedDisableRecoversAllRegisteredSchemesFromTheJournal() = verifyVcsRelease(VcsRelease.ABORT)

    private enum class VcsRelease { DISABLE, ENTITLEMENT_LOSS, ABORT, THEME_SWITCH }

    private fun verifyVcsRelease(release: VcsRelease): Unit =
        runBlocking {
            val themeSwitch = release == VcsRelease.THEME_SWITCH
            val initial = withVcsEnabled(catalogTestDocument(), !themeSwitch)
            val lostEntitlement = release == VcsRelease.ENTITLEMENT_LOSS
            val candidate = withVcsEnabled(nextDocument(initial), lostEntitlement)
            val key = ColorKey.find("DIFF_MODIFIED")
            val inactive = registerInactiveVcsScheme(key)
            withContext(editorEdt) {
                scheme.setColor(key, Color.YELLOW)
                EditorSchemeOverrides.writeColor(scheme, EditorSchemeOwner.Vcs, key, Color.CYAN)
                EditorSchemeOverrides.writeColor(inactive, EditorSchemeOwner.Vcs, key, Color.CYAN)
                inactive.setColor(key, Color.GREEN)
            }

            val directory = temporaryFolder.newFolder("disable-vcs").toPath()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use releaseStore@{ store ->
                    seed(store, initial)
                    val work = prepare(store, initial, candidate, EffectOwner.VCS)
                    val journal = StudioOwnerJournal(store, io)
                    val entitlement =
                        if (lostEntitlement) LicenseEntitlement.UNLICENSED else LicenseEntitlement.LICENSED
                    val leases =
                        testLeases()
                            .withVcs(editorEdt, editorSchemes(scheme, io), { AyuVariant.MIRAGE }, { entitlement })
                    val plan = effectPlan(initial, candidate, EffectOwner.VCS)
                    val choice = StudioThemeChoice("Ayu Mirage", "Ayu Dark").takeIf { themeSwitch }
                    val lease = leases.acquire(plan.copy(route = plan.route.copy(themeChoice = choice)))
                    assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                    assertEquals(Color.YELLOW, scheme.getColor(key))
                    assertEquals(Color.GREEN, inactive.getColor(key))
                    if (release == VcsRelease.ABORT) {
                        val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                        val schemeResources = pending.receipts.mapTo(mutableSetOf()) { it.identity.resource }
                        assertEquals(2, schemeResources.size)
                        val recovery = assertNotNull(leases.recover(pending, CommitResolution.NotCommitted))
                        val recovered = StudioOwnerWork(pending, recovery::recover)
                        assertEquals(OwnerRollback.Settled, journal.rollback(recovered))
                        assertEquals(Color.CYAN, scheme.getColor(key))
                        assertEquals(Color.GREEN, inactive.getColor(key))
                        assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
                        return@releaseStore
                    }
                    assertIs<CommitResult.Committed>(store.commit(work.journal.token, candidate.runtime))
                    assertEquals(OwnerAcceptance.Completed, journal.accept(work))
                    assertEquals(JournalResult.Acknowledged, store.finishAccepted(work.journal.token))
                    withContext(editorEdt) {
                        EditorSchemeOverrides.writeColor(inactive, EditorSchemeOwner.Vcs, key, Color.ORANGE)
                        val expected = if (lostEntitlement || themeSwitch) Color.GREEN else Color.ORANGE
                        assertEquals(expected, inactive.getColor(key))
                        EditorSchemeOverrides.restore(inactive, EditorSchemeOwner.Vcs)
                        assertEquals(Color.GREEN, inactive.getColor(key))
                    }
                }
            }
        }

    private suspend fun registerInactiveVcsScheme(key: ColorKey): EditorColorsSchemeImpl =
        withContext(editorEdt) {
            EditorColorsSchemeImpl(scheme.parentScheme).apply {
                name = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.DARK)
                setColor(key, Color.BLUE)
                schemeManager.addScheme(this)
            }
        }

    private fun withVcsEnabled(
        document: StudioDocument,
        enabled: Boolean,
    ): StudioDocument {
        val draft = catalogTestWork(document).drafts.single()
        val appearance = StudioVcsEditing.edit(draft, StudioVcsEdit.Enable(enabled)).appearance
        val accepted = document.currents.global.copy(appearance = appearance)
        return StudioTargets.replace(document, StudioTarget.Global, accepted)
    }

    @Test
    fun sharedEditorJournalRecoversVcsWithoutChangingAcceptedAccent() =
        runBlocking {
            val directory = temporaryFolder.newFolder("vcs-appearance").toPath()
            val original = catalogTestDocument()
            val accentDocument = nextDocument(original)
            val vcsDocument = nextDocument(accentDocument)
            val accentKey = AccentEditorPalette.colorKeys.first()
            val accentMetadataKey = SchemeEntry.ColorEntry(accentKey).metadataKey
            val vcsKey = ColorKey.createColorKey("AYU_TEST_STUDIO_VCS_COLOR")
            val vcsSchemeIdKey = StudioEditorSchemeDomain.VCS.metadataKey
            withContext(editorEdt) { scheme.setColor(vcsKey, Color.BLUE) }

            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                val accentOwnership =
                    StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                        seed(store, original)
                        val editor = editorSchemes(scheme, io)
                        val journal = StudioOwnerJournal(store, io)
                        val accent = assertNotNull(capture(Color.ORANGE, accentDocument, editor))
                        val accentWork = prepare(store, original, accentDocument)
                        assertEquals(OwnerApply.Completed, journal.apply(accentWork, accent::qualifies) { accent })
                        assertIs<CommitResult.Committed>(store.commit(accentWork.journal.token, accentDocument.runtime))
                        val accepted = assertIs<StoreLoad.Recovering>(store.load()).journal
                        val acceptedWork = StudioOwnerWork(accepted) { _, _ -> accent }
                        assertEquals(OwnerAcceptance.Completed, journal.accept(acceptedWork))
                        assertEquals(JournalResult.Acknowledged, store.finishAccepted(accepted.token))
                        val acceptedOwnership =
                            assertNotNull(readSavedScheme().metaProperties.getProperty(accentMetadataKey))

                        val operation =
                            assertNotNull(
                                StudioEditorSchemeOperation.capture(
                                    StudioEditorSchemeDomain.VCS,
                                    vcsDocument.header.transactionId,
                                    editorEdt,
                                    editor,
                                ) { target ->
                                    listOf(
                                        EditorSchemeOverrides.prepareColorOverride(
                                            target,
                                            EditorSchemeOwner.Vcs,
                                            vcsKey,
                                            Color.CYAN,
                                        ),
                                    )
                                },
                            )
                        val work = prepare(store, accentDocument, vcsDocument, EffectOwner.VCS)
                        assertEquals(OwnerApply.Completed, journal.apply(work, operation::qualifies) { operation })
                        val saved = readSavedScheme()
                        assertEquals(Color.CYAN, saved.getColor(vcsKey))
                        assertEquals(vcsDocument.header.transactionId, saved.metaProperties.getProperty(vcsSchemeIdKey))
                        acceptedOwnership
                    }

                val reopened =
                    withContext(editorEdt) {
                        val target = readSavedScheme()
                        schemeManager.addScheme(target)
                        EditorSchemeOverrides.reset()
                        target
                    }
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                    val editor = editorSchemes(reopened, io)
                    val work =
                        StudioOwnerWork(pending) { owner, receipts ->
                            assertEquals(EffectOwner.VCS, owner)
                            StudioEditorSchemeOperation.reattach(
                                StudioEditorSchemeDomain.VCS,
                                pending.token.transactionId,
                                receipts,
                                editorEdt,
                                editor,
                            )
                        }
                    assertEquals(OwnerRollback.Settled, StudioOwnerJournal(store, io).rollback(work))
                    assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
                }
                val saved = readSavedScheme()
                assertEquals(Color.BLUE, saved.getColor(vcsKey))
                assertEquals(Color.ORANGE, saved.getColor(accentKey))
                assertEquals(accentDocument.header.transactionId, saved.metaProperties[ACCENT_SCHEME_ID])
                assertEquals(accentOwnership, saved.metaProperties.getProperty(accentMetadataKey))
                assertNull(saved.metaProperties[vcsSchemeIdKey])
            }
        }

    private fun prepareEditableCopy(): AbstractColorsScheme {
        val original = assertIs<AbstractColorsScheme>(scheme.parentScheme)
        scheme.name = Scheme.EDITABLE_COPY_PREFIX + original.name
        scheme.metaProperties.setProperty(AbstractColorsScheme.META_INFO_ORIGINAL, original.name)
        assertSame(original, scheme.original)
        // Materialize both values locally even though the test scheme inherits from the same original.
        val keyword = DefaultLanguageHighlighterColors.KEYWORD
        val row = EditorColors.CARET_ROW_COLOR
        scheme.setAttributes(keyword, AbstractColorsScheme.INHERITED_ATTRS_MARKER)
        scheme.setAttributes(keyword, assertNotNull(original.directlyDefinedAttributes[keyword.externalName]).clone())
        scheme.setColor(row, AbstractColorsScheme.INHERITED_COLOR_MARKER)
        scheme.setColor(row, assertNotNull(original.directlyDefinedColors[row]))
        return original
    }

    @Test
    fun studioFinishesRecoveryWhenTheEditorOmitsValuesMatchingTheOriginal() = verifyEditableRecovery()

    @Test
    fun studioRestoresCustomValuesAfterApplyingTheOriginal() = verifyEditableRecovery(applyOriginal = true)

    @Test
    fun studioKeepsRecoveryPendingWhenAnAttributeHasNoValue() =
        verifyEditableRecovery { xml ->
            val empty = Element("option").setAttribute("name", DefaultLanguageHighlighterColors.KEYWORD.externalName)
            xml.addContent(Element("attributes").addContent(empty))
        }

    @Test
    fun studioKeepsRecoveryPendingWhenTheSavedCopyLosesItsParent() =
        verifyEditableRecovery { xml -> assertTrue(xml.removeAttribute("parent_scheme")) }

    private fun verifyEditableRecovery(
        applyOriginal: Boolean = false,
        corrupt: ((Element) -> Unit)? = null,
    ): Unit =
        runBlocking {
            val original = withContext(editorEdt) { prepareEditableCopy() }
            val text = DefaultLanguageHighlighterColors.KEYWORD
            val row = EditorColors.CARET_ROW_COLOR
            val originalText = assertNotNull(original.getAttributes(text))
            val originalRow = assertNotNull(original.getColor(row))
            val customText = originalText.clone().apply { foregroundColor = Color.ORANGE }
            val appliedText = if (applyOriginal) originalText else customText
            val appliedRow = if (applyOriginal) originalRow else Color.ORANGE
            if (applyOriginal) {
                withContext(editorEdt) {
                    scheme.setAttributes(text, customText)
                    scheme.setColor(row, Color.ORANGE)
                }
            }

            val directory = temporaryFolder.newFolder("partial-scheme").toPath()
            val initial = catalogTestDocument()
            val next = nextDocument(initial)
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val work = prepare(store, initial, next)
                    val operation =
                        StudioEditorSchemeOperation.capture(
                            StudioEditorSchemeDomain.ACCENT,
                            next.header.transactionId,
                            editorEdt,
                            editorSchemes(scheme, io),
                        ) { target ->
                            val owner = EditorSchemeOwner.AlwaysOn
                            listOf(
                                EditorSchemeOverrides.prepareAttributeOverride(target, owner, text, appliedText),
                                EditorSchemeOverrides.prepareColorOverride(target, owner, row, appliedRow),
                            )
                        }
                    assertNotNull(operation)
                    val applied = StudioOwnerJournal(store, io).apply(work, operation::qualifies) { operation }
                    assertEquals(OwnerApply.Completed, applied)
                }
                val reopened =
                    withContext(editorEdt) {
                        val saved = readSavedScheme()
                        assertEquals(appliedRow, saved.getColor(row))
                        assertEquals(appliedText, saved.getAttributes(text))
                        assertEquals(applyOriginal, text.externalName !in saved.directlyDefinedAttributes)
                        assertEquals(applyOriginal, row !in saved.directlyDefinedColors)
                        schemeManager.addScheme(saved)
                        EditorSchemeOverrides.reset()
                        saved
                    }
                val save = {
                    saveApplicationSettings()
                    if (corrupt != null && reopened.metaProperties[ACCENT_SCHEME_ID] != null) {
                        val file = savedSchemeFile()
                        val xml = JDOMUtil.load(file)
                        corrupt(xml)
                        file.writeText(JDOMUtil.writeElement(xml))
                    }
                }
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                    val work =
                        StudioOwnerWork(pending) { _, receipts ->
                            StudioEditorSchemeOperation.reattach(
                                StudioEditorSchemeDomain.ACCENT,
                                pending.token.transactionId,
                                receipts,
                                editorEdt,
                                editorSchemes(reopened, io, save),
                            )
                        }
                    val result = StudioOwnerJournal(store, io).rollback(work)
                    if (corrupt != null) {
                        val failure = assertIs<OwnerRollback.OwnerFailed>(result)
                        assertEquals("Could not confirm the saved ACCENT scheme", failure.cause.message)
                        assertIs<StoreLoad.Recovering>(store.load())
                        return@runBlocking
                    }
                    assertEquals(OwnerRollback.Settled, result)
                    assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
                    assertEquals(initial, assertIs<StoreLoad.Ready>(store.load()).document)
                }
                val saved = readSavedScheme()
                if (applyOriginal) {
                    assertEquals(customText, saved.getAttributes(text))
                    assertEquals(Color.ORANGE, saved.getColor(row))
                } else {
                    assertEquals(originalText, reopened.getAttributes(text))
                    assertEquals(originalRow, reopened.getColor(row))
                    assertFalse(saved.directlyDefinedAttributes.containsKey(text.externalName))
                    assertFalse(saved.directlyDefinedColors.containsKey(row))
                }
                assertNull(saved.metaProperties[SchemeEntry.AttributesEntry(text).metadataKey])
                assertNull(saved.metaProperties[SchemeEntry.ColorEntry(row).metadataKey])
                assertNull(saved.metaProperties[ACCENT_SCHEME_ID])
            }
        }

    @Test
    fun omittedWriteDoesNotOwnLaterEditsOrExplicitInheritance() {
        val original = prepareEditableCopy()
        val row = EditorColors.CARET_ROW_COLOR
        val color = assertNotNull(original.getColor(row))
        scheme.setColor(row, Color.ORANGE)
        val change = EditorSchemeOverrides.prepareColorOverride(scheme, EditorSchemeOwner.AlwaysOn, row, color)
        val record = assertNotNull(change.recovery)
        assertEquals(OverrideWriteResult.APPLIED, change.apply())
        val stored = saveAndReload()
        val saved = Recovery.SavedScheme(stored, emptySet())
        EditorSchemeOverrides.reset()

        val inherited = readSavedScheme().apply { setColor(row, AbstractColorsScheme.INHERITED_COLOR_MARKER) }
        assertEquals(Recovery.Status.FOREIGN, Recovery.restore(inherited, record, saved = saved))
        assertSame(AbstractColorsScheme.INHERITED_COLOR_MARKER, inherited.directlyDefinedColors[row])
        val edited = readSavedScheme().apply { setColor(row, Color.GREEN) }
        assertEquals(Recovery.Status.FOREIGN, Recovery.restore(edited, record, saved = saved))
        assertEquals(Color.GREEN, edited.getColor(row))
        val reassigned = readSavedScheme().apply { metaProperties.setProperty(record.metadataKey, "foreign") }
        assertEquals(Recovery.Status.FOREIGN, Recovery.restore(reassigned, record, saved = saved))
        assertEquals("foreign", reassigned.metaProperties[record.metadataKey])

        val reopened = readSavedScheme()
        stored.setColor(row, Color.GREEN)
        assertFailsWith<IllegalStateException> { Recovery.restore(reopened, record, saved = saved) }
        assertFalse(reopened.directlyDefinedColors.containsKey(row))
        assertEquals(record.written.metadata, reopened.metaProperties.getProperty(record.metadataKey))
    }

    @Test
    fun omissionRequiresTheExpectedValueAndBothOwnershipMarkers() {
        val value = EditorSchemeOverrides.SchemeValue.ColorValue(Color.CYAN)
        val other = EditorSchemeOverrides.SchemeValue.ColorValue(Color.ORANGE)
        val expected = Recovery.Cell("C,${Color.CYAN.rgb}", "owner")
        val record = Recovery.Record("key", expected, expected.copy(metadata = "pending"))
        assertTrue(Recovery.confirmsOmission(expected, "owner", "owner", value))
        assertFalse(Recovery.confirmsOmission(expected, null, "owner", value))
        assertFalse(Recovery.confirmsOmission(expected, "owner", null, value))
        assertFalse(Recovery.confirmsOmission(expected, "owner", "owner", other))
        assertTrue(Recovery.confirmsOmission(expected, "pending", "owner", value, record))
        assertFalse(Recovery.confirmsOmission(expected, "pending", null, value, record))
        val unrelated = record.copy(before = expected.copy(metadata = "other"))
        assertFalse(Recovery.confirmsOmission(expected, "pending", "owner", value, unrelated))
    }

    private fun AbstractColorsScheme.confirms(
        record: Recovery.Record,
        expected: Recovery.Cell = record.before,
    ): Boolean = Recovery.SavedScheme(this, emptySet()).matches(scheme, record, expected)

    @Test
    fun omittedColorRequiresTheSameEditableCopyAndUnchangedOwnership() {
        prepareEditableCopy()
        val row = EditorColors.CARET_ROW_COLOR
        val change = EditorSchemeOverrides.prepareColorOverride(scheme, EditorSchemeOwner.AlwaysOn, row, Color.ORANGE)
        val record = assertNotNull(change.recovery)
        val saved = saveAndReload()
        assertTrue(saved.confirms(record))
        saved.setColor(row, AbstractColorsScheme.INHERITED_COLOR_MARKER)
        assertFalse(saved.confirms(record))
        val foreign = readSavedScheme().apply { setColor(row, Color.GREEN) }
        assertFalse(foreign.confirms(record))
        val reassigned = readSavedScheme().apply { metaProperties.setProperty(record.metadataKey, "foreign") }
        assertFalse(reassigned.confirms(record))
        val detached = readSavedScheme().apply { metaProperties.remove(AbstractColorsScheme.META_INFO_ORIGINAL) }
        assertFalse(detached.confirms(record))
        val renamed = readSavedScheme().apply { name = "Personal copy" }
        assertFalse(renamed.confirms(record))
        scheme.name = renamed.name
        assertFalse(renamed.confirms(record))
    }

    @Test
    fun missingAttributeCannotConfirmACustomValueOrAnEditDuringSave() {
        prepareEditableCopy()
        val keyword = DefaultLanguageHighlighterColors.KEYWORD
        val custom = TextAttributes().apply { foregroundColor = Color.ORANGE }
        val change = EditorSchemeOverrides.prepareAttributeOverride(scheme, EditorSchemeOwner.Syntax, keyword, custom)
        val record = assertNotNull(change.recovery)
        val saved = saveAndReload()
        assertTrue(saved.confirms(record))
        val inherited = readSavedScheme().apply { setAttributes(keyword, AbstractColorsScheme.INHERITED_ATTRS_MARKER) }
        assertFalse(inherited.confirms(record))
        scheme.setAttributes(keyword, custom)
        assertFalse(saved.confirms(record))
        assertFalse(saved.confirms(record, Recovery.observe(scheme, record)))
    }

    @Test
    fun studioRestoresReopenedEditorAccentAndKeepsTheUsersLaterColor() = verifyStudioRestart(Restart.INTERRUPTED)

    @Test
    fun studioKeepsAcceptedEditorAccentAfterRestart() = verifyStudioRestart(Restart.COMMITTED)

    @Test
    fun studioFinishesInterruptedApplyWhenTheSchemeWasNeverSaved() = verifyStudioRestart(Restart.BEFORE_ENROLLMENT)

    private enum class Restart { COMMITTED, INTERRUPTED, BEFORE_ENROLLMENT }

    private fun saveApplicationSettings() {
        val application = ApplicationManager.getApplication() as ApplicationEx
        application.isSaveAllowed = true
        try {
            application.saveSettings()
        } finally {
            application.isSaveAllowed = false
        }
    }

    private fun verifyStudioRestart(scenario: Restart): Unit =
        runBlocking {
            val committed = scenario == Restart.COMMITTED
            val saveNative = scenario != Restart.BEFORE_ENROLLMENT
            val first = AccentEditorPalette.colorKeys.first()
            val second = AccentEditorPalette.colorKeys[1]
            val directory = temporaryFolder.newFolder("appearance").toPath()
            val initial = catalogTestDocument()
            val next = nextDocument(initial)
            withContext(editorEdt) {
                scheme.setColor(first, Color.BLUE)
                EditorSchemeOverrides.writeColor(scheme, EditorSchemeOwner.AlwaysOn, first, Color.CYAN)
                if (!saveNative) schemeManager.save()
            }
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val save = if (saveNative) ::saveApplicationSettings else ({})
                    val work = prepare(store, initial, next)
                    val editor = editorSchemes(scheme, io, save)
                    val operation = assertNotNull(capture(Color.ORANGE, next, editor))
                    val applied = StudioOwnerJournal(store, io).apply(work, operation::qualifies) { operation }
                    if (saveNative) {
                        assertEquals(OwnerApply.Completed, applied)
                        val saved = readSavedScheme()
                        assertEquals(Color.ORANGE, saved.getColor(first))
                        assertEquals(Color.ORANGE, saved.getColor(AccentEditorPalette.tabUnderline))
                        if (committed) {
                            assertNull(capture(Color.ORANGE, nextDocument(next), editor))
                            assertIs<CommitResult.Committed>(store.commit(work.journal.token, next.runtime))
                        }
                    } else {
                        assertIs<OwnerApply.OwnerFailed>(applied)
                    }
                }
                val reopened =
                    withContext(editorEdt) {
                        val schemeId = assertNotNull(scheme.metaProperties.getProperty(ACCENT_SCHEME_ID))
                        scheme.setColor(second, Color.GREEN)
                        scheme.setSaveNeeded(true)
                        val saved = if (saveNative) saveAndReload() else readSavedScheme()
                        assertEquals(schemeId.takeIf { saveNative }, saved.metaProperties[ACCENT_SCHEME_ID])
                        schemeManager.addScheme(saved)
                        EditorSchemeOverrides.reset()
                        saved
                    }
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    settleRecoveredAccent(store, reopened, next, io, scenario)
                }
                val saved = readSavedScheme()
                val expected = if (committed) Color.ORANGE else Color.CYAN
                assertEquals(expected, reopened.getColor(first))
                assertEquals(expected, saved.getColor(first))
                if (saveNative) assertEquals(Color.GREEN, saved.getColor(second))
                assertNull(saved.metaProperties[FONT_OWNERSHIP_ID_KEY])
                if (committed) {
                    assertNotNull(saved.metaProperties[ACCENT_SCHEME_ID])
                } else {
                    assertNull(saved.metaProperties[ACCENT_SCHEME_ID])
                }
            }
        }

    private suspend fun settleRecoveredAccent(
        store: StudioAppearanceStore,
        reopened: EditorColorsSchemeImpl,
        next: StudioDocument,
        io: CoroutineDispatcher,
        scenario: Restart,
    ) {
        val first = AccentEditorPalette.colorKeys.first()
        val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
        var available = scenario != Restart.INTERRUPTED
        var saveFields = available
        var saveCleanup = available
        val saveRecovery = {
            val enrolled = reopened.metaProperties[ACCENT_SCHEME_ID] != null
            if (saveFields && (saveCleanup || enrolled)) saveApplicationSettings()
        }
        val editor =
            editorSchemes(reopened, io, saveRecovery) {
                if (available) schemeManager.allSchemes else emptyList()
            }
        val transactionId = pending.token.transactionId
        val work =
            StudioOwnerWork(pending) { _, receipts ->
                StudioEditorSchemeOperation.reattach(
                    StudioEditorSchemeDomain.ACCENT,
                    transactionId,
                    receipts,
                    editorEdt,
                    editor,
                )
            }
        val journal = StudioOwnerJournal(store, io)
        if (scenario == Restart.COMMITTED) {
            assertEquals(OwnerAcceptance.Completed, journal.accept(work))
            assertEquals(JournalResult.Acknowledged, store.finishAccepted(pending.token))
            abortSecondAccent(store, journal, next, reopened, io)
        } else {
            if (!available) {
                assertEquals(OwnerRollback.Pending, journal.rollback(work))
                assertEquals(Color.ORANGE, readSavedScheme().getColor(first))
                available = true
                assertIs<OwnerRollback.OwnerFailed>(journal.rollback(work))
                assertEquals(Color.CYAN, reopened.getColor(first))
                assertEquals(Color.ORANGE, readSavedScheme().getColor(first))
                val observed = assertIs<StoreLoad.Recovering>(store.load()).journal
                val firstReceipt =
                    observed.receipts.single { it.identity.field.endsWith(first.externalName) }
                assertEquals(RestoreStatus.OWNED, firstReceipt.status)
                saveFields = true
                assertIs<OwnerRollback.OwnerFailed>(journal.rollback(work))
                val partiallySaved = readSavedScheme()
                assertEquals(Color.CYAN, partiallySaved.getColor(first))
                assertNotNull(partiallySaved.metaProperties[ACCENT_SCHEME_ID])
                saveCleanup = true
            }
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
        }
    }

    private fun prepare(
        store: StudioAppearanceStore,
        initial: StudioDocument,
        candidate: StudioDocument,
        owner: EffectOwner = EffectOwner.ACCENT,
    ): StudioOwnerWork {
        val pending = RecoveryPlan(StudioTarget.Global, StudioList(listOf(owner)))
        assertIs<PrepareResult.Prepared>(store.prepare(initial.header.revision, candidate, pending))
        return StudioOwnerWork(assertIs<StoreLoad.Recovering>(store.load()).journal)
    }

    private fun seed(
        store: StudioAppearanceStore,
        initial: StudioDocument,
    ) {
        assertEquals(StoreLoad.Empty, store.load())
        assertEquals(JournalResult.Acknowledged, store.preserveSource(initial.header.migration))
        val plan = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
        val token = assertIs<PrepareResult.Prepared>(store.prepare(-1, initial, plan)).token
        assertIs<CommitResult.Committed>(store.commit(token, initial.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(token))
    }

    private suspend fun abortSecondAccent(
        store: StudioAppearanceStore,
        journal: StudioOwnerJournal,
        initial: StudioDocument,
        scheme: EditorColorsSchemeImpl,
        io: CoroutineDispatcher,
    ) {
        val schemeId = assertNotNull(scheme.metaProperties.getProperty(ACCENT_SCHEME_ID))
        val next = nextDocument(initial)
        val work = prepare(store, initial, next)
        val operation = assertNotNull(capture(Color.PINK, next, editorSchemes(scheme, io), neutral = Color.RED))
        assertEquals(OwnerApply.Completed, journal.apply(work, operation::qualifies) { operation })
        assertEquals(Color.RED, readSavedScheme().getColor(AccentEditorPalette.tabUnderline))
        assertEquals(OwnerRollback.Settled, journal.rollback(work))
        assertEquals(schemeId, scheme.metaProperties.getProperty(ACCENT_SCHEME_ID))
    }

    @Test
    fun studioRestoresTheOriginalSchemeWhenTheSelectedEditorChanges() = verifyConcurrentEdit(switchScheme = true)

    @Test
    fun studioPreservesTheUsersEditorColorChangedDuringApply() = verifyConcurrentEdit(switchScheme = false)

    private fun verifyConcurrentEdit(switchScheme: Boolean): Unit =
        runBlocking {
            val key = AccentEditorPalette.colorKeys.first()
            val laterKey = AccentEditorPalette.colorKeys[1]
            val replacement = EditorColorsSchemeImpl(scheme.parentScheme).apply { setColor(key, Color.GREEN) }
            withContext(editorEdt) { scheme.setColor(key, Color.BLUE) }
            val initial = catalogTestDocument()
            val next = nextDocument(initial)
            val directory = temporaryFolder.newFolder("appearance").toPath()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    seed(store, initial)
                    val active = {
                        if (scheme.getColor(key) != Color.ORANGE) {
                            scheme
                        } else if (switchScheme) {
                            replacement
                        } else {
                            scheme.also { it.setColor(laterKey, Color.GREEN) }
                        }
                    }
                    val editor = editorSchemes(scheme, io, active = active)
                    assertTrue(editor.files.find(StudioEditorSchemeDomain.ACCENT, next.header.transactionId).isEmpty())
                    assertNull(capture(Color.ORANGE, next, editorSchemes(scheme, io, active = { null })))
                    assertNull(capture(Color.ORANGE, next, editorSchemes(scheme, io) { emptyList() }))
                    val work = prepare(store, initial, next)
                    val operation = assertNotNull(capture(Color.ORANGE, next, editor))
                    val journal = StudioOwnerJournal(store, io)
                    val applied = journal.apply(work, operation::qualifies) { operation }
                    if (switchScheme) {
                        assertEquals(OwnerApply.LeaseLost, applied)
                    } else {
                        assertIs<OwnerApply.OwnerFailed>(applied)
                    }
                    assertEquals(Color.ORANGE, scheme.getColor(key))
                    assertEquals(OwnerRollback.Settled, journal.rollback(work))
                    val saved = readSavedScheme()
                    assertEquals(Color.BLUE, saved.getColor(key))
                    if (!switchScheme) assertEquals(Color.GREEN, saved.getColor(laterKey))
                    assertEquals(Color.GREEN, replacement.getColor(key))
                }
            }
        }

    @Test
    fun interruptedApplyRestoresPreviousAccentOnReopenedScheme() {
        val key = ColorKey.createColorKey("AYU_TEST_RECOVERY_COLOR")
        val owner = EditorSchemeOwner.AlwaysOn
        scheme.setColor(key, Color.BLUE)
        EditorSchemeOverrides.writeColor(scheme, owner, key, Color.CYAN)
        val metadataKey = SchemeEntry.ColorEntry(key).metadataKey
        val previousMetadata = scheme.metaProperties.getProperty(metadataKey)
        schemeManager.save()

        val prepared = EditorSchemeOverrides.prepareColorOverride(scheme, owner, key, Color.ORANGE)
        val recovery = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        val reloaded = saveAndReload()
        assertEquals(Color.ORANGE, reloaded.getColor(key))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))

        assertEquals(Color.CYAN, reloaded.getColor(key))
        assertEquals(previousMetadata, reloaded.metaProperties.getProperty(metadataKey))
        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))
        EditorSchemeOverrides.restore(reloaded, owner)
        assertEquals(Color.BLUE, reloaded.getColor(key))
    }

    @Test
    fun interruptedApplyRestoresInheritedAttributes() {
        val key = DefaultLanguageHighlighterColors.KEYWORD
        val original = assertNotNull(scheme.getAttributes(key)).clone()
        val requested = original.clone().apply { foregroundColor = Color.ORANGE }
        val prepared =
            EditorSchemeOverrides.prepareAttributeOverride(scheme, EditorSchemeOwner.AlwaysOn, key, requested)
        val recovery = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        val reloaded = saveAndReload()
        assertEquals(requested, reloaded.getAttributes(key))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))

        assertEquals(original, reloaded.getAttributes(key))
        assertNull(reloaded.metaProperties.getProperty(recovery.metadataKey))
        val direct = reloaded.directlyDefinedAttributes[key.externalName]
        assertTrue(direct == null || direct === AbstractColorsScheme.INHERITED_ATTRS_MARKER)
    }

    @Test
    fun interruptedReturnRestoresPreviouslyOwnedAttributesOnReopenedScheme() {
        val owner = EditorSchemeOwner.Syntax
        val key = DefaultLanguageHighlighterColors.KEYWORD
        val original = assertNotNull(scheme.getAttributes(key)).clone()
        val owned = original.clone().apply { foregroundColor = Color.ORANGE }
        EditorSchemeOverrides.writeAttributes(scheme, owner, key, owned)
        val metadataKey = SchemeEntry.AttributesEntry(key).metadataKey
        val metadata = assertNotNull(scheme.metaProperties.getProperty(metadataKey))

        val otherKey = ColorKey.createColorKey("AYU_TEST_OTHER_EDITOR_OWNER")
        EditorSchemeOverrides.writeColor(scheme, EditorSchemeOwner.Vcs, otherKey, Color.CYAN)
        val previous = saveAndReload()
        schemeManager.addScheme(previous)
        EditorSchemeOverrides.reset()

        val prepared = Recovery.prepareRestore(previous, owner).single()
        val record = assertNotNull(prepared.recovery)
        assertEquals(metadataKey, record.metadataKey)
        assertEquals(owned, previous.getAttributes(key))
        assertEquals(metadata, previous.metaProperties.getProperty(metadataKey))
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        val reloaded = saveAndReload()
        assertEquals(original, reloaded.getAttributes(key))
        assertNull(reloaded.metaProperties.getProperty(metadataKey))
        val direct = reloaded.directlyDefinedAttributes[key.externalName]
        assertTrue(direct == null || direct === AbstractColorsScheme.INHERITED_ATTRS_MARKER)
        assertEquals(Color.CYAN, reloaded.getColor(otherKey))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, record))

        assertEquals(owned, reloaded.getAttributes(key))
        assertEquals(metadata, reloaded.metaProperties.getProperty(metadataKey))
        EditorSchemeOverrides.restore(reloaded, owner)
        assertEquals(original, reloaded.getAttributes(key))
    }

    @Test
    fun preparedReturnRelinquishesTheUsersChangedValue() {
        val owner = EditorSchemeOwner.Vcs
        val key = ColorKey.createColorKey("AYU_TEST_RELINQUISH_VCS_COLOR")
        scheme.setColor(key, Color.BLUE)
        EditorSchemeOverrides.writeColor(scheme, owner, key, Color.CYAN)
        scheme.setColor(key, Color.GREEN)

        val prepared = Recovery.prepareRestore(scheme, owner).single()
        val record = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.RELINQUISHED, prepared.apply())
        val reloaded = saveAndReload()
        assertEquals(Color.GREEN, reloaded.getColor(key))
        assertEquals(record.written.metadata, reloaded.metaProperties.getProperty(record.metadataKey))
        assertTrue(Recovery.prepareRestore(reloaded, owner).isEmpty())
        val rearm = Recovery.prepareRestore(reloaded, owner, rearm = true).single()
        val rearmRecord = assertNotNull(rearm.recovery)
        assertEquals(OverrideWriteResult.APPLIED, rearm.apply())
        assertNull(reloaded.metaProperties.getProperty(record.metadataKey))
        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, rearmRecord))
        assertEquals(record.written.metadata, reloaded.metaProperties.getProperty(record.metadataKey))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, record))

        assertEquals(Color.GREEN, reloaded.getColor(key))
        assertEquals(record.before.metadata, reloaded.metaProperties.getProperty(record.metadataKey))
    }

    @Test
    fun preparedReturnSkipsTheUsersLaterWrite() {
        val owner = EditorSchemeOwner.Vcs
        val key = ColorKey.createColorKey("AYU_TEST_NEWER_VCS_COLOR")
        scheme.setColor(key, Color.BLUE)
        EditorSchemeOverrides.writeColor(scheme, owner, key, Color.CYAN)
        val prepared = Recovery.prepareRestore(scheme, owner).single()
        val recovery = assertNotNull(prepared.recovery)

        scheme.setColor(key, Color.GREEN)

        assertEquals(OverrideWriteResult.SKIPPED, prepared.apply())
        assertEquals(Color.GREEN, scheme.getColor(key))
        with(recovery) {
            assertEquals(before.metadata, scheme.metaProperties.getProperty(metadataKey))
        }
    }

    @Test
    fun preparedReturnPreservesExplicitInheritanceWithTheSameEffectiveValue() {
        val owner = EditorSchemeOwner.Syntax
        val key = DefaultLanguageHighlighterColors.KEYWORD
        val inherited = assertNotNull(scheme.getAttributes(key)).clone()
        scheme.setAttributes(key, inherited.clone().apply { foregroundColor = Color.BLUE })
        EditorSchemeOverrides.writeAttributes(scheme, owner, key, inherited)
        assertEquals(inherited, scheme.directlyDefinedAttributes[key.externalName])

        scheme.setAttributes(key, AbstractColorsScheme.INHERITED_ATTRS_MARKER)
        val prepared = Recovery.prepareRestore(scheme, owner).single()

        assertEquals(OverrideWriteResult.RELINQUISHED, prepared.apply())
        assertSame(AbstractColorsScheme.INHERITED_ATTRS_MARKER, scheme.directlyDefinedAttributes[key.externalName])
        assertEquals(inherited, scheme.getAttributes(key))
    }

    @Test
    fun preparedReturnKeepsAnAbsentLocalValueAbsent() {
        val owner = EditorSchemeOwner.Syntax
        val key = DefaultLanguageHighlighterColors.KEYWORD
        val inherited = assertNotNull(scheme.getAttributes(key)).clone()
        val owned = inherited.clone().apply { foregroundColor = Color.ORANGE }
        EditorSchemeOverrides.writeAttributes(scheme, owner, key, owned)

        scheme.setAttributes(key, inherited)
        val reloaded = saveAndReload()
        assertNull(reloaded.directlyDefinedAttributes[key.externalName])
        EditorSchemeOverrides.reset()
        val prepared = Recovery.prepareRestore(reloaded, owner).single()

        assertEquals(OverrideWriteResult.RELINQUISHED, prepared.apply())
        assertNull(reloaded.directlyDefinedAttributes[key.externalName])
        assertEquals(inherited, reloaded.getAttributes(key))
    }

    @Test
    fun recoveryPreservesAUserColorChangedAfterApply() {
        val key = ColorKey.createColorKey("AYU_TEST_RECOVERY_COLOR")
        scheme.setColor(key, Color.BLUE)
        val prepared = EditorSchemeOverrides.prepareColorOverride(scheme, EditorSchemeOwner.AlwaysOn, key, Color.ORANGE)
        val recovery = assertNotNull(prepared.recovery)
        assertEquals(OverrideWriteResult.APPLIED, prepared.apply())
        scheme.setColor(key, Color.GREEN)
        val reloaded = saveAndReload()
        val currentMetadata = reloaded.metaProperties.getProperty(recovery.metadataKey)
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.FOREIGN, Recovery.restore(reloaded, recovery))

        assertEquals(Color.GREEN, reloaded.getColor(key))
        assertEquals(currentMetadata, reloaded.metaProperties.getProperty(recovery.metadataKey))
    }

    @Test
    fun interruptedWriteRestoresMetadataForAnOmittedOriginal() {
        val original = prepareEditableCopy()
        val row = EditorColors.CARET_ROW_COLOR
        val color = assertNotNull(original.getColor(row))
        val record = interruptColorWrite(row)
        val stored = saveAndReload()
        assertFalse(stored.directlyDefinedColors.containsKey(row))
        assertEquals(record.written.metadata, stored.metaProperties.getProperty(record.metadataKey))
        EditorSchemeOverrides.reset()

        val reopened = readSavedScheme()
        val saved = Recovery.SavedScheme(stored, emptySet())
        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reopened, record, saved = saved))
        assertFalse(reopened.directlyDefinedColors.containsKey(row))
        assertFalse(saved.matches(reopened, record, record.before))
        stored.metaProperties.setProperty(record.metadataKey, "foreign")
        assertFailsWith<IllegalStateException> { Recovery.restore(reopened, record, saved = saved) }
        schemeManager.addScheme(reopened)
        val recovered = saveAndReload()
        assertEquals(color, recovered.getColor(row))
        assertFalse(recovered.directlyDefinedColors.containsKey(row))
        assertNull(recovered.metaProperties.getProperty(record.metadataKey))
    }

    @Test
    fun studioRetriesMetadataRollbackAfterDuplicateAndFailedSave() = verifyMetadataRollback(loseParent = false)

    @Test
    fun studioRejectsParentLossWhenRestoringOnlyMetadata() = verifyMetadataRollback(loseParent = true)

    private fun verifyMetadataRollback(loseParent: Boolean): Unit =
        runBlocking {
            val row = EditorColors.CARET_ROW_COLOR
            val transactionId = UUID.randomUUID().toString()
            val schemeId = UUID.randomUUID().toString()
            val domain = StudioEditorSchemeDomain.ACCENT
            val record =
                withContext(editorEdt) {
                    prepareEditableCopy()
                    scheme.metaProperties.setProperty(ACCENT_SCHEME_ID, schemeId)
                    interruptColorWrite(row)
                }
            val receipts =
                StudioEditorSchemeReceipts
                    .capture(domain, transactionId, schemeId, enroll = false, records = listOf(record))
                    .run { listOf(identity.copy(status = RestoreStatus.OWNED), fields.single().receipt) }
            val reopened =
                withContext(editorEdt) {
                    val stored = saveAndReload()
                    assertFalse(stored.directlyDefinedColors.containsKey(row))
                    schemeManager.addScheme(stored)
                    EditorSchemeOverrides.reset()
                    stored
                }
            val save = {
                saveApplicationSettings()
                if (loseParent) {
                    val file = savedSchemeFile()
                    val xml = JDOMUtil.load(file)
                    assertTrue(xml.removeAttribute("parent_scheme"))
                    file.writeText(JDOMUtil.writeElement(xml))
                }
            }
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                val editor = editorSchemes(reopened, io, save)
                val operation = StudioEditorSchemeOperation.reattach(domain, transactionId, receipts, editorEdt, editor)
                if (loseParent) {
                    val failure = assertFailsWith<IllegalStateException> { operation.restore(emptyList()) }
                    assertEquals("Could not confirm the saved ACCENT scheme", failure.message)
                    assertEquals(receipts, operation.receipts)
                } else {
                    val file = savedSchemeFile()
                    val duplicate = file.copyTo(file.resolveSibling("duplicate.${file.extension}"))
                    assertEquals(RestoreContinuation.PENDING, operation.restore(emptyList()))
                    assertEquals(receipts, operation.receipts)
                    assertEquals(record.written.metadata, reopened.metaProperties[record.metadataKey])
                    assertTrue(duplicate.delete())

                    val offline = editorSchemes(reopened, io, save = { error("Save interrupted") })
                    val interrupted =
                        StudioEditorSchemeOperation.reattach(domain, transactionId, receipts, editorEdt, offline)
                    val failure = assertFailsWith<IllegalStateException> { interrupted.restore(emptyList()) }
                    assertEquals("Save interrupted", failure.message)
                    assertEquals(receipts, interrupted.receipts)
                    assertNull(reopened.metaProperties[record.metadataKey])
                    assertEquals(record.written.metadata, readSavedScheme().metaProperties[record.metadataKey])

                    operation.restore(emptyList())
                    assertEquals(RestoreStatus.RESTORED, operation.receipts.last().status)
                    assertNull(readSavedScheme().metaProperties[record.metadataKey])
                }
            }
        }

    private fun interruptColorWrite(key: ColorKey): Recovery.Record {
        schemeManager.save()
        val prepared = EditorSchemeOverrides.prepareColorOverride(scheme, EditorSchemeOwner.AlwaysOn, key, Color.ORANGE)
        scheme.failOnColor = key
        assertFailsWith<IllegalStateException> { prepared.apply() }
        return assertNotNull(prepared.recovery)
    }

    @Test
    fun recoveryRestoresMetadataWhenApplyStopsBeforeSettingColor() {
        val key = ColorKey.createColorKey("AYU_TEST_RECOVERY_COLOR")
        scheme.setColor(key, Color.BLUE)
        val recovery = interruptColorWrite(key)
        val reloaded = saveAndReload()
        assertEquals(Color.BLUE, reloaded.getColor(key))
        assertEquals(recovery.written.metadata, reloaded.metaProperties.getProperty(recovery.metadataKey))
        EditorSchemeOverrides.reset()

        assertEquals(Recovery.Status.RESTORED, Recovery.restore(reloaded, recovery))

        schemeManager.addScheme(reloaded)
        val recovered = saveAndReload()
        assertEquals(Color.BLUE, recovered.getColor(key))
        assertNull(recovered.metaProperties.getProperty(recovery.metadataKey))
    }

    private class InterruptedColorScheme(
        parent: EditorColorsScheme,
    ) : EditorColorsSchemeImpl(parent) {
        var failOnColor: ColorKey? = null

        override fun setColor(
            key: ColorKey,
            color: Color?,
        ) {
            check(key != failOnColor) { "Interrupted before setting the color" }
            super.setColor(key, color)
        }
    }

    private fun saveAndReload(): EditorColorsSchemeImpl {
        schemeManager.save()
        return readSavedScheme()
    }

    private fun savedSchemeFile(): File =
        schemeManager.rootDirectory
            .listFiles()
            .orEmpty()
            .single()

    private fun readSavedScheme(): EditorColorsSchemeImpl =
        EditorColorsSchemeImpl(scheme.parentScheme).apply { readExternal(JDOMUtil.load(savedSchemeFile())) }
}
