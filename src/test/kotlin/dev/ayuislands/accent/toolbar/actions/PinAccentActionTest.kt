package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.StudioApplicationLifetime
import dev.ayuislands.studio.StudioService
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PinAccentActionTest {
    private val studio = mockk<StudioApplicationLifetime>(relaxed = true)
    private val ayuContext = AccentContext.Ayu(AyuVariant.MIRAGE)
    private var pinRequests = 0

    @BeforeTest
    fun setUp() {
        mockkObject(AccentContext.Companion, LicenseChecker)
        every { AccentContext.detect() } returns ayuContext
        every { LicenseChecker.canEditPremiumSettings() } returns true
        mockkStatic(ApplicationManager::class)
        val application = mockk<Application>()
        val service = mockk<StudioService>()
        every { service.application } returns studio
        every { studio.pinQuickSwitcherAccent() } answers {
            pinRequests++
            null
        }
        every { ApplicationManager.getApplication() } returns application
        every { application.getService(StudioService::class.java) } returns service
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `action updates on a background thread`() {
        assertEquals(ActionUpdateThread.BGT, PinAccentAction().getActionUpdateThread())
    }

    @Test
    fun `update and invocation require an Ayu theme and valid entitlement`() {
        val action = PinAccentAction()
        val event = newEvent()
        action.update(event)
        assertTrue(event.presentation.isEnabledAndVisible)

        every { AccentContext.detect() } returns AccentContext.External
        action.update(event)
        action.actionPerformed(event)
        assertFalse(event.presentation.isEnabledAndVisible)

        every { AccentContext.detect() } returns ayuContext
        every { LicenseChecker.canEditPremiumSettings() } returns false
        action.update(event)
        action.actionPerformed(event)
        assertFalse(event.presentation.isEnabledAndVisible)
        assertEquals(0, pinRequests)
    }

    @Test
    fun `menu pin submits through Studio without a legacy write`() {
        PinAccentAction().actionPerformed(newEvent())

        assertEquals(1, pinRequests)
    }

    @Test
    fun `popup pin submits through its captured session`() {
        var submissions = 0
        PinAccentAction { submissions++ }.actionPerformed(newEvent())

        assertEquals(1, submissions)
        assertEquals(0, pinRequests)
    }

    private fun newEvent(): AnActionEvent =
        mockk<AnActionEvent>(relaxed = true) {
            every { presentation } returns Presentation()
        }
}
