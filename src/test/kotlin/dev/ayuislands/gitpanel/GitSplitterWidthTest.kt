package dev.ayuislands.gitpanel

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.ui.Splitter
import com.intellij.ui.JBSplitter
import com.intellij.ui.OnePixelSplitter
import io.mockk.every
import io.mockk.mockk
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitSplitterWidthTest {
    @Test
    fun `two projects keep independent widths and roll back one shared property`() =
        onEdt {
            val original = "0.6200"
            val storage = PropertyFixture(original)
            val first = NativeFixture(0.51f)
            val second = NativeFixture(0.62f)
            val one = first.prepare(0.72f)
            val two = second.prepare(0.78f)
            val property = GitSplitterWidth.properties(listOf(one, two), storage.platform).single()

            assertTrue(one.apply())
            assertTrue(two.apply())
            assertEquals(original, storage.raw)
            assertTrue(property.apply())
            assertEquals("0.78", storage.raw)
            assertEquals(0.72f, first.splitter.proportion)
            assertEquals(0.78f, second.splitter.proportion)

            property.restore()
            two.restore()
            one.restore()
            assertEquals(original, storage.raw)
            assertEquals(0.51f, first.splitter.proportion)
            assertEquals(0.62f, second.splitter.proportion)
            assertEquals(KEY, first.splitter.splitterProportionKey)
            assertEquals(KEY, second.splitter.splitterProportionKey)
            assertTrue(first.retained.isEmpty() && second.retained.isEmpty())
        }

    @Test
    fun `rollback removes a property that was absent before Apply`() =
        onEdt {
            val storage = PropertyFixture(null)
            val pane = NativeFixture(0.7f)
            val geometry = pane.prepare(0.76f)
            val property = GitSplitterWidth.properties(listOf(geometry), storage.platform).single()

            assertTrue(geometry.apply())
            assertTrue(property.apply())
            property.restore()
            geometry.restore()

            assertEquals(null, storage.raw)
            assertEquals(0.7f, pane.splitter.proportion)
        }

    @Test
    fun `manual divider motion invalidates ownership even after returning to planned width`() =
        onEdt {
            val storage = PropertyFixture("0.70")
            val pane = NativeFixture(0.7f)
            val geometry = pane.prepare(0.76f)
            val property = GitSplitterWidth.properties(listOf(geometry), storage.platform).single()
            assertTrue(geometry.apply())
            assertTrue(property.apply())

            // Simulate the public splitter callback and the persistence it subsequently performs.
            pane.move(0.83f)
            storage.raw = "0.83"
            pane.move(0.76f)
            storage.raw = "0.76"
            property.restore()
            geometry.restore()

            assertEquals("0.76", storage.raw)
            assertEquals(0.76f, pane.splitter.proportion)
            assertTrue(pane.retained.isEmpty())
        }

    @Test
    fun `immediate stale property refuses to write and leaves the foreign value`() =
        onEdt {
            val storage = PropertyFixture("0.7")
            val pane = NativeFixture(0.7f)
            val geometry = pane.prepare(0.79f)
            val property = GitSplitterWidth.properties(listOf(geometry), storage.platform).single()
            assertTrue(geometry.apply())
            storage.raw = "0.81"

            assertFalse(property.apply())
            property.restore()
            geometry.restore()

            assertEquals("0.81", storage.raw)
            assertEquals(0.7f, pane.splitter.proportion)
        }

    @Test
    fun `accept keeps both new values and releases the divider for the next Apply`() =
        onEdt {
            val storage = PropertyFixture("0.7")
            val pane = NativeFixture(0.7f)
            val geometry = pane.prepare(0.79f)
            val property = GitSplitterWidth.properties(listOf(geometry), storage.platform).single()

            assertTrue(geometry.apply())
            assertTrue(property.apply())
            assertNull(GitSplitterWidth.prepare(pane.splitter, 0.83f, { true }, { pane.splitter }, pane.retained))
            geometry.commit()
            property.commit()

            assertEquals(GitSplitterWidth.Phase.ACCEPTED, geometry.phase)
            assertEquals(GitSplitterWidth.Phase.ACCEPTED, property.phase)
            assertEquals(0.79f, pane.splitter.proportion)
            assertEquals("0.79", storage.raw)
            assertTrue(pane.splitter in pane.retained)
            geometry.releaseResources()
            assertTrue(pane.retained.isEmpty())
            assertEquals(0.79f, pane.prepare(0.83f).before)
        }

    @Test
    fun `unbound dividers roll back without an application property`() =
        onEdt {
            val before = 0.63f
            val emptyBinding = JBSplitter(false, before).apply { splitterProportionKey = "" }
            val splitters = listOf(Splitter(false, before), emptyBinding)
            for (splitter in splitters) {
                mount(splitter)
                val prepared = GitSplitterWidth.prepare(splitter, 0.78f, { true }, { splitter }, mutableSetOf())
                val geometry = assertNotNull(prepared)
                val storage = PropertyFixture("0.7500")
                assertTrue(GitSplitterWidth.properties(listOf(geometry), storage.platform).isEmpty())
                assertTrue(geometry.apply())
                assertEquals(0.78f, splitter.proportion)
                geometry.restore()
                assertEquals(before, splitter.proportion)
                assertEquals("0.7500", storage.raw)
            }
        }

    @Test
    fun `matching saved proportion needs only a divider checkpoint`() =
        onEdt {
            val pane = NativeFixture(0.62f)
            val storage = PropertyFixture("0.79")
            val geometry = pane.prepare(0.79f)
            assertTrue(GitSplitterWidth.properties(listOf(geometry), storage.platform).isEmpty())
            assertTrue(geometry.apply())
            geometry.restore()
            assertEquals(0.62f, pane.splitter.proportion)
            assertEquals("0.79", storage.raw)
        }

    @Test
    fun `failed property readback leaves the observed raw value intact`() =
        onEdt {
            val before = "0.7000"
            for (observed in listOf(before, "0.83")) {
                val storage = PropertyFixture(before)
                every { storage.platform.setValue(KEY, "0.79") } answers { storage.raw = observed }
                val pane = NativeFixture(0.7f)
                val geometry = pane.prepare(0.79f)
                val property = GitSplitterWidth.properties(listOf(geometry), storage.platform).single()

                assertTrue(geometry.apply())
                assertFalse(property.apply())
                property.restore()
                geometry.restore()

                assertEquals(observed, storage.raw)
                assertEquals(0.7f, pane.splitter.proportion)
            }
        }

    @Test
    fun `cancelled and disqualified preparation leaves the live divider alone`() =
        onEdt {
            val pane = NativeFixture(0.7f)
            val cancelled = pane.prepare(0.79f)
            cancelled.restore()
            assertEquals(GitSplitterWidth.Phase.RESTORED, cancelled.phase)

            var licensed = true
            val prepared =
                GitSplitterWidth.prepare(pane.splitter, 0.79f, { licensed }, { pane.splitter }, pane.retained)
            licensed = false
            assertFalse(assertNotNull(prepared).apply())
            assertEquals(0.7f, pane.splitter.proportion)
            assertTrue(pane.retained.isEmpty())
        }

    @Test
    fun `only mounted unchanged native targets can be prepared`() =
        onEdt {
            val pane = NativeFixture(0.6f)
            val splitter = pane.splitter
            assertNull(GitSplitterWidth.prepare(splitter, 0.77f, { true }, { null }, pane.retained))
            assertNull(GitSplitterWidth.prepare(splitter, 0.6f, { true }, { splitter }, pane.retained))

            val excluded = listOf(Splitter(true, 0.6f), object : Splitter(false, 0.6f) {}, splitter)
            excluded.forEach(::mount)
            splitter.splitterProportionKey = "foreign.splitter.proportion"
            for (target in excluded) {
                assertNull(GitSplitterWidth.prepare(target, 0.77f, { true }, { target }, mutableSetOf()))
            }

            splitter.splitterProportionKey = KEY
            splitter.secondComponent = null
            assertNull(GitSplitterWidth.prepare(splitter, 0.77f, { true }, { splitter }, pane.retained))
            mount(splitter)
            splitter.setSize(0, 0)
            assertNull(GitSplitterWidth.prepare(splitter, 0.77f, { true }, { splitter }, pane.retained))
        }

    private fun mount(splitter: Splitter) {
        splitter.firstComponent = JPanel()
        splitter.secondComponent = JPanel()
        splitter.setSize(1000, 400)
    }

    private class NativeFixture(
        initial: Float,
    ) {
        val splitter =
            OnePixelSplitter(false, initial).apply {
                setSize(1000, 400)
                firstComponent = JPanel()
                secondComponent = JPanel()
                splitterProportionKey = KEY
            }
        val retained = mutableSetOf<Splitter>()
        private val root = JPanel().apply { add(splitter) }

        fun prepare(planned: Float): GitSplitterWidth.Geometry =
            assertNotNull(GitSplitterWidth.prepare(splitter, planned, { true }, { root }, retained))

        fun move(proportion: Float) {
            splitter.splitterProportionKey = null
            try {
                splitter.proportion = proportion
            } finally {
                splitter.splitterProportionKey = KEY
            }
        }
    }

    private class PropertyFixture(
        initial: String?,
    ) {
        var raw = initial
        val platform = mockk<PropertiesComponent>()

        init {
            every { platform.getValue(KEY) } answers { raw }
            every { platform.setValue(KEY, any<String>()) } answers { raw = secondArg() }
            every { platform.unsetValue(KEY) } answers { raw = null }
        }
    }

    private fun onEdt(test: () -> Unit) {
        SwingUtilities.invokeAndWait(test)
    }

    companion object {
        private const val KEY = "vcs.log.changes.splitter.proportion"
    }
}
