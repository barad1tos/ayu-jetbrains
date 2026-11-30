package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.FontPreferences
import com.intellij.openapi.editor.colors.ModifiableFontPreferences
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.ApplicationRule
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontFamily
import dev.ayuislands.font.FontFieldChange
import dev.ayuislands.font.FontFieldCheckpoint
import dev.ayuislands.font.FontFieldRollback
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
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
import dev.ayuislands.studio.session.StudioFontFieldOperation
import dev.ayuislands.studio.session.StudioFontFieldReceipts
import dev.ayuislands.studio.session.StudioFontFieldTarget
import dev.ayuislands.studio.session.StudioFontRecovery
import dev.ayuislands.studio.session.StudioOwnerJournal
import dev.ayuislands.studio.session.StudioOwnerWork
import dev.ayuislands.studio.session.observeStudioProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FontFieldWritesTest {
    @get:Rule
    val application = ApplicationRule()

    @get:Rule
    val directory = TemporaryFolder()

    private val fontEdt = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()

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

    private suspend fun withColdFontJournal(
        scheme: EditorColorsScheme,
        process: StudioProcess,
        verify: suspend (StudioAppearanceStore, StudioOwnerJournal, StudioOwnerWork) -> Unit,
    ) {
        StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
            val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
            val work =
                StudioOwnerWork(pending) { _, receipts ->
                    StudioFontRecovery.reattach(OPERATION_ID, receipts, process, fontEdt) {
                        FontSchemeCensus(arrayOf(scheme))
                    }
                }
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                verify(store, StudioOwnerJournal(store, io), work)
            }
        }
    }

    private suspend fun withFontJournal(
        check: suspend (StudioAppearanceStore, StudioOwnerJournal, StudioOwnerWork) -> Unit,
    ) {
        val initial = catalogTestDocument()
        val nextHeader = initial.header.copy(revision = 1, transactionId = OPERATION_ID.toString())
        val candidate = initial.copy(header = nextHeader)
        StudioAppearanceStore(openStudioFiles(directory.root.toPath())).use { store ->
            assertEquals(StoreLoad.Empty, store.load())
            assertEquals(JournalResult.Acknowledged, store.preserveSource(initial.header.migration))
            val first = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
            val initialized = assertIs<PrepareResult.Prepared>(store.prepare(-1, initial, first))
            assertIs<CommitResult.Committed>(store.commit(initialized.token, initial.runtime))
            assertEquals(JournalResult.Acknowledged, store.finishAccepted(initialized.token))
            val applying = RecoveryPlan(StudioTarget.Global, StudioList(listOf(EffectOwner.FONT)))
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

    private suspend fun studioScheme(): FailingFontScheme =
        withContext(Dispatchers.EDT) {
            failingScheme().apply { metaProperties.setProperty(FONT_OWNERSHIP_ID_KEY, SCHEME_ID.toString()) }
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

    private class FailingFontScheme(
        parent: EditorColorsScheme,
    ) : EditorColorsSchemeImpl(parent) {
        var failAfterCopy = false
        var copies = 0
            private set

        override fun setFontPreferences(preferences: FontPreferences) {
            super.setFontPreferences(preferences)
            copies++
            if (failAfterCopy) {
                failAfterCopy = false
                error("Font setter lost its acknowledgement")
            }
        }
    }

    private companion object {
        val OPERATION_ID: UUID = UUID.fromString("798ec0a4-a367-4c99-a0c5-8e2d96c6cbd1")
        val SCHEME_ID: UUID = UUID.fromString("78a26648-7705-432b-8196-f572e6f3d792")
    }
}
