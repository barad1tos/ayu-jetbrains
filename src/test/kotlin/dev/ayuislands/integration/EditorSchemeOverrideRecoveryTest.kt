package dev.ayuislands.integration

import com.intellij.configurationStore.SchemeExtensionProvider
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ex.ApplicationEx
import com.intellij.openapi.components.SettingsCategory
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.options.SchemeManager
import com.intellij.openapi.options.SchemeManagerFactory
import com.intellij.openapi.options.SchemeProcessor
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.ApplicationRule
import dev.ayuislands.accent.AccentEditorPalette
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.UiDefaultsOwnership
import dev.ayuislands.accent.accentUiPolicy
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.CommitResolution
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.session.OwnerAcceptance
import dev.ayuislands.studio.session.OwnerApply
import dev.ayuislands.studio.session.OwnerRollback
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioEditorSchemeDomain
import dev.ayuislands.studio.session.StudioEditorSchemeFiles
import dev.ayuislands.studio.session.StudioEditorSchemeOperation
import dev.ayuislands.studio.session.StudioEditorSchemeTargets
import dev.ayuislands.studio.session.StudioEditorSchemes
import dev.ayuislands.studio.session.StudioOwnerJournal
import dev.ayuislands.studio.session.StudioOwnerWork
import dev.ayuislands.studio.session.prepareAccentEditorPalette
import dev.ayuislands.studio.session.withAccent
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOverrides.Recovery
import dev.ayuislands.theme.EditorSchemeOverrides.SchemeEntry
import dev.ayuislands.theme.EditorSchemeOwner
import dev.ayuislands.theme.OverrideWriteResult
import kotlinx.coroutines.CoroutineDispatcher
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
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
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
                                .acquire(accentPlan(initial, next))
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

    private fun accentPlan(
        initial: StudioDocument,
        next: StudioDocument,
    ): AcceptancePlan.Commit =
        AcceptancePlan.Commit(
            target = StudioTarget.Global,
            document = next,
            route = StudioEffectRoute(owners = StudioList(listOf(EffectOwner.ACCENT))),
            limitations = StudioList(emptyList()),
            native = StudioList(emptyList()),
            lease = AcceptanceLease(initial.header.revision, targetGeneration = 1, capabilityRevision = 1),
            rotation = null,
            trigger = AcceptanceTrigger.USER_APPLY,
        )

    private fun accentLeases(
        editor: StudioEditorSchemes,
        process: StudioProcess,
    ): StudioApplyLeases =
        StudioApplyLeases(
            acquire = {
                object : StudioApplyLease {
                    override suspend fun qualifies() = true

                    override suspend fun capture(owner: EffectOwner) = null

                    override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

                    override suspend fun release(accepted: StudioDocument?) = Unit
                }
            },
            recover = { _, _ -> null },
        ).withAccent(
            editorEdt,
            { accentInput(Color.ORANGE) },
            UiDefaultsOwnership(),
            observeProcess = {
                check(!SwingUtilities.isEventDispatchThread())
                Result.success(process)
            },
            editorSchemes = editor,
        )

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
            val (first, second) = AccentEditorPalette.colorKeys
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
            val (key, laterKey) = AccentEditorPalette.colorKeys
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
        val record = assertNotNull(prepared.recovery)

        scheme.setColor(key, Color.GREEN)

        assertEquals(OverrideWriteResult.SKIPPED, prepared.apply())
        assertEquals(Color.GREEN, scheme.getColor(key))
        assertEquals(record.before.metadata, scheme.metaProperties.getProperty(record.metadataKey))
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
    fun recoveryRestoresMetadataWhenApplyStopsBeforeSettingColor() {
        val key = ColorKey.createColorKey("AYU_TEST_RECOVERY_COLOR")
        scheme.setColor(key, Color.BLUE)
        schemeManager.save()
        val prepared = EditorSchemeOverrides.prepareColorOverride(scheme, EditorSchemeOwner.AlwaysOn, key, Color.ORANGE)
        val recovery = assertNotNull(prepared.recovery)
        scheme.failOnColor = key
        assertFailsWith<IllegalStateException> { prepared.apply() }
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

    private fun readSavedScheme(): EditorColorsSchemeImpl {
        val saved =
            schemeManager.rootDirectory
                .listFiles()
                .orEmpty()
                .single()
        return EditorColorsSchemeImpl(scheme.parentScheme).apply { readExternal(JDOMUtil.load(saved)) }
    }
}
