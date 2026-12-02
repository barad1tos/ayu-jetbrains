package dev.ayuislands.toolwindow

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ThreeComponentsSplitter
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.openapi.wm.ex.ToolWindowEx
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManager
import com.intellij.util.messages.MessageBus
import dev.ayuislands.commitpanel.CommitPanelAutoFitManager
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspacePanelEvent
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.settings.WorkspaceWidth
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields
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
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.io.TempDir
import java.awt.Rectangle
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DockedToolWindowWidthTest {
    @TempDir
    lateinit var directory: Path

    private lateinit var manager: ToolWindowManager
    private lateinit var project: Project

    @BeforeTest
    fun setUp() {
        project = mockk { every { isDisposed } returns false }
        manager = mockk { every { toolWindowIdSet } returns setOf("Project") }
        mockkStatic(ToolWindowManager::class)
        every { ToolWindowManager.getInstance(project) } returns manager
    }

    @AfterTest
    fun tearDown() = unmockkStatic(ToolWindowManager::class)

    @Test
    fun `rollback restores only the exact left slot and keeps the untouched right slot`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            val checkpoint = assertNotNull(dock.fitter.prepareDockedWidth(fixed(420)))
            val slot = assertNotNull(dock.splitter.firstComponent)
            val priorListeners = slot.componentListeners.size

            assertEquals(300, dock.splitter.firstSize)
            assertTrue(checkpoint.apply())
            assertEquals(420, dock.splitter.firstSize)
            assertEquals(310, dock.splitter.lastSize)

            dock.fitter.applyFixedWidth(480)
            verify(exactly = 0) { dock.window.stretchWidth(any()) }
            checkpoint.restore()

            assertEquals(300, dock.splitter.firstSize)
            assertEquals(310, dock.splitter.lastSize)
            assertFalse(checkpoint.hasPending)
            assertEquals(priorListeners, slot.componentListeners.size)
        }
    }

    @Test
    fun `right slot rollback preserves a later manual drag`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock(ToolWindowAnchor.RIGHT)
            val checkpoint = assertNotNull(dock.fitter.prepareDockedWidth(fixed(390)))
            assertTrue(checkpoint.apply())
            assertEquals(390, dock.splitter.lastSize)

            dock.splitter.lastSize = 355
            checkpoint.restore()

            assertEquals(355, dock.splitter.lastSize)
            assertEquals(300, dock.splitter.firstSize)
            assertEquals(DockedWidthOwner.Phase.FOREIGN, checkpoint.phase)
        }
    }

    @Test
    fun `manual resize keeps its width through a legacy refresh and rollback`() {
        val (dock, checkpoint) =
            swing {
                val target = Dock()
                val prepared = assertNotNull(target.fitter.prepareDockedWidth(fixed(420)))
                assertTrue(prepared.apply())
                target to prepared
            }
        SwingUtilities.invokeAndWait {
            assertTrue(checkpoint.hasPending)
            dock.splitter.firstSize = 355
        }
        SwingUtilities.invokeAndWait { dock.splitter.firstSize = 420 }
        SwingUtilities.invokeAndWait {
            every { dock.window.stretchWidth(any()) } answers { dock.splitter.firstSize += firstArg<Int>() }
            dock.fitter.applyFixedWidth(480)
            assertEquals(420, dock.splitter.firstSize)
            checkpoint.restore()
            assertEquals(420, dock.splitter.firstSize)
            assertEquals(DockedWidthOwner.Phase.FOREIGN, checkpoint.phase)
            assertNotNull(dock.fitter.prepareDockedWidth(fixed(450)))
        }
    }

    @Test
    fun `rollback restores the slot size after the IDE window narrows`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            val checkpoint = assertNotNull(dock.fitter.prepareDockedWidth(fixed(253)))
            assertTrue(checkpoint.apply())
            dock.splitter.setSize(290, 500)
            dock.splitter.doLayout()
            assertTrue(dock.splitter.getMaxSize(true) < 300)
            assertEquals(253, dock.splitter.firstSize)

            checkpoint.restore()

            assertEquals(300, dock.splitter.firstSize)
            assertEquals(310, dock.splitter.lastSize)
            assertEquals(290, dock.splitter.width)
        }
    }

    @Test
    fun `prepare never opens content and a shared sidebar has no writable slot`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            val auto = WorkspaceWidth(PanelWidthMode.AUTO_FIT.name, 280, 500, 450)
            every { dock.window.contentManagerIfCreated } returns null
            assertNull(dock.fitter.prepareDockedWidth(auto))
            verify(exactly = 0) { dock.window.contentManager }

            val other = mockk<ToolWindowEx>(relaxed = true)
            every { other.anchor } returns ToolWindowAnchor.LEFT
            every { other.isVisible } returns true
            every { other.type } returns ToolWindowType.DOCKED
            every { manager.toolWindowIdSet } returns setOf("Project", "Other")
            every { manager.getToolWindow("Other") } returns other
            assertNull(dock.fitter.prepareDockedWidth(fixed(450)))
            assertEquals(300, dock.splitter.firstSize)
        }
    }

    @Test
    fun `hidden floating and top panels have no horizontal docked slot`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            every { dock.window.isVisible } returns false
            assertNull(dock.fitter.prepareDockedWidth(fixed(450)))
            every { dock.window.isVisible } returns true
            every { dock.window.type } returns ToolWindowType.FLOATING
            assertNull(dock.fitter.prepareDockedWidth(fixed(450)))
            every { dock.window.type } returns ToolWindowType.DOCKED
            every { dock.window.anchor } returns ToolWindowAnchor.TOP
            assertNull(dock.fitter.prepareDockedWidth(fixed(450)))
            assertEquals(300, dock.splitter.firstSize)
        }
    }

    @Test
    fun `aborting a prepared width prevents the cancelled write`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            val checkpoint = assertNotNull(dock.fitter.prepareDockedWidth(fixed(420)))
            checkpoint.restore()
            assertEquals(300, dock.splitter.firstSize)
            assertFailsWith<IllegalStateException> { checkpoint.apply() }
        }
    }

    @Test
    fun `a replaced slot is not resized even when its geometry matches`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            val checkpoint = assertNotNull(dock.fitter.prepareDockedWidth(fixed(420)))
            val replacement = JPanel()
            dock.splitter.firstComponent = replacement
            every { dock.window.component } returns replacement

            assertFalse(checkpoint.apply())
            assertEquals(300, dock.splitter.firstSize)
        }
    }

    @Test
    fun `write then throw preserves enough native evidence to restore`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            val checkpoint = assertNotNull(dock.fitter.prepareDockedWidth(fixed(420)))
            dock.splitter.failNextLayout = true

            assertFailsWith<IllegalStateException> { checkpoint.apply() }
            assertEquals(420, dock.splitter.firstSize)
            assertTrue(checkpoint.hasPending)
            checkpoint.restore()

            assertEquals(300, dock.splitter.firstSize)
            assertFalse(checkpoint.hasPending)
        }
    }

    @Test
    fun `accepted Auto-fit uses its prepared limits and keeps the fitted width`() {
        SwingUtilities.invokeAndWait {
            val dock = Dock()
            val rows =
                object : JTree() {
                    override fun getRowBounds(row: Int): Rectangle = Rectangle(0, row * 20, 600, 20)
                }
            val content = mockk<Content> { every { component } returns rows }
            val contentManager = mockk<ContentManager> { every { contents } returns arrayOf(content) }
            every { dock.window.contentManagerIfCreated } returns contentManager
            val settings = WorkspaceWidth(PanelWidthMode.AUTO_FIT.name, 280, 460, 320)
            val checkpoint = assertNotNull(dock.fitter.prepareDockedWidth(settings))

            assertTrue(checkpoint.apply())
            checkpoint.commit()
            checkpoint.releaseResources()

            assertEquals(460, dock.splitter.firstSize)
            assertEquals(DockedWidthOwner.Phase.ACCEPTED, checkpoint.phase)
            assertNotNull(dock.fitter.prepareDockedWidth(fixed(500)))
        }
    }

    @Test
    fun `Workspace journals the docked change before resizing the Commit panel`() {
        val bus = mockk<MessageBus>(relaxed = true)
        every { project.messageBus } returns bus
        mockkObject(LicenseChecker)
        try {
            every { LicenseChecker.isLicensedOrGrace() } returns true
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                    runBlocking { journalCommitWidth(store, io) }
                }
            }
        } finally {
            unmockkObject(LicenseChecker)
        }
    }

    private suspend fun journalCommitWidth(
        store: StudioAppearanceStore,
        io: CoroutineDispatcher,
    ) {
        val base = catalogTestDocument()
        val surface = WorkspaceSurface.COMMIT
        val workspace = base.shared.workspace
        val initialMode =
            StudioWorkspaceEditing.edits(workspace, WorkspacePanelEvent.Mode(surface, PanelWidthMode.FIXED)).single()
        val fields = workspace.replacing(initialMode.after)
        val before = base.copy(shared = base.shared.copy(workspace = fields))
        val width = StudioWorkspaceEditing.edits(fields, WorkspacePanelEvent.Fixed(surface, 430)).single()
        val edited = fields.replacing(width.after)
        val startup = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
        assertEquals(StoreLoad.Empty, store.load())
        assertEquals(JournalResult.Acknowledged, store.preserveSource(before.header.migration))
        val initial = assertIs<PrepareResult.Prepared>(store.prepare(-1, before, startup)).token
        assertIs<CommitResult.Committed>(store.commit(initial, before.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(initial))
        val candidate =
            before.copy(
                header = before.header.copy(revision = 1, transactionId = "docked-commit-width"),
                shared = before.shared.copy(workspace = edited),
            )
        val plan = startup.copy(owners = StudioList(listOf(EffectOwner.WORKSPACE)))
        val pending = assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, plan)).journal
        val work = StudioOwnerWork(pending)
        val journal = StudioOwnerJournal(store, io)
        val edt = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()
        val (dock, commit) = withContext(edt) { Dock(windowId = "Commit") to CommitPanelAutoFitManager(project) }
        try {
            val baseLease = mockk<StudioApplyLease>()
            val leases =
                StudioApplyLeases(acquire = { baseLease }, recover = { _, _ -> null }).withWorkspaceEffects(
                    nativeDispatcher = edt,
                    observeTargets = { StudioWorkspaceOperation.Targets(emptyList(), emptyList(), listOf(commit)) },
                    isLicensed = { true },
                    observeProcess = { Result.success(StudioProcess(521, Instant.EPOCH)) },
                )
            val applyPlan =
                AcceptancePlan.Commit(
                    target = StudioTarget.Global,
                    document = candidate,
                    route =
                        StudioEffectRoute(
                            owners = plan.owners,
                            workspace = StudioList(listOf(FieldAddress(width.after.key))),
                        ),
                    limitations = StudioList(emptyList()),
                    native = StudioList(emptyList()),
                    lease = AcceptanceLease(0, 1, 1),
                    rotation = null,
                    trigger = AcceptanceTrigger.USER_APPLY,
                )
            val lease = leases.acquire(applyPlan)
            var checkedBeforeWrite = false
            val result =
                journal.apply(
                    work,
                    qualifies = {
                        val receipts = withContext(io) { assertIs<StoreLoad.Recovering>(store.load()).journal.receipts }
                        receipts.singleOrNull()?.let { receipt ->
                            assertTrue(SwingUtilities.isEventDispatchThread())
                            assertEquals(300, dock.splitter.firstSize)
                            assertEquals("WIDTH_FIRST_SIZE", receipt.identity.field)
                            assertEquals(RestoreStatus.PENDING, receipt.status)
                            assertEquals(RawValue.Integer(300), StudioNativeEvidence.readValue(receipt.before))
                            assertEquals(RawValue.Integer(430), StudioNativeEvidence.readValue(receipt.lastWritten))
                            checkedBeforeWrite = true
                        }
                        true
                    },
                    capture = lease::capture,
                )
            assertEquals(OwnerApply.Completed, result)
            assertTrue(checkedBeforeWrite)
            val observed = work.journal.receipts.single()
            assertEquals(RestoreStatus.OWNED, observed.status)
            withContext(edt) { assertEquals(430, dock.splitter.firstSize) }
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            withContext(edt) { assertEquals(300, dock.splitter.firstSize) }
            assertEquals(JournalResult.Acknowledged, store.finishRollback(pending.token))
            assertEquals(StoreLoad.Ready(before), store.load())
        } finally {
            withContext(edt) { commit.dispose() }
        }
    }

    private fun StudioFields.replacing(field: StudioField): StudioFields =
        copy(records = StudioList(records.map { if (it.key == field.key) field else it }))

    private inner class Dock(
        dockSide: ToolWindowAnchor = ToolWindowAnchor.LEFT,
        windowId: String = "Project",
    ) {
        private val left = JPanel()
        private val right = JPanel()
        val splitter =
            FailingLayoutSplitter().apply {
                firstComponent = left
                innerComponent = JPanel()
                lastComponent = right
                setSize(1000, 500)
                firstSize = 300
                lastSize = 310
            }
        val window =
            mockk<ToolWindowEx>(relaxed = true) {
                every { isVisible } returns true
                every { type } returns ToolWindowType.DOCKED
                every { anchor } returns dockSide
                every { component } returns if (dockSide == ToolWindowAnchor.LEFT) left else right
            }
        val fitter = ToolWindowAutoFitter(project, windowId, 253)

        init {
            every { manager.toolWindowIdSet } returns setOf(windowId)
            every { manager.getToolWindow(windowId) } returns window
        }
    }

    private class FailingLayoutSplitter : ThreeComponentsSplitter(false, true) {
        var failNextLayout = false

        override fun doLayout() {
            super.doLayout()
            if (failNextLayout) {
                failNextLayout = false
                error("Layout failed after changing the slot")
            }
        }
    }

    private fun fixed(width: Int): WorkspaceWidth = WorkspaceWidth(PanelWidthMode.FIXED.name, 253, 580, width)

    private fun <T : Any> swing(block: () -> T): T {
        var result: T? = null
        SwingUtilities.invokeAndWait { result = block() }
        return checkNotNull(result)
    }
}
