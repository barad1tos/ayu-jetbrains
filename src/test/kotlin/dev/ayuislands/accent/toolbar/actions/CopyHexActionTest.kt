package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ide.CopyPasteManager
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.toolbar.stubToolbarStudio
import dev.ayuislands.studio.StudioApplicationLifetime
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CopyHexActionTest {
    private val clipboard = mockk<CopyPasteManager>(relaxed = true)
    private lateinit var studio: StudioApplicationLifetime

    @BeforeTest
    fun setUp() {
        val application = mockk<Application>()
        mockkStatic(ApplicationManager::class, CopyPasteManager::class)
        every { ApplicationManager.getApplication() } returns application
        every { CopyPasteManager.getInstance() } returns clipboard
        studio = stubToolbarStudio(application)
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `copy stays available in the free external switcher`() {
        val action = CopyHexAction()
        val event = newEvent()
        every { studio.quickSwitcherContext() } returns AccentContext.External
        assertEquals(ActionUpdateThread.BGT, action.getActionUpdateThread())
        action.update(event)
        assertTrue(event.presentation.isEnabledAndVisible)

        every { studio.quickSwitcherContext() } returns null
        action.update(event)
        assertFalse(event.presentation.isEnabledAndVisible)
    }

    @Test
    fun `each click copies the current confirmed hex`() {
        val action = CopyHexAction()
        val captured = mutableListOf<Transferable>()
        justRun { (clipboard::setContents)(capture(captured)) }
        every { studio.quickSwitcherAccent() } returns ResolvedAccent(AccentResolver.Source.GLOBAL, "#FFCC66")
        action.actionPerformed(newEvent())
        val pinned = ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, "#5CCFE6")
        every { studio.quickSwitcherAccent() } returns pinned
        action.actionPerformed(newEvent())

        assertEquals(listOf("#FFCC66", "#5CCFE6"), captured.map { it.getTransferData(DataFlavor.stringFlavor) })
    }

    @Test
    fun `copy leaves the clipboard untouched while the accent is unconfirmed`() {
        CopyHexAction().actionPerformed(newEvent())

        verify(exactly = 0) { (clipboard::setContents)(any()) }
    }

    private fun newEvent(): AnActionEvent =
        mockk<AnActionEvent>(relaxed = true) {
            every { presentation } returns Presentation()
        }
}
