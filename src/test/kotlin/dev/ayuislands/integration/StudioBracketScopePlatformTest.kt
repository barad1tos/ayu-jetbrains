package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.elements.BracketScopeRenderer
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioElementEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.Submission
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.createTempDirectory
import kotlin.test.assertContentEquals
import kotlin.test.assertIs

class StudioBracketScopePlatformTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testCaretUsesAcceptedBracketScopeWhenLegacyPreferenceIsOff(): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-bracket-scope")
            mockkObject(AyuLaf)
            try {
                every { AyuLaf.currentThemeName(any()) } returns "Ayu Mirage"
                val oldScheme =
                    withContext(Dispatchers.EDT) {
                        val manager = EditorColorsManager.getInstance()
                        val previous = manager.globalScheme
                        val fixtureScheme = EditorColorsSchemeImpl(previous).apply { name = "Ayu Islands Mirage" }
                        EditorColorsManager::setGlobalScheme.invoke(manager, fixtureScheme)
                        assertEquals(fixtureScheme.name, manager.globalScheme.name)
                        previous
                    }
                try {
                    Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                        val legacyBytes =
                            """
                            <application><component name="AyuIslandsSettings">
                              <option name="bracketScopeEnabled" value="false" />
                              <option name="lastConfirmedEntitlement" value="LICENSED" />
                            </component></application>
                            """.trimIndent().encodeToByteArray()
                        val legacyFile =
                            withContext(io) {
                                val options = Files.createDirectory(config.resolve("options"))
                                Files.write(options.resolve("ayuIslands.xml"), legacyBytes)
                            }
                        val accept = AtomicBoolean(true)
                        val platform =
                            createStudioPlatformApplication(
                                StudioPlatformStorage(io, config),
                                observeEntitlement = { LicenseEntitlement.LICENSED },
                                applyLeases = publicationLease(accept),
                            )
                        try {
                            val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                            withContext(Dispatchers.EDT) {
                                myFixture.configureByText("brackets.json", "{\n  \"item\": {\n    \"value\": 1\n  }\n}")
                            }
                            moveCaretToBracket()
                            verifyGutter(visible = false)
                            assertIs<ApplySettlement.Accepted>(setScope(ready, enabled = true).settlement)
                            verifyGutter(visible = true)
                            verifySchemeSwitch(oldScheme)
                            accept.set(false)
                            assertIs<ApplySettlement.NotAccepted>(setScope(ready, enabled = false).settlement)
                            verifyGutter(visible = true)
                            accept.set(true)
                            assertIs<ApplySettlement.Accepted>(setScope(ready, enabled = false).settlement)
                            verifyGutter(visible = false)
                            assertIs<ApplySettlement.Accepted>(setScope(ready, enabled = true).settlement)
                            verifyGutter(visible = true)
                            verifyAccentChange(ready)
                            assertContentEquals(legacyBytes, withContext(io) { Files.readAllBytes(legacyFile) })
                        } finally {
                            platform.close()
                        }
                        verifyGutter(visible = false)
                    }
                } finally {
                    withContext(Dispatchers.EDT) {
                        uiDefaultsOwner.restore(AccentUiKeys.managed)
                        EditorColorsManager::setGlobalScheme.invoke(EditorColorsManager.getInstance(), oldScheme)
                    }
                }
            } finally {
                unmockkObject(AyuLaf)
                config.toFile().deleteRecursively()
            }
        }

    private fun publicationLease(accept: AtomicBoolean): StudioApplyLeases =
        StudioApplyLeases(
            acquire = {
                object : StudioApplyLease {
                    override suspend fun qualifies(): Boolean = true

                    override fun qualifiesPublication(): Boolean = accept.get()

                    override suspend fun capture(owner: EffectOwner): Nothing? = null

                    override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

                    override suspend fun release(accepted: StudioDocument?) = Unit
                }
            },
            recover = { _, _ -> null },
        )

    private suspend fun moveCaretToBracket() {
        withContext(Dispatchers.EDT) {
            val editor = myFixture.editor
            val brace = editor.document.text.lastIndexOf('{')
            editor.caretModel.moveToOffset(brace - 1)
            editor.caretModel.moveToOffset(brace)
        }
    }

    private suspend fun verifyGutter(visible: Boolean) {
        withContext(Dispatchers.EDT) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertEquals(visible, gutterRenderer() != null)
        }
    }

    private suspend fun verifySchemeSwitch(foreign: EditorColorsScheme) {
        val ayu =
            withContext(Dispatchers.EDT) {
                val manager = EditorColorsManager.getInstance()
                manager.globalScheme.also {
                    EditorColorsManager::setGlobalScheme.invoke(manager, foreign)
                    PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                    assertNull(gutterRenderer())
                }
            }
        moveCaretToBracket()
        verifyGutter(visible = false)
        withContext(Dispatchers.EDT) {
            EditorColorsManager::setGlobalScheme.invoke(EditorColorsManager.getInstance(), ayu)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertNotNull(gutterRenderer())
        }
    }

    private suspend fun verifyAccentChange(ready: StudioApplicationState.Ready) {
        val previous = withContext(Dispatchers.EDT) { checkNotNull(gutterRenderer()) }
        val accent = AccentHex.unsafeOf("#80CBC4")
        val applied = applyDraft(ready) { draft -> StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, accent) }
        assertIs<ApplySettlement.Accepted>(applied.settlement)
        withContext(Dispatchers.EDT) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertNotSame(previous, checkNotNull(gutterRenderer()))
        }
    }

    private fun gutterRenderer(): BracketScopeRenderer? {
        val markup = myFixture.editor.markupModel
        return markup.allHighlighters.firstNotNullOfOrNull { it.lineMarkerRenderer as? BracketScopeRenderer }
    }

    private suspend fun setScope(
        ready: StudioApplicationState.Ready,
        enabled: Boolean,
    ): ApplyExecution = applyDraft(ready) { draft -> StudioElementEditing.showBracketScope(draft, enabled) }

    private suspend fun applyDraft(
        ready: StudioApplicationState.Ready,
        edit: (DraftRecord) -> DraftRecord,
    ): ApplyExecution {
        val target = StudioTarget.Global
        val document = checkNotNull(ready.document)
        val session =
            document.sessions.singleOrNull { it.target == target }
                ?: checkNotNull(StudioSessionRecords.current(document, target, "brackets", DraftId("scope")))
        val draft = edit(session.work.drafts.single())
        val request =
            session.copy(
                generation = session.generation + 1,
                work = session.work.copy(drafts = StudioList(listOf(draft))),
            )
        val submitted = ready.coordinator.submit(ApplyRequest(request, targetGeneration = 0), UUID.randomUUID())
        return assertIs<Submission.Admitted<ApplyExecution>>(submitted, submitted.toString()).result
    }
}
