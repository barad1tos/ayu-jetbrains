package dev.ayuislands.studio

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.options.Scheme
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.session.RestoreContinuation
import dev.ayuislands.studio.session.StudioIdeSchemeHost
import dev.ayuislands.studio.session.StudioNativeWrite
import dev.ayuislands.studio.session.StudioOwnerOperation
import dev.ayuislands.studio.session.StudioSchemeHost
import dev.ayuislands.studio.session.StudioSchemeSelection
import dev.ayuislands.theme.AyuEditorSchemeBinder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioSchemeSelectionTest {
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val originalProcess = StudioProcess(1, null)
    private val nextProcess = StudioProcess(2, null)
    private val writes =
        StudioNativeWrite { dispatcher, write ->
            withContext(dispatcher) { write() }
            true
        }

    @AfterTest
    fun closeDispatcher() = dispatcher.close()

    @Test
    fun `preparation retains the current scheme and Apply selects the registered editable copy`() =
        runBlocking {
            val platform = SchemeHost()
            val manager = mockk<EditorColorsManager>()
            mockkStatic(EditorColorsManager::class)
            try {
                every { EditorColorsManager.getInstance() } returns manager
                every { manager.activeVisibleScheme } answers { platform.active() }
                every { manager.getScheme(any()) } answers { platform.find(firstArg()) }
                every { EditorColorsManager::setGlobalScheme.invoke(manager, any()) } answers
                    { platform.select(firstArg()) }
                val host = StudioIdeSchemeHost()
                val operation = assertNotNull(capture(host))
                assertSame(platform.initial, host.active())
                assertEquals(RestoreStatus.PENDING, operation.receipts.single().status)

                assertTrue(operation.apply(writes))
                assertSame(platform.editable, host.active())
                assertEquals(RestoreStatus.OWNED, operation.receipts.single().status)

                assertEquals(RestoreContinuation.COMPLETE, operation.restore(emptyList()))
                assertSame(platform.initial, host.active())
                assertEquals(RestoreStatus.RESTORED, operation.receipts.single().status)
            } finally {
                unmockkStatic(EditorColorsManager::class)
            }
        }

    @Test
    fun `custom or matching schemes and disabled sync skip selection`() =
        runBlocking {
            val host = SchemeHost()
            assertNull(capture(host, enabled = false))
            host.select(host.personal)
            assertNull(capture(host))
            host.select(host.editable)
            assertNull(capture(host))
            assertSame(host.editable, host.active())
            host.select(host.initial)
            host.unregister(host.bundled)
            assertNull(capture(host))
            host.unregister(host.initial)
            assertNull(capture(host))
            host.clearActive()
            assertNull(capture(host))
        }

    @Test
    fun `an existing user scheme with an unrelated original is not selected as an editable copy`() =
        runBlocking {
            val host = SchemeHost()
            host.replaceEditable()
            assertNull(capture(host))
            assertSame(host.initial, host.active())
        }

    @Test
    fun `a variant with no editable copy selects the registered factory scheme`() =
        runBlocking {
            val host = SchemeHost().apply { unregister(editable) }
            val operation = assertNotNull(capture(host))
            assertTrue(operation.apply(writes))
            operation.accept()
            assertSame(host.bundled, host.active())
        }

    @Test
    fun `a manual selection of the requested scheme after capture is foreign ownership`() =
        runBlocking {
            val host = SchemeHost()
            val operation = assertNotNull(capture(host))
            host.select(host.editable)
            assertFailsWith<IllegalStateException> { operation.apply(writes) }
            assertEquals(RestoreContinuation.COMPLETE, operation.restore(emptyList()))
            assertSame(host.editable, host.active())
            assertEquals(RestoreStatus.FOREIGN, operation.receipts.single().status)
        }

    @Test
    fun `Apply fails when the requested scheme or its editable copy is replaced`() =
        runBlocking {
            val invalidate = listOf(SchemeHost::replaceEditable, { it.unregister(it.bundled) })
            for (change in invalidate) {
                val host = SchemeHost()
                val operation = assertNotNull(capture(host))
                change(host)
                assertFailsWith<IllegalStateException> { operation.apply(writes) }
                assertSame(host.initial, host.active())
            }
        }

    @Test
    fun `a declined write or rollback preserves the actual native selection`() =
        runBlocking {
            val host = SchemeHost()
            val declined = assertNotNull(capture(host))
            host.acceptsSelection = false
            assertFailsWith<IllegalStateException> { declined.apply(writes) }
            assertEquals(RestoreContinuation.COMPLETE, declined.restore(emptyList()))
            assertSame(host.initial, host.active())
            host.acceptsSelection = true
            val operation = assertNotNull(capture(host))
            assertTrue(operation.apply(writes))
            host.acceptsSelection = false
            assertEquals(RestoreContinuation.COMPLETE, operation.restore(emptyList()))
            assertEquals(RestoreStatus.UNAVAILABLE, operation.receipts.single().status)
            assertSame(host.editable, host.active())
            host.acceptsSelection = true
            assertEquals(RestoreContinuation.COMPLETE, operation.restore(emptyList()))
            assertEquals(RestoreContinuation.COMPLETE, operation.restore(emptyList()))
            assertEquals(RestoreStatus.RESTORED, operation.receipts.single().status)
            assertSame(host.initial, host.active())
        }

    @Test
    fun `rollback preserves a newer personal editor scheme`() =
        runBlocking {
            val host = SchemeHost()
            val operation = assertNotNull(capture(host))
            assertTrue(operation.apply(writes))
            host.select(host.personal)

            assertEquals(RestoreContinuation.COMPLETE, operation.restore(emptyList()))
            assertSame(host.personal, host.active())
            assertEquals(RestoreStatus.FOREIGN, operation.receipts.single().status)
        }

    @Test
    fun `a previous process can restore its journaled selection by registered name`() =
        runBlocking {
            val host = SchemeHost()
            val operation = assertNotNull(capture(host))
            assertTrue(operation.apply(writes))
            val receipt = operation.receipts.single()
            val restarted = SchemeHost().apply { select(editable) }
            val selection = StudioSchemeSelection(dispatcher, restarted)

            assertNull(selection.reattach("scheme-apply", receipt, originalProcess))
            val recovered =
                assertNotNull(
                    selection.reattach("scheme-apply", receipt, nextProcess),
                )
            assertEquals(RestoreContinuation.COMPLETE, recovered.restore(emptyList()))
            assertSame(restarted.initial, restarted.active())
            val restored = recovered.receipts.single()
            assertEquals(RestoreStatus.RESTORED, restored.status)
            val settled =
                assertNotNull(
                    selection.reattach("scheme-apply", restored, nextProcess),
                )
            settled.accept()
            assertEquals(RestoreContinuation.COMPLETE, settled.restore(emptyList()))
        }

    @Test
    fun `cold rollback keeps a later scheme choice and defers an unavailable baseline`() =
        runBlocking {
            val operation = assertNotNull(capture(SchemeHost()))
            assertTrue(operation.apply(writes))
            val receipt = operation.receipts.single()
            val restarted = SchemeHost().apply { select(editable) }
            restarted.unregister(restarted.initial)
            val recovered =
                assertNotNull(
                    StudioSchemeSelection(dispatcher, restarted).reattach("scheme-apply", receipt, nextProcess),
                )
            assertEquals(RestoreContinuation.COMPLETE, recovered.restore(emptyList()))
            assertEquals(RestoreStatus.UNAVAILABLE, recovered.receipts.single().status)
            restarted.select(restarted.personal)
            assertEquals(RestoreContinuation.COMPLETE, recovered.restore(emptyList()))
            assertEquals(RestoreStatus.FOREIGN, recovered.receipts.single().status)
            assertSame(restarted.personal, restarted.active())
        }

    private suspend fun capture(
        host: StudioSchemeHost,
        enabled: Boolean = true,
    ): StudioOwnerOperation? =
        StudioSchemeSelection(dispatcher, host).capture("scheme-apply", originalProcess, AyuVariant.LIGHT, enabled)

    private class SchemeHost : StudioSchemeHost {
        val initial: EditorColorsScheme = scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE))
        val personal: EditorColorsScheme = scheme("My editor colors")
        val bundled = scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.LIGHT))
        val editable: EditorColorsScheme = scheme(Scheme.EDITABLE_COPY_PREFIX + bundled.name, bundled)
        private val registered = listOf(initial, personal, bundled, editable).associateBy { it.name }.toMutableMap()
        private var active: EditorColorsScheme? = initial
        var acceptsSelection = true

        override fun active(): EditorColorsScheme? = active

        override fun find(name: String): EditorColorsScheme? = registered[name]

        override fun select(scheme: EditorColorsScheme) {
            if (!acceptsSelection) return
            active = if (scheme === bundled) registered[editable.name] ?: scheme else scheme
        }

        fun clearActive() {
            active = null
        }

        fun unregister(scheme: EditorColorsScheme) {
            registered.remove(scheme.name)
        }

        fun replaceEditable() {
            registered[editable.name] = scheme(editable.name)
        }

        private fun scheme(
            name: String,
            original: AbstractColorsScheme? = null,
        ): AbstractColorsScheme =
            mockk<AbstractColorsScheme>().also { scheme ->
                every { scheme.name } returns name
                every { scheme.original } returns original
            }
    }
}
