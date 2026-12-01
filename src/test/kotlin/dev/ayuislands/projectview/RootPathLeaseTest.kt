package dev.ayuislands.projectview

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.registry.RegistryValue
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RootPathLeaseTest {
    private lateinit var state: AyuIslandsState

    @BeforeTest
    fun setUp() {
        state = AyuIslandsState()
        val settings = mockk<AyuIslandsSettings>()
        every { settings.state } returns state
        mockkObject(AyuIslandsSettings.Companion)
        every { AyuIslandsSettings.getInstance() } returns settings
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `last project restores the shared registry baseline`() {
        var currentValue = true
        val registryValue =
            registryValue(
                read = { currentValue },
                write = { currentValue = it },
            )
        val firstProject = mockk<Project>()
        val secondProject = mockk<Project>()
        val lease = RootPathLease()

        lease.acquire(firstProject, registryValue)
        lease.acquire(secondProject, registryValue)
        lease.release(firstProject, registryValue)

        assertEquals(false, currentValue)
        verify(exactly = 0) { registryValue.resetToDefault() }

        lease.release(secondProject, registryValue)

        assertEquals(true, currentValue)
        verify(exactly = 1) { registryValue.resetToDefault() }
    }

    @Test
    fun `manual registry drift is preserved until all projects release ownership`() {
        var currentValue = true
        val registryValue =
            registryValue(
                read = { currentValue },
                write = { currentValue = it },
            )
        val firstProject = mockk<Project>()
        val secondProject = mockk<Project>()
        val lease = RootPathLease()

        lease.acquire(firstProject, registryValue)
        currentValue = true
        lease.acquire(secondProject, registryValue)
        lease.release(firstProject, registryValue)
        lease.release(secondProject, registryValue)

        assertEquals(true, currentValue)
        verify(exactly = 0) { registryValue.resetToDefault() }
    }

    @Test
    fun `failed last project restore retains ownership for retry`() {
        var currentValue = true
        var resetAttempts = 0
        val registryValue =
            registryValue(
                read = { currentValue },
                write = { currentValue = it },
            )
        every { registryValue.resetToDefault() } answers {
            resetAttempts += 1
            if (resetAttempts == 1) error("registry restore failed")
            currentValue = true
        }
        val project = mockk<Project>()
        val lease = RootPathLease()

        lease.acquire(project, registryValue)
        assertFailsWith<IllegalStateException> {
            lease.release(project, registryValue)
        }
        assertEquals(false, currentValue)

        lease.release(project, registryValue)

        assertEquals(true, currentValue)
        assertEquals(2, resetAttempts)
    }

    @Test
    fun `restart restores the durable registry baseline`() {
        var currentValue = true
        val registryValue =
            registryValue(
                read = { currentValue },
                write = { currentValue = it },
                wasChanged = true,
            )
        val firstProject = mockk<Project>()
        val reopenedProject = mockk<Project>()

        RootPathLease().acquire(firstProject, registryValue)
        assertEquals(false, currentValue)

        val reopenedLease = RootPathLease()
        reopenedLease.acquire(reopenedProject, registryValue)
        reopenedLease.release(reopenedProject, registryValue)

        assertEquals(true, currentValue)
    }

    @Test
    fun `cold release restores the durable registry baseline`() {
        state.hasRootPathLease = true
        state.wasRootPathShown = true
        state.wasRootPathChanged = true
        var currentValue = false
        val registryValue =
            registryValue(
                read = { currentValue },
                write = { currentValue = it },
                wasChanged = true,
            )

        RootPathLease().release(mockk(), registryValue)

        assertEquals(true, currentValue)
        assertEquals(false, state.hasRootPathLease)
    }

    @Test
    fun `cold release preserves manual registry drift`() {
        state.hasRootPathLease = true
        state.wasRootPathShown = false
        state.wasRootPathChanged = true
        var currentValue = true
        val registryValue =
            registryValue(
                read = { currentValue },
                write = { currentValue = it },
                wasChanged = true,
            )

        RootPathLease().release(mockk(), registryValue)

        assertEquals(true, currentValue)
        assertEquals(false, state.hasRootPathLease)
    }

    @Test
    fun `a failed two-project Apply restores Registry and the prior shared lease`() =
        onEdt {
            val registry = ExactRegistry()
            val first = mockk<Project>()
            val second = mockk<Project>()
            val lease = RootPathLease()
            lease.acquire(first, registry.key)
            lease.acquire(second, registry.key)
            assertEquals(RegistryReading("false", true), registry.current)
            assertEquals(Triple(true, true, false), metadata())

            val checkpoint = assertNotNull(lease.prepare(setOf(first, second), false, registry.key))
            assertEquals(RegistryReading("false", true), registry.current)
            assertEquals(Triple(true, true, false), metadata())
            registry.failAfterWrite = true
            assertFailsWith<IllegalStateException> { checkpoint.apply() }
            assertEquals(RegistryReading("true", false), registry.current)
            assertTrue(checkpoint.hasPending)

            checkpoint.restore()
            assertFalse(checkpoint.hasPending)
            assertEquals(RegistryReading("false", true), registry.current)
            assertEquals(Triple(true, true, false), metadata())
            lease.release(first, registry.key)
            assertEquals(RegistryReading("false", true), registry.current)
            lease.release(second, registry.key)
            assertEquals(RegistryReading("true", false), registry.current)
        }

    @Test
    fun `a failed rollback keeps the lease until retry confirms restoration`() =
        onEdt {
            state.wasRootPathChanged = true
            val registry = ExactRegistry()
            val original = RegistryReading("TRUE", true)
            registry.current = original
            val projects = setOf(mockk<Project>())
            val lease = RootPathLease()
            val checkpoint = assertNotNull(lease.prepare(projects, true, registry.key))
            assertTrue(checkpoint.apply())

            registry.failAfterWrite = true
            assertFailsWith<IllegalStateException> { checkpoint.restore() }
            assertTrue(checkpoint.hasPending)
            assertEquals(original, registry.current)
            assertFailsWith<IllegalStateException> { lease.prepare(projects, true, registry.key) }
            checkpoint.retain()

            checkpoint.restore()
            assertFalse(checkpoint.hasPending)
            assertEquals(original, registry.current)
            assertEquals(Triple(false, false, true), metadata())
            assertNotNull(lease.prepare(projects, true, registry.key))
        }

    @Test
    fun `cancelling a prepared lease leaves Registry and metadata untouched`() =
        onEdt {
            val registry = ExactRegistry()
            val project = mockk<Project>()
            val projects = setOf(project)
            val lease = RootPathLease()
            assertNull(lease.prepare(emptySet(), true, registry.key))
            assertNull(lease.prepare(projects, false, registry.key))
            val checkpoint = assertNotNull(lease.prepare(projects, true, registry.key))

            checkpoint.restore()

            assertFalse(checkpoint.hasPending)
            assertEquals(RegistryReading("true", false), registry.current)
            assertEquals(Triple(false, false, false), metadata())
        }

    @Test
    fun `accepting Apply preserves a newer manual Registry value on release`() =
        onEdt {
            val registry = ExactRegistry()
            val project = mockk<Project>()
            val lease = RootPathLease()
            val checkpoint = assertNotNull(lease.prepare(setOf(project), true, registry.key))
            assertTrue(checkpoint.apply())
            val manual = RegistryReading("FALSE", true)
            registry.current = manual

            checkpoint.commit()
            checkpoint.releaseResources()
            lease.release(project, registry.key)

            assertEquals(manual, registry.current)
            assertEquals(Triple(false, false, false), metadata())
        }

    @Test
    fun `rollback preserves a project that joined the lease since Apply`() =
        onEdt {
            val registry = ExactRegistry()
            val first = mockk<Project>()
            val second = mockk<Project>()
            val lease = RootPathLease()
            val checkpoint = assertNotNull(lease.prepare(setOf(first), true, registry.key))
            assertTrue(checkpoint.apply())
            lease.acquire(second, registry.key)

            checkpoint.restore()
            lease.release(first, registry.key)

            assertEquals(RegistryReading("false", true), registry.current)
            lease.release(second, registry.key)
            assertEquals(RegistryReading("true", false), registry.current)
            assertFalse(checkpoint.hasPending)
        }

    @Test
    fun `rollback preserves a manual raw value and restores dormant lease metadata`() =
        onEdt {
            state.wasRootPathShown = true
            state.wasRootPathChanged = true
            val registry = ExactRegistry()
            val project = mockk<Project>()
            val lease = RootPathLease()
            val checkpoint = assertNotNull(lease.prepare(setOf(project), true, registry.key))
            assertTrue(checkpoint.apply())
            assertEquals(RegistryReading("false", true), registry.current)
            registry.current = RegistryReading("FALSE", true)

            checkpoint.restore()
            assertFalse(checkpoint.hasPending)
            assertEquals(RegistryReading("FALSE", true), registry.current)
            assertEquals(Triple(false, true, true), metadata())
            lease.release(project, registry.key)
            assertEquals(RegistryReading("FALSE", true), registry.current)
        }

    @Test
    fun `manual drift during a cold lease rollback survives later legacy release`() =
        onEdt {
            state.hasRootPathLease = true
            state.wasRootPathShown = true
            val registry = ExactRegistry()
            registry.current = RegistryReading("false", true)
            val project = mockk<Project>()
            val lease = RootPathLease()
            val checkpoint = assertNotNull(lease.prepare(setOf(project), false, registry.key))
            assertTrue(checkpoint.apply())
            assertEquals(RegistryReading("true", false), registry.current)
            registry.current = RegistryReading("FALSE", true)

            checkpoint.restore()
            lease.release(project, registry.key)

            assertEquals(RegistryReading("FALSE", true), registry.current)
            assertEquals(Triple(false, true, false), metadata())
        }

    @Test
    fun `a legacy acquisition that writes then fails preserves raw Registry and dormant metadata`() =
        onEdt {
            state.wasRootPathChanged = true
            val registry = ExactRegistry()
            registry.current = RegistryReading("TRUE", true)
            registry.failAfterWrite = true
            val project = mockk<Project>()
            val lease = RootPathLease()

            assertFailsWith<IllegalStateException> { lease.acquire(project, registry.key) }

            assertEquals(RegistryReading("TRUE", true), registry.current)
            assertEquals(Triple(false, false, true), metadata())
            lease.release(project, registry.key)
            assertEquals(RegistryReading("TRUE", true), registry.current)
        }

    @Test
    fun `a prepared lease rejects stale Registry state and accepted leases retain both projects`() =
        onEdt {
            val registry = ExactRegistry()
            val first = mockk<Project>()
            val second = mockk<Project>()
            val lease = RootPathLease()
            val stale = assertNotNull(lease.prepare(setOf(first, second), true, registry.key))
            registry.current = RegistryReading("TRUE", true)
            assertFalse(stale.apply())
            stale.restore()
            assertEquals(RegistryReading("TRUE", true), registry.current)
            assertEquals(Triple(false, false, false), metadata())

            registry.current = RegistryReading("true", false)
            val checkpoint = assertNotNull(lease.prepare(setOf(first, second), true, registry.key))
            assertTrue(checkpoint.apply())
            checkpoint.commit()
            checkpoint.commit()
            checkpoint.releaseResources()
            lease.release(first, registry.key)
            assertEquals(RegistryReading("false", true), registry.current)
            lease.release(second, registry.key)
            assertEquals(RegistryReading("true", false), registry.current)
            assertEquals(Triple(false, false, false), metadata())
        }

    private fun metadata(): Triple<Boolean, Boolean, Boolean> =
        Triple(state.hasRootPathLease, state.wasRootPathShown, state.wasRootPathChanged)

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

    private fun registryValue(
        read: () -> Boolean,
        write: (Boolean) -> Unit,
        wasChanged: Boolean = false,
    ): RegistryValue {
        val registryValue = mockk<RegistryValue>(relaxed = true)
        every { registryValue.asBoolean() } answers { read() }
        every { registryValue.asString() } answers { read().toString() }
        every { registryValue.isChangedFromDefault() } returns wasChanged
        every { registryValue.setValue(any<Boolean>()) } answers {
            write(firstArg())
        }
        every { registryValue.resetToDefault() } answers {
            write(true)
        }
        return registryValue
    }
}
