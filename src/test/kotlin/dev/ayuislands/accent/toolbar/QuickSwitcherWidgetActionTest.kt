package dev.ayuislands.accent.toolbar

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.studio.StudioApplicationLifetime
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkAll
import io.mockk.verify
import javax.swing.JLabel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class QuickSwitcherWidgetActionTest {
    private val action = QuickSwitcherWidgetAction()
    private lateinit var studio: StudioApplicationLifetime

    @BeforeTest
    fun setUp() {
        val application = mockk<Application>()
        mockkStatic(ApplicationManager::class)
        every { ApplicationManager.getApplication() } returns application
        studio = stubToolbarStudio(application)
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `action updates on a background thread`() {
        assertEquals(ActionUpdateThread.BGT, action.getActionUpdateThread())
    }

    @Test
    fun `toolbar visibility uses the accepted Ayu or external widget context`() {
        val presentation = Presentation()
        val event = mockk<AnActionEvent>()
        every { event.presentation } returns presentation
        action.update(event)
        assertTrue(presentation.isEnabledAndVisible)

        every { studio.quickSwitcherContext() } returns AccentContext.External
        action.update(event)
        assertTrue(presentation.isEnabledAndVisible)

        every { studio.quickSwitcherContext() } returns null
        action.update(event)
        assertFalse(presentation.isEnabledAndVisible)
    }

    @Test
    fun `custom component is the switcher chip`() {
        assertIs<QuickSwitcherChipComponent>(action.createCustomComponent(Presentation(), "MainToolbarRight"))
    }

    @Test
    fun `updating a chip refreshes the accepted accent`() {
        val chip = spyk(QuickSwitcherChipComponent())
        justRun { chip.refreshFromFocusedProject() }

        action.updateCustomComponent(chip, Presentation())
        action.updateCustomComponent(JLabel(), Presentation())

        verify(exactly = 1) { chip.refreshFromFocusedProject() }
    }
}
