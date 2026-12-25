package dev.ayuislands.projectview

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.registry.RegistryValue
import io.mockk.every
import io.mockk.mockk
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RootPathLeaseTest {
    private val dormant = RootPathMetadata(active = false, shown = false, changed = false)
    private val active = RootPathMetadata(active = true, shown = true, changed = false)

    @Test
    fun `the final project releases the shared Registry baseline`() =
        onEdt {
            val registry = ExactRegistry()
            val first = project()
            val second = project()
            val lease = RootPathLease()

            assertEquals(active, accept(lease, registry, setOf(first, second), hide = true))
            assertEquals(active, accept(lease, registry, setOf(first), hide = false, active))
            assertEquals(RegistryReading("false", true), registry.current)
            assertEquals(dormant, accept(lease, registry, setOf(second), hide = false, active))
            assertEquals(RegistryReading("true", false), registry.current)
        }

    @Test
    fun `a cold release reads the accepted baseline from Studio`() =
        onEdt {
            val registry = ExactRegistry()
            val selected = setOf(project())
            val accepted = accept(RootPathLease(), registry, selected, hide = true)
            assertEquals(RegistryReading("false", true), registry.current)

            val reopened = RootPathLease()
            assertEquals(dormant, accept(reopened, registry, selected, hide = false, accepted))
            assertEquals(RegistryReading("true", false), registry.current)
        }

    @Test
    fun `an interrupted release restores the Registry before an accepted retry`() =
        onEdt {
            val registry = ExactRegistry()
            val selected = setOf(project(), project())
            val lease = RootPathLease()
            val accepted = accept(lease, registry, selected, hide = true)
            val releasing = assertNotNull(lease.prepare(selected, false, registry.key, accepted))
            registry.failAfterWrite = true

            assertFailsWith<IllegalStateException> { releasing.apply() }
            assertTrue(releasing.hasPending)
            assertEquals(RegistryReading("true", false), registry.current)
            releasing.restore()
            assertFalse(releasing.hasPending)
            assertEquals(RegistryReading("false", true), registry.current)

            assertEquals(dormant, accept(lease, registry, selected, hide = false, accepted))
            assertEquals(RegistryReading("true", false), registry.current)
        }

    @Test
    fun `a failed rollback retains the lease until an exact retry`() =
        onEdt {
            val registry = ExactRegistry()
            val original = RegistryReading("TRUE", true)
            registry.current = original
            val selected = setOf(project())
            val lease = RootPathLease()
            val checkpoint = assertNotNull(lease.prepare(selected, true, registry.key, dormant))

            assertTrue(checkpoint.apply())
            registry.failAfterWrite = true
            assertFailsWith<IllegalStateException> { checkpoint.restore() }
            assertTrue(checkpoint.hasPending)
            assertFailsWith<IllegalStateException> { lease.prepare(selected, true, registry.key, dormant) }

            checkpoint.restore()
            assertFalse(checkpoint.hasPending)
            assertEquals(original, registry.current)
            assertEquals(dormant, assertNotNull(lease.prepare(selected, true, registry.key, dormant)).beforeMetadata)
        }

    @Test
    fun `cancelling before Apply preserves the Registry and its baseline`() =
        onEdt {
            val registry = ExactRegistry()
            val selected = setOf(project())
            val lease = RootPathLease()
            assertNull(lease.prepare(emptySet(), true, registry.key, dormant))
            assertNull(lease.prepare(selected, false, registry.key, dormant))
            val prepared = assertNotNull(lease.prepare(selected, true, registry.key, dormant))

            prepared.restore()
            assertFalse(prepared.hasPending)
            assertEquals(RegistryReading("true", false), registry.current)
            assertEquals(dormant, assertNotNull(lease.prepare(selected, true, registry.key, dormant)).beforeMetadata)
        }

    @Test
    fun `a stale capture and newer manual Registry value survive Apply`() =
        onEdt {
            val registry = ExactRegistry()
            val selected = setOf(project())
            val lease = RootPathLease()
            val stale = assertNotNull(lease.prepare(selected, true, registry.key, dormant))
            registry.current = RegistryReading("TRUE", true)
            assertFalse(stale.apply())
            stale.restore()
            assertEquals(RegistryReading("TRUE", true), registry.current)

            val applied = assertNotNull(lease.prepare(selected, true, registry.key, dormant))
            assertTrue(applied.apply())
            val manual = RegistryReading("FALSE", true)
            registry.current = manual
            assertFailsWith<IllegalStateException> { applied.confirmedMetadata() }
            applied.restore()
            assertEquals(manual, registry.current)
        }

    private fun accept(
        lease: RootPathLease,
        registry: ExactRegistry,
        projects: Set<Project>,
        hide: Boolean,
        baseline: RootPathMetadata = dormant,
    ): RootPathMetadata {
        val checkpoint = assertNotNull(lease.prepare(projects, hide, registry.key, baseline))
        assertTrue(checkpoint.apply())
        val confirmed = checkpoint.confirmedMetadata()
        checkpoint.commit()
        checkpoint.releaseResources()
        return confirmed
    }

    private fun project(): Project = mockk { every { isDisposed } returns false }

    private fun onEdt(block: () -> Unit) = SwingUtilities.invokeAndWait(block)

    private data class RegistryReading(
        val raw: String,
        val changed: Boolean,
    )

    private class ExactRegistry {
        var current = RegistryReading("true", false)
        var failAfterWrite = false
        val key =
            mockk<RegistryValue> {
                every { asBoolean() } answers { current.raw.toBoolean() }
                every { asString() } answers { current.raw }
                every { isChangedFromDefault() } answers { current.changed }
                every { setValue(any<Boolean>()) } answers { write(firstArg<Boolean>().toString()) }
                every { setValue(any<String>()) } answers { write(firstArg()) }
                every { resetToDefault() } answers { write("true") }
            }

        private fun write(raw: String) {
            current = RegistryReading(raw, raw != "true")
            if (failAfterWrite) {
                failAfterWrite = false
                error("Registry setter failed after recording the new value")
            }
        }
    }
}
