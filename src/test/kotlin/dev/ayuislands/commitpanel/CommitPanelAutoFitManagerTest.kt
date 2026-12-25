package dev.ayuislands.commitpanel

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ThreeComponentsSplitter
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.openapi.wm.ex.ToolWindowEx
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.openapi.wm.ex.ToolWindowManagerListener.ToolWindowManagerEventType
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManager
import com.intellij.util.messages.MessageBus
import com.intellij.util.messages.MessageBusConnection
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.settings.CommitPathDisplayMode
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspacePathField
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.settings.WorkspaceWidth
import dev.ayuislands.settings.acceptedTestView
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
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioNativeEvidence
import dev.ayuislands.studio.session.StudioNativeWrite
import dev.ayuislands.studio.session.StudioWorkspaceOperation
import dev.ayuislands.studio.session.WorkspaceNativeField
import dev.ayuislands.studio.session.withWorkspaceEffects
import dev.ayuislands.toolwindow.AutoFitCalculator
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.awt.FlowLayout
import java.time.Instant
import java.util.concurrent.Executor
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.event.TreeExpansionEvent
import javax.swing.tree.DefaultTreeCellRenderer
import javax.swing.tree.TreeCellRenderer
import javax.swing.tree.TreePath
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CommitPanelAutoFitManagerTest {
    private lateinit var project: Project
    private lateinit var toolWindowManager: ToolWindowManager
    private lateinit var toolWindowEx: ToolWindowEx
    private lateinit var settingsMock: AyuIslandsSettings
    private lateinit var realState: AyuIslandsState
    private lateinit var connection: MessageBusConnection
    private val writeNative =
        StudioNativeWrite { _, write ->
            write()
            true
        }

    @BeforeTest
    fun setUp() {
        mockkStatic(ToolWindowManager::class)
        mockkObject(AyuIslandsSettings.Companion)
        mockkObject(LicenseChecker)

        realState = AyuIslandsState()
        settingsMock =
            mockk<AyuIslandsSettings> {
                every { state } answers { (realState).acceptedTestView() }
            }
        every {
            AyuIslandsSettings.getInstance()
        } returns settingsMock

        connection = mockk(relaxed = true)
        val messageBus =
            mockk<MessageBus> {
                every {
                    connect(any<Disposable>())
                } returns connection
            }

        project =
            mockk(relaxed = true) {
                every { isDisposed } returns false
                every { this@mockk.messageBus } returns messageBus
            }

        toolWindowManager = mockk(relaxed = true)
        every {
            ToolWindowManager.getInstance(project)
        } returns toolWindowManager

        toolWindowEx = mockk(relaxed = true)
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `apply does nothing when not licensed`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns false

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()

            // No ToolWindowManager interaction expected
            verify(exactly = 0) {
                toolWindowManager.getToolWindow(any())
            }
        }
    }

    @Test
    fun `apply with DEFAULT mode does not stretch`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.DEFAULT.name

            // No tool window needed; DEFAULT just removes
            // expansion listener (no-op if none installed)
            every {
                toolWindowManager.getToolWindow("Commit")
            } returns null

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()

            // Should not call stretchWidth
            verify(exactly = 0) {
                toolWindowEx.stretchWidth(any())
            }
        }
    }

    @Test
    fun `apply with FIXED mode calls stretchWidth`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350

            val panel = JPanel(FlowLayout())
            panel.setSize(200, 400)
            every {
                toolWindowManager.getToolWindow("Commit")
            } returns toolWindowEx
            every {
                toolWindowEx.component
            } returns panel
            every {
                toolWindowEx.type
            } returns ToolWindowType.DOCKED

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()

            verify { toolWindowEx.stretchWidth(any()) }
        }
    }

    @Test
    fun `dispose removes expansion listener safely`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            every {
                toolWindowManager.getToolWindow("Commit")
            } returns null

            val manager = CommitPanelAutoFitManager(project)
            // Should not throw
            manager.dispose()
        }
    }

    @Test
    fun `init subscribes to ToolWindowManagerListener`() {
        CommitPanelAutoFitManager(project)

        verify {
            connection.subscribe(
                ToolWindowManagerListener.TOPIC,
                any(),
            )
        }
    }

    @Test
    fun `stateChanged ignores events from another visible tool window`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            every { toolWindowManager.activeToolWindowId } returns "AWS"

            val listenerSlot = slot<ToolWindowManagerListener>()
            every {
                connection.subscribe(
                    ToolWindowManagerListener.TOPIC,
                    capture(listenerSlot),
                )
            } returns Unit

            CommitPanelAutoFitManager(project)

            listenerSlot.captured.stateChanged(
                toolWindowManager,
                ToolWindowManagerEventType.ActivateToolWindow,
            )

            verify(exactly = 0) {
                toolWindowManager.getToolWindow("Commit")
            }
        }
    }

    @Test
    fun `stateChanged applies fixed width for own visible tool window activation`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350

            val panel = JPanel(FlowLayout())
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)
            every { toolWindowManager.activeToolWindowId } returns "Commit"
            every { toolWindowEx.id } returns "Commit"
            every { toolWindowEx.isVisible } returns true

            val listenerSlot = slot<ToolWindowManagerListener>()
            every {
                connection.subscribe(
                    ToolWindowManagerListener.TOPIC,
                    capture(listenerSlot),
                )
            } returns Unit

            CommitPanelAutoFitManager(project)

            listenerSlot.captured.stateChanged(
                toolWindowManager,
                ToolWindowManagerEventType.ActivateToolWindow,
            )

            verify { toolWindowEx.stretchWidth(any()) }
        }
    }

    @Test
    fun `stateChanged applies fixed width for global layout changes`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350

            val panel = JPanel(FlowLayout())
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)
            every { toolWindowManager.activeToolWindowId } returns "Commit"
            every { toolWindowEx.id } returns "Commit"
            every { toolWindowEx.isVisible } returns true

            val listenerSlot = slot<ToolWindowManagerListener>()
            every {
                connection.subscribe(
                    ToolWindowManagerListener.TOPIC,
                    capture(listenerSlot),
                )
            } returns Unit

            CommitPanelAutoFitManager(project)

            listenerSlot.captured.stateChanged(
                toolWindowManager,
                ToolWindowManagerEventType.SetLayout,
            )

            verify { toolWindowEx.stretchWidth(any()) }
        }
    }

    @Test
    fun `apply with AUTO_FIT installs expansion listener and stretches on expand`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.AUTO_FIT.name
            realState.autoFitCommitMaxWidth = 500
            realState.commitPanelAutoFitMinWidth = 269

            mockCalculatorForDefaultMeasuredWidth()
            val tree = JTree()
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            val listenersBefore = tree.treeExpansionListeners.size
            val manager = CommitPanelAutoFitManager(project)
            manager.apply()

            // Listener installed
            assert(tree.treeExpansionListeners.size > listenersBefore) {
                "Expected expansion listener to be installed"
            }
            // Immediate apply on mode change also stretches once
            verify { toolWindowEx.stretchWidth(any()) }

            // Fire a tree expansion event — goes through debounce
            val path = TreePath(tree.model.root)
            val event = TreeExpansionEvent(tree, path)
            for (listener in tree.treeExpansionListeners) {
                listener.treeExpanded(event)
            }
        }

        // Allow debounce (150ms) to fire on EDT
        Thread.sleep(400)
        SwingUtilities.invokeAndWait { /* flush */ }

        // Expect at least one stretch invocation after debounce fires
        verify(atLeast = 1) { toolWindowEx.stretchWidth(any()) }
    }

    @Test
    fun `listener is removed when mode switches from AUTO_FIT to DEFAULT`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.AUTO_FIT.name
            realState.autoFitCommitMaxWidth = 500
            realState.commitPanelAutoFitMinWidth = 269

            mockCalculatorForDefaultMeasuredWidth()
            val tree = JTree()
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            val listenersBefore = tree.treeExpansionListeners.size
            val manager = CommitPanelAutoFitManager(project)

            // AUTO_FIT -> listener installed
            manager.apply()
            assert(tree.treeExpansionListeners.size > listenersBefore) {
                "Expected listener installed after AUTO_FIT"
            }

            // Switch to DEFAULT -> listener must be removed
            realState.commitPanelWidthMode =
                PanelWidthMode.DEFAULT.name
            manager.apply()
            assert(tree.treeExpansionListeners.size == listenersBefore) {
                "Expected listener removed after DEFAULT"
            }

            // Firing an expansion event now should NOT trigger stretch
            // (use a fresh mock call counter via a second manager call).
            // We verify by checking that no listener exists on the tree.
        }
    }

    @Test
    fun `apply with AUTO_FIT installs path shortening renderer`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.AUTO_FIT.name
            realState.autoFitCommitMaxWidth = 500
            realState.commitPanelAutoFitMinWidth = 269

            mockCalculatorForDefaultMeasuredWidth()
            val tree = JTree()
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            CommitPanelAutoFitManager(project).apply()

            assertTrue(
                tree.cellRenderer is CommitPathShorteningRenderer,
                "AUTO_FIT must install CommitPathShorteningRenderer",
            )
        }
    }

    @Test
    fun `apply with FIXED installs path shortening renderer`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350

            val tree = JTree()
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            CommitPanelAutoFitManager(project).apply()

            assertTrue(
                tree.cellRenderer is CommitPathShorteningRenderer,
                "FIXED must install CommitPathShorteningRenderer",
            )
        }
    }

    @Test
    fun `apply with DEFAULT removes path shortening renderer`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.AUTO_FIT.name
            realState.autoFitCommitMaxWidth = 500
            realState.commitPanelAutoFitMinWidth = 269

            mockCalculatorForDefaultMeasuredWidth()
            val tree = JTree()
            val originalRenderer = tree.cellRenderer
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()
            assertTrue(tree.cellRenderer is CommitPathShorteningRenderer)

            realState.commitPanelWidthMode =
                PanelWidthMode.DEFAULT.name
            manager.apply()

            assertSame(
                originalRenderer,
                tree.cellRenderer,
                "DEFAULT must restore the native renderer",
            )
        }
    }

    @Test
    fun `apply without license removes path shortening renderer`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.AUTO_FIT.name
            realState.autoFitCommitMaxWidth = 500
            realState.commitPanelAutoFitMinWidth = 269

            mockCalculatorForDefaultMeasuredWidth()
            val tree = JTree()
            val originalRenderer = tree.cellRenderer
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()
            assertTrue(tree.cellRenderer is CommitPathShorteningRenderer)

            every {
                LicenseChecker.isLicensedOrGrace()
            } returns false
            manager.apply()

            assertSame(
                originalRenderer,
                tree.cellRenderer,
                "Unlicensed apply must restore the native renderer",
            )
        }
    }

    @Test
    fun `license gain reinstalls path renderer from preserved mode`() {
        SwingUtilities.invokeAndWait {
            every { LicenseChecker.isLicensedOrGrace() } returns true
            realState.commitPanelWidthMode = PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350
            val tree = JTree()
            val panel =
                JPanel(FlowLayout()).apply {
                    add(tree)
                    setSize(200, 400)
                }
            setupCommitToolWindow(panel)
            val manager = CommitPanelAutoFitManager(project)
            manager.apply()

            every { LicenseChecker.isLicensedOrGrace() } returns false
            manager.apply()
            assertTrue(tree.cellRenderer !is CommitPathShorteningRenderer)

            every { LicenseChecker.isLicensedOrGrace() } returns true
            manager.apply()
            assertTrue(tree.cellRenderer is CommitPathShorteningRenderer)
        }
    }

    @Test
    fun `apply removes path shortening renderer when commit tree disappears`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350

            val tree = JTree()
            val originalRenderer = tree.cellRenderer
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()
            assertTrue(tree.cellRenderer is CommitPathShorteningRenderer)

            setupCommitToolWindow(JPanel(FlowLayout()))
            manager.apply()

            assertSame(
                originalRenderer,
                tree.cellRenderer,
                "Missing Commit tree must restore the renderer on the previous tree",
            )
        }
    }

    @Test
    fun `path renderer guard wraps replacement renderer`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350

            val tree = JTree()
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()
            assertTrue(tree.cellRenderer is CommitPathShorteningRenderer)

            val replacement = DefaultTreeCellRenderer()
            tree.cellRenderer = replacement

            val renderer = tree.cellRenderer as CommitPathShorteningRenderer
            assertSame(
                replacement,
                renderer.delegate,
                "Renderer guard must preserve the IDE replacement as the delegate",
            )
            clearMocks(LicenseChecker, answers = false, recordedCalls = true)
            val isSelected = false
            val isExpanded = false
            val isLeaf = false
            val hasFocus = false

            renderer.getTreeCellRendererComponent(
                tree,
                tree.model.root,
                isSelected,
                isExpanded,
                isLeaf,
                0,
                hasFocus,
            )

            verify(exactly = 0) { LicenseChecker.isLicensedOrGrace() }

            realState.commitPanelWidthMode = PanelWidthMode.DEFAULT.name
            tree.cellRenderer = replacement
            assertSame(replacement, tree.cellRenderer)

            realState.commitPanelWidthMode = PanelWidthMode.FIXED.name
            manager.apply()
            every { LicenseChecker.isLicensedOrGrace() } returns false
            tree.cellRenderer = replacement
            assertSame(replacement, tree.cellRenderer)
            manager.dispose()
        }
    }

    @Test
    fun `repeated apply keeps one path shortening renderer wrapper`() {
        SwingUtilities.invokeAndWait {
            every {
                LicenseChecker.isLicensedOrGrace()
            } returns true
            realState.commitPanelWidthMode =
                PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350

            val tree = JTree()
            val panel = JPanel(FlowLayout())
            panel.add(tree)
            panel.setSize(200, 400)
            setupCommitToolWindow(panel)

            val manager = CommitPanelAutoFitManager(project)
            manager.apply()
            val firstRenderer = tree.cellRenderer
            manager.apply()

            assertSame(
                firstRenderer,
                tree.cellRenderer,
                "repeated apply must not stack renderer wrappers",
            )
        }
    }

    @Test
    fun `installed renderer does not recheck license while painting rows`() {
        SwingUtilities.invokeAndWait {
            every { LicenseChecker.isLicensedOrGrace() } returns true
            realState.commitPanelWidthMode = PanelWidthMode.FIXED.name
            realState.commitPanelFixedWidth = 350
            val tree = JTree()
            val panel =
                JPanel(FlowLayout()).apply {
                    add(tree)
                    setSize(200, 400)
                }
            setupCommitToolWindow(panel)
            val manager = CommitPanelAutoFitManager(project)
            manager.apply()
            clearMocks(LicenseChecker, answers = false, recordedCalls = true)

            tree.cellRenderer.getTreeCellRendererComponent(
                tree,
                tree.model.root,
                false,
                false,
                false,
                0,
                false,
            )

            verify(exactly = 0) { LicenseChecker.isLicensedOrGrace() }
            manager.dispose()
        }
    }

    @Test
    fun `Studio prepares and restores the Commit renderer for a path edit`() =
        withStudioCommitRenderer { tree, leases, _ ->
            val original = tree.cellRenderer
            val cancelled = assertNotNull(leases.acquire(commitPathPlan()).capture(EffectOwner.WORKSPACE))
            assertFalse(cancelled.apply { _, _ -> false })
            cancelled.restore(emptyList())
            assertEquals(RestoreStatus.RESTORED, cancelled.receipts.single().status)

            val operation = assertNotNull(leases.acquire(commitPathPlan()).capture(EffectOwner.WORKSPACE))
            assertSame(original, tree.cellRenderer)
            val receipt = operation.receipts.single()
            assertEquals(WorkspaceNativeField.COMMIT_RENDERER.name, receipt.identity.field)
            assertTrue(operation.apply(writeNative))
            assertSame(original, assertIs<CommitPathShorteningRenderer>(tree.cellRenderer).delegate)
            assertEquals(CommitPathDisplayMode.INLINE.name, realState.commitPanelPathDisplayMode)
            operation.restore(emptyList())
            assertSame(original, tree.cellRenderer)
            assertEquals(RestoreStatus.RESTORED, operation.receipts.single().status)
        }

    @Test
    fun `Studio leaves a replacement renderer untouched when path Apply aborts`() =
        withStudioCommitRenderer(installLegacy = true) { tree, leases, _ ->
            val stale = assertNotNull(leases.acquire(commitPathPlan()).capture(EffectOwner.WORKSPACE))
            tree.cellRenderer = DefaultTreeCellRenderer()
            val current = tree.cellRenderer
            assertFailsWith<IllegalStateException> { stale.apply(writeNative) }
            stale.restore(emptyList())
            assertSame(current, tree.cellRenderer)
            val operation = assertNotNull(leases.acquire(commitPathPlan()).capture(EffectOwner.WORKSPACE))
            assertTrue(operation.apply(writeNative))
            val replacement = DefaultTreeCellRenderer()
            tree.cellRenderer = replacement
            operation.restore(emptyList())
            assertSame(replacement, tree.cellRenderer)
            assertEquals(RestoreStatus.FOREIGN, operation.receipts.single().status)
        }

    @Test
    fun `accepted Studio renderer keeps its replacement listener until default mode is applied`() =
        withStudioCommitRenderer { tree, leases, _ ->
            val operation = assertNotNull(leases.acquire(commitPathPlan()).capture(EffectOwner.WORKSPACE))
            assertTrue(operation.apply(writeNative))
            operation.accept()
            val replacement = DefaultTreeCellRenderer()
            tree.cellRenderer = replacement
            assertSame(replacement, assertIs<CommitPathShorteningRenderer>(tree.cellRenderer).delegate)

            val disable =
                assertNotNull(
                    leases.acquire(commitPathPlan(PanelWidthMode.DEFAULT)).capture(EffectOwner.WORKSPACE),
                )
            assertTrue(disable.apply(writeNative))
            disable.accept()
            val native = DefaultTreeCellRenderer()
            tree.cellRenderer = native
            assertSame(native, tree.cellRenderer)
            assertEquals(PanelWidthMode.FIXED.name, realState.commitPanelWidthMode)
        }

    @Test
    fun `legacy path Apply uses current options and preserves accepted Commit width`() =
        withStudioCommitRenderer { tree, leases, manager ->
            val path = "alpha/beta/gamma/delta"
            tree.cellRenderer = pathRenderer(path)
            realState.commitPanelWidthMode = PanelWidthMode.DEFAULT.name
            val plan = commitPathPlan(pathMode = CommitPathDisplayMode.INLINE)
            val operation = assertNotNull(leases.acquire(plan).capture(EffectOwner.WORKSPACE))
            assertTrue(operation.apply(writeNative))
            operation.accept()
            assertNull(commitPathTooltip(tree))
            verify(exactly = 0) { AyuIslandsSettings.getInstance() }

            val baseline = tree.treeExpansionListeners.toSet()
            every { toolWindowEx.contentManagerIfCreated } returns toolWindowEx.contentManager
            manager.acceptWidth(WorkspaceWidth(PanelWidthMode.AUTO_FIT.name, minimum = 250, maximum = 360, fixed = 300))
            val installed = tree.treeExpansionListeners.toSet()
            assertEquals(baseline.size + 1, installed.size)

            realState.commitPanelPathDisplayMode = CommitPathDisplayMode.TOOLTIP.name
            manager.applyLegacySettings(widthChanged = false)
            assertEquals(path, commitPathTooltip(tree))

            val replacementPath = "$path/source"
            tree.cellRenderer = pathRenderer(replacementPath)
            assertEquals(replacementPath, commitPathTooltip(tree))
            assertEquals(installed, tree.treeExpansionListeners.toSet())
            assertEquals(PanelWidthMode.DEFAULT.name, realState.commitPanelWidthMode)
        }

    @Test
    fun `accepted Default stops Commit auto fit when there is no docked width write`() =
        withStudioCommitRenderer { tree, leases, manager ->
            val before = tree.treeExpansionListeners.toSet()
            realState.commitPanelWidthMode = PanelWidthMode.AUTO_FIT.name
            manager.apply()
            val installed = tree.treeExpansionListeners.toSet()
            assertEquals(before.size + 1, installed.size)

            val plan = commitPathPlan(PanelWidthMode.DEFAULT)
            val cancelled = leases.acquire(plan)
            cancelled.release(null)
            assertEquals(installed, tree.treeExpansionListeners.toSet())

            val lease = leases.acquire(plan)
            val operation = assertNotNull(lease.capture(EffectOwner.WORKSPACE))
            val receipt = operation.receipts.single()
            assertEquals(WorkspaceNativeField.COMMIT_RENDERER.name, receipt.identity.field)
            assertTrue(operation.apply(writeNative))
            operation.accept()
            assertEquals(installed, tree.treeExpansionListeners.toSet())
            lease.release(plan.document)

            assertEquals(before, tree.treeExpansionListeners.toSet())
            assertEquals(PanelWidthMode.AUTO_FIT.name, realState.commitPanelWidthMode)
        }

    @Test
    fun `Commit auto fit measures the prepared path renderer before writing either surface`() =
        withStudioCommitRenderer { tree, leases, _ ->
            val original = pathRenderer("module/".repeat(16) + "source")
            tree.cellRenderer = original
            val vertical = false
            val onePixelDividers = true
            val splitter =
                ThreeComponentsSplitter(vertical, onePixelDividers).apply {
                    firstComponent = toolWindowEx.component
                    innerComponent = JPanel()
                    lastComponent = JPanel()
                    setSize(1000, 500)
                    firstSize = 300
                    doLayout()
                }
            every { toolWindowEx.contentManagerIfCreated } returns toolWindowEx.contentManager
            every { toolWindowEx.anchor } returns ToolWindowAnchor.LEFT
            every { toolWindowEx.isVisible } returns true
            every { toolWindowManager.toolWindowIdSet } returns setOf("Commit")

            assertTrue(AutoFitCalculator.measureTreeMaxRowWidth(tree) > AyuIslandsState.DEFAULT_AUTO_FIT_MAX_WIDTH)
            val mouseListeners = tree.mouseListeners.toList()
            val lease = leases.acquire(commitPathPlan(PanelWidthMode.AUTO_FIT))
            val operation = assertNotNull(lease.capture(EffectOwner.WORKSPACE))
            val width = operation.receipts.single { it.identity.field == WorkspaceNativeField.WIDTH_FIRST_SIZE.name }
            val expected = AyuIslandsState.DEFAULT_COMMIT_AUTO_FIT_MIN_WIDTH
            assertEquals(RawValue.Integer(expected), StudioNativeEvidence.readValue(width.lastWritten))
            assertEquals(300, splitter.firstSize)
            assertSame(original, tree.cellRenderer)
            assertEquals(mouseListeners, tree.mouseListeners.toList())
            assertTrue(operation.apply(writeNative))
            assertEquals(expected, splitter.firstSize)
            operation.restore(emptyList())
            assertEquals(300, splitter.firstSize)
            assertSame(original, tree.cellRenderer)
        }

    private fun pathRenderer(path: String): TreeCellRenderer =
        TreeCellRenderer { _, _, _, _, _, _, _ ->
            SimpleColoredComponent().apply {
                append("Main.kt", SimpleTextAttributes.REGULAR_ATTRIBUTES)
                append("  $path", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }

    private fun commitPathTooltip(tree: JTree): String? {
        val component =
            tree.cellRenderer.getTreeCellRendererComponent(tree, tree.model.root, false, false, true, 0, false)
        return assertIs<SimpleColoredComponent>(component).toolTipText
    }

    private fun withStudioCommitRenderer(
        installLegacy: Boolean = false,
        exercise: suspend (JTree, StudioApplyLeases, CommitPanelAutoFitManager) -> Unit,
    ) {
        runBlocking {
            val dispatcher = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()
            withContext(dispatcher) {
                every { LicenseChecker.isLicensedOrGrace() } returns true
                realState.commitPanelWidthMode = PanelWidthMode.FIXED.name
                realState.commitPanelPathDisplayMode = CommitPathDisplayMode.INLINE.name

                val tree = JTree()
                setupCommitToolWindow(JPanel(FlowLayout()).apply { add(tree) })
                val manager = CommitPanelAutoFitManager(project)
                val baseLease = mockk<StudioApplyLease>(relaxUnitFun = true)
                val leases =
                    StudioApplyLeases(acquire = { baseLease }, recover = { _, _ -> null })
                        .withWorkspaceEffects(
                            nativeContext = dispatcher,
                            observeTargets = {
                                StudioWorkspaceOperation.Targets(emptyList(), emptyList(), commits = listOf(manager))
                            },
                            observeEntitlement = { LicenseEntitlement.LICENSED },
                            observeProcess = { Result.success(StudioProcess(21, Instant.ofEpochSecond(100))) },
                        )
                try {
                    if (installLegacy) manager.apply()
                    exercise(tree, leases, manager)
                } finally {
                    manager.dispose()
                }
            }
        }
    }

    private fun commitPathPlan(
        widthMode: PanelWidthMode = PanelWidthMode.FIXED,
        pathMode: CommitPathDisplayMode = CommitPathDisplayMode.TOOLTIP,
    ): AcceptancePlan.Commit {
        val document = catalogTestDocument()
        val paths = document.shared.workspace
        val records =
            paths.records.map { field ->
                when (field.key.name) {
                    WorkspaceSurface.COMMIT.modeField -> field.copy(value = RawValue.Text(widthMode.name))
                    WorkspacePathField.MODE.field ->
                        field.copy(value = RawValue.Text(pathMode.name))

                    else -> field
                }
            }
        val workspace = paths.copy(records = StudioList(records))
        val fields =
            when (widthMode) {
                PanelWidthMode.DEFAULT -> setOf(WorkspaceSurface.COMMIT.modeField)
                PanelWidthMode.FIXED -> setOf(WorkspacePathField.MODE.field)
                PanelWidthMode.AUTO_FIT -> setOf(WorkspaceSurface.COMMIT.modeField, WorkspacePathField.MODE.field)
            }
        val selected = records.filter { it.key.name in fields }.map { FieldAddress(it.key) }
        return AcceptancePlan.Commit(
            target = StudioTarget.Global,
            document = document.copy(shared = document.shared.copy(workspace = workspace)),
            route =
                StudioEffectRoute(
                    owners = StudioList(listOf(EffectOwner.WORKSPACE)),
                    workspace = StudioList(selected),
                ),
            limitations = StudioList(emptyList()),
            native = StudioList(emptyList()),
            lease = AcceptanceLease(document.header.revision, 0, 0),
            rotation = null,
            trigger = AcceptanceTrigger.USER_APPLY,
        )
    }

    private fun setupCommitToolWindow(component: JPanel) {
        val content =
            mockk<Content>(relaxed = true) {
                every { this@mockk.component } returns component
            }
        val contentManager =
            mockk<ContentManager>(relaxed = true) {
                every { contents } returns arrayOf(content)
            }
        every {
            toolWindowManager.getToolWindow("Commit")
        } returns toolWindowEx
        every {
            toolWindowEx.contentManager
        } returns contentManager
        every {
            toolWindowEx.component
        } returns component
        every {
            toolWindowEx.type
        } returns ToolWindowType.DOCKED
    }

    private fun mockCalculatorForDefaultMeasuredWidth() {
        mockkObject(AutoFitCalculator)
        every {
            AutoFitCalculator.measureTreeMaxRowWidth(any())
        } returns 280
        every {
            AutoFitCalculator.isJitterOnly(any(), any())
        } answers {
            val current = firstArg<Int>()
            val desired = secondArg<Int>()
            kotlin.math.abs(desired - current) <=
                AutoFitCalculator.JITTER_THRESHOLD
        }
        every {
            AutoFitCalculator.calculateDesiredWidth(
                any(),
                any(),
                any(),
            )
        } answers {
            val maxRow = firstArg<Int>()
            val maxW = secondArg<Int>()
            val minW = thirdArg<Int>()
            (maxRow + AutoFitCalculator.AUTOFIT_PADDING)
                .coerceAtMost(maxW)
                .coerceAtLeast(minW)
        }
    }
}
