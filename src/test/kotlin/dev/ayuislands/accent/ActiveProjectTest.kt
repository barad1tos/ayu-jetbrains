package dev.ayuislands.accent

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.wm.WindowManager
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import java.awt.Window
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertSame

class ActiveProjectTest {
    @BeforeTest
    fun setUp() {
        mockkStatic(ProjectUtil::class, ProjectManager::class, WindowManager::class, IdeFocusManager::class)
        every { ProjectUtil.getActiveProject() } returns null
        val windows = mockk<WindowManager> { every { allProjectFrames } returns emptyArray() }
        every { WindowManager.getInstance() } returns windows
        val focus = mockk<IdeFocusManager> { every { lastFocusedFrame } returns null }
        every { IdeFocusManager.getGlobalInstance() } returns focus
    }

    @AfterTest
    fun tearDown() = unmockkAll()

    @Test
    fun `Studio marks an open project inactive without an active window`() =
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            val project = stubProject(isDefault = false, isDisposed = false)
            val key = StudioProjectKey("/open-project")
            val manager = mockk<ProjectManager>()
            every { manager.openProjects } returns arrayOf(project)
            every { ProjectManager.getInstance() } returns manager
            every { project.basePath } returns key.value
            every { project.name } returns "open-project"
            every { project.getUserData<Long>(any()) } returns null
            every { project.putUserData(any<Key<Long>>(), any<Long>()) } just Runs

            val targets = StudioPlatformTargets(EmptyCoroutineContext, io)
            val observed = runBlocking { targets.observe(StudioTarget.Project(key)) }
            assertEquals(TargetPresence.INACTIVE, observed.presence)
        }

    @Test
    fun `Settings follows the actual active window over remembered focus`() {
        val active = stubProject()
        every { ProjectUtil.getActiveProject() } returns active
        every { IdeFocusManager.getGlobalInstance().lastFocusedFrame } returns frame(stubProject())
        assertEquals(active, resolveFocusedProject())
    }

    @Test
    fun `only Settings falls back to remembered focus when the application is inactive`() {
        val remembered = stubProject()
        mockkStatic(SwingUtilities::class)
        every { WindowManager.getInstance().allProjectFrames } returns arrayOf(windowFrame(remembered, active = false))
        every { IdeFocusManager.getGlobalInstance().lastFocusedFrame } returns frame(remembered)
        assertNull(resolveActiveProject())
        assertEquals(remembered, resolveFocusedProject())
    }

    @Test
    fun `Settings skips disposed and default project frames`() {
        val open = stubProject()
        every { IdeFocusManager.getGlobalInstance().lastFocusedFrame } returns frame(stubProject(isDisposed = true))
        val manager = mockk<ProjectManager>()
        every { manager.openProjects } returns arrayOf(stubProject(isDefault = true), open)
        every { ProjectManager.getInstance() } returns manager
        assertEquals(open, resolveFocusedProject())
    }

    @Test
    fun `Settings can open for the only open project before a frame has remembered focus`() {
        val open = stubProject()
        val manager = mockk<ProjectManager>()
        every { manager.openProjects } returns arrayOf(open)
        every { ProjectManager.getInstance() } returns manager

        assertEquals(open, resolveFocusedProject())

        every { IdeFocusManager.getGlobalInstance().lastFocusedFrame } returns frame(null)
        assertEquals(open, resolveFocusedProject())
    }

    @Test
    fun `the active OS window wins over the project remembered by Settings`() {
        val active = stubProject()
        val inactive = stubProject()
        mockkStatic(SwingUtilities::class)
        every { SwingUtilities.getWindowAncestor(any()) } returns null
        every { ProjectUtil.getActiveProject() } returns stubProject(isDisposed = true)
        every { IdeFocusManager.getGlobalInstance().lastFocusedFrame } returns frame(inactive)
        every { WindowManager.getInstance().allProjectFrames } returns
            arrayOf(
                frame(null),
                frame(stubProject(isDisposed = true)),
                frame(stubProject()),
                windowFrame(inactive, active = false),
                windowFrame(active, active = true),
            )

        assertEquals(active, resolveActiveProject())
        assertEquals(active, resolveFocusedProject())
    }

    @Test
    fun `losing an IDE frame during close keeps focus on the remaining active window`() {
        val active = stubProject()
        mockkStatic(SwingUtilities::class)
        val closingFrame = mockk<IdeFrame> { every { project } throws IllegalStateException("The project closed") }
        val detachedFrame =
            frame(stubProject()).apply {
                every { component } throws IllegalStateException("The component detached")
            }
        every { WindowManager.getInstance().allProjectFrames } returns
            arrayOf(closingFrame, detachedFrame, windowFrame(active, active = true))

        assertEquals(active, resolveActiveProject())
    }

    @Test
    fun `cancelled frame lookup never falls back to a remembered project`() {
        val remembered = frame(stubProject())
        every { IdeFocusManager.getGlobalInstance().lastFocusedFrame } returns remembered
        for (cancellation in listOf(ProcessCanceledException(), CancellationException())) {
            val cancelled = mockk<IdeFrame> { every { project } throws cancellation }
            every { WindowManager.getInstance().allProjectFrames } returns arrayOf(cancelled)

            assertSame(cancellation, assertFails { resolveFocusedProject() })
        }
    }

    @Test
    fun `Settings can use remembered focus before the window service is available`() {
        val remembered = stubProject()
        every { WindowManager.getInstance() } returns null
        every { IdeFocusManager.getGlobalInstance().lastFocusedFrame } returns frame(remembered)

        assertNull(resolveActiveProject())
        assertEquals(remembered, resolveFocusedProject())
    }

    private fun windowFrame(
        project: Project,
        active: Boolean,
    ): IdeFrame {
        val panel = JPanel()
        val window = mockk<Window> { every { isActive } returns active }
        every { SwingUtilities.getWindowAncestor(panel) } returns window
        return frame(project, panel)
    }

    private fun frame(
        project: Project?,
        component: JComponent = JPanel(),
    ): IdeFrame =
        mockk {
            every { this@mockk.project } returns project
            every { this@mockk.component } returns component
        }

    private fun stubProject(
        isDefault: Boolean = false,
        isDisposed: Boolean = false,
    ): Project =
        mockk {
            every { this@mockk.isDefault } returns isDefault
            every { this@mockk.isDisposed } returns isDisposed
            every { this@mockk.name } returns "Project"
        }
}
