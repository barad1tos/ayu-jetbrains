package dev.ayuislands.gitpanel

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Splitter
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.JBSplitter
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManager
import com.intellij.util.messages.MessageBus
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspacePanelEvent
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.session.OwnerApply
import dev.ayuislands.studio.session.OwnerRollback
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioNativeEvidence
import dev.ayuislands.studio.session.StudioOwnerJournal
import dev.ayuislands.studio.session.StudioOwnerWork
import dev.ayuislands.studio.session.StudioWorkspaceEditing
import dev.ayuislands.studio.session.StudioWorkspaceOperation
import dev.ayuislands.studio.session.withWorkspaceEffects
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.JTree
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitSplitterWidthTest {
    @TempDir
    lateinit var directory: Path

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

    @Test
    fun `Apply journals both Git values and rolls both back`() = checkJournal(allowProperty = true)

    @Test
    fun `lease loss between Git setters rolls back the divider only`() = checkJournal(allowProperty = false)

    private fun checkJournal(allowProperty: Boolean) {
        val storage = PropertyFixture("0.6100")
        mockkStatic(PropertiesComponent::class, ToolWindowManager::class)
        mockkObject(LicenseChecker)
        try {
            every { PropertiesComponent.getInstance() } returns storage.platform
            every { LicenseChecker.isLicensedOrGrace() } returns true
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    runBlocking { applyGitWidth(store, io, storage, allowProperty) }
                }
            }
        } finally {
            unmockkObject(LicenseChecker)
            unmockkStatic(PropertiesComponent::class, ToolWindowManager::class)
        }
    }

    private suspend fun applyGitWidth(
        store: StudioAppearanceStore,
        io: CoroutineDispatcher,
        storage: PropertyFixture,
        allowProperty: Boolean,
    ) {
        val before = catalogTestDocument()
        val fields = before.shared.workspace
        val surface = WorkspaceSurface.GIT
        val edits =
            listOf(WorkspacePanelEvent.Mode(surface, PanelWidthMode.FIXED), WorkspacePanelEvent.Fixed(surface, 330))
                .flatMap { StudioWorkspaceEditing.edits(fields, it) }
                .associate { it.after.key to it.after }
        val edited = fields.copy(records = StudioList(fields.records.map { edits[it.key] ?: it }))
        val candidate =
            before.copy(
                header = before.header.copy(revision = 1, transactionId = "git-width"),
                shared = before.shared.copy(workspace = edited),
            )
        val startup = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
        assertEquals(StoreLoad.Empty, store.load())
        assertEquals(JournalResult.Acknowledged, store.preserveSource(before.header.migration))
        val initial = assertIs<PrepareResult.Prepared>(store.prepare(-1, before, startup)).token
        assertIs<CommitResult.Committed>(store.commit(initial, before.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(initial))
        val plan = startup.copy(owners = StudioList(listOf(EffectOwner.WORKSPACE)))
        val pending = assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, plan)).journal
        val work = StudioOwnerWork(pending)
        val journal = StudioOwnerJournal(store, io)
        val edt = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()
        val pane =
            withContext(edt) {
                NativeFixture(0.61f).also {
                    it.splitter.firstComponent = JTable()
                    it.splitter.secondComponent = JTree()
                }
            }
        val manager = withContext(edt) { managerFor(pane.splitter) }
        try {
            val targets = StudioWorkspaceOperation.Targets(emptyList(), emptyList(), git = listOf(manager))
            val route = StudioEffectRoute(owners = plan.owners, workspace = StudioList(edits.keys.map(::FieldAddress)))
            val lease =
                StudioApplyLeases(acquire = { mockk<StudioApplyLease>() }, recover = { _, _ -> null })
                    .withWorkspaceEffects(
                        nativeContext = edt,
                        observeTargets = { targets },
                        observeEntitlement = { LicenseEntitlement.LICENSED },
                        observeProcess = { Result.success(StudioProcess(521, Instant.EPOCH)) },
                    ).acquire(
                        AcceptancePlan.Commit(
                            StudioTarget.Global,
                            candidate,
                            route,
                            StudioList(emptyList()),
                            StudioList(emptyList()),
                            AcceptanceLease(0, 1, 1),
                            rotation = null,
                            trigger = AcceptanceTrigger.USER_APPLY,
                        ),
                    )
            var observedBefore = false
            val result =
                journal.apply(
                    work,
                    qualifies = {
                        val receipts = withContext(io) { assertIs<StoreLoad.Recovering>(store.load()).journal.receipts }
                        if (receipts.isNotEmpty()) {
                            assertTrue(SwingUtilities.isEventDispatchThread())
                            assertEquals("0.6100", storage.raw)
                            assertPendingGitReceipts(receipts)
                            observedBefore = true
                        }
                        allowProperty || receipts.isEmpty() || pane.splitter.proportion == 0.61f
                    },
                    capture = lease::capture,
                )
            assertEquals(if (allowProperty) OwnerApply.Completed else OwnerApply.LeaseLost, result)
            assertTrue(observedBefore)
            withContext(edt) { assertEquals(PLANNED_SHARE, pane.splitter.proportion) }
            assertEquals(if (allowProperty) PLANNED_SHARE.toString() else "0.6100", storage.raw)
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            withContext(edt) { assertEquals(0.61f, pane.splitter.proportion) }
            assertEquals("0.6100", storage.raw)
            assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
            assertEquals(StoreLoad.Ready(before), store.load())
        } finally {
            withContext(edt) { manager.dispose() }
        }
    }

    private fun assertPendingGitReceipts(receipts: List<PortableReceipt>) {
        assertEquals(2, receipts.size)
        assertTrue(receipts.all { it.status == RestoreStatus.PENDING })
        val geometry = receipts.single { it.identity.field == "GIT_PROPORTION" }
        val property = receipts.single { it.identity.field == "GIT_PROPERTY" }
        assertEquals(RawValue.FloatBits(0.61f.toBits()), StudioNativeEvidence.readValue(geometry.before))
        assertEquals(RawValue.FloatBits(PLANNED_SHARE.toBits()), StudioNativeEvidence.readValue(geometry.lastWritten))
        assertEquals(KEY, property.identity.resource)
        assertEquals(RawValue.Text("0.6100"), StudioNativeEvidence.readValue(property.before))
        assertEquals(RawValue.Text(PLANNED_SHARE.toString()), StudioNativeEvidence.readValue(property.lastWritten))
    }

    private fun managerFor(splitter: Splitter): GitPanelAutoFitManager {
        val project = mockk<Project>(relaxed = true)
        val bus = mockk<MessageBus>(relaxed = true)
        val content =
            mockk<Content> {
                every { tabName } returns "Log"
                every { component } returns splitter
            }
        val contents = mockk<ContentManager> { every { this@mockk.contents } returns arrayOf(content) }
        val window = mockk<ToolWindow> { every { contentManagerIfCreated } returns contents }
        val windows = mockk<ToolWindowManager> { every { getToolWindow("Version Control") } returns window }
        every { project.messageBus } returns bus
        every { ToolWindowManager.getInstance(project) } returns windows
        return GitPanelAutoFitManager(project)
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
        private const val PLANNED_SHARE = 1.0f - 0.33f
    }
}
