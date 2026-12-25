package dev.ayuislands.accent.toolbar

import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.StudioApplicationLifetime
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.awt.event.MouseEvent
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class QuickSwitcherChipPinToggleTest {
    private lateinit var studio: StudioApplicationLifetime
    private var pinClicks = 0

    @BeforeTest
    fun setUp() {
        mockkObject(LicenseChecker)
        every { LicenseChecker.canEditPremiumSettings() } returns true
        val application = mockk<Application>()
        mockkStatic(ApplicationManager::class)
        every { ApplicationManager.getApplication() } returns application
        studio = stubToolbarStudio(application)
        pinClicks = 0
        every { studio.toggleQuickSwitcherPin(any()) } answers {
            pinClicks++
            null
        }
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `licensed inner click toggles the project pin through Studio`() {
        val chip = QuickSwitcherChipComponent()
        clickInnerIsland(chip)

        assertEquals(1, pinClicks)
        verify(exactly = 0) { studio.showQuickSwitcher(any()) }
    }

    @Test
    fun `inner click after entitlement loss opens the switcher`() {
        every { LicenseChecker.canEditPremiumSettings() } returns false
        assertInnerClickOpensSwitcher()
    }

    @Test
    fun `inner click on an external theme opens the switcher`() {
        every { studio.quickSwitcherContext() } returns AccentContext.External
        assertInnerClickOpensSwitcher()
    }

    @Test
    fun `chip refresh propagates platform and coroutine cancellation`() {
        for (failure in listOf(ProcessCanceledException(), CancellationException("refresh cancelled"))) {
            every { studio.quickSwitcherAccent() } throws failure
            val chip = QuickSwitcherChipComponent()

            assertSame(failure, assertFailsWith<RuntimeException> { chip.refreshFromFocusedProject() })
        }
    }

    private fun assertInnerClickOpensSwitcher() {
        val chip = QuickSwitcherChipComponent()
        clickInnerIsland(chip)

        verify(exactly = 1) { studio.showQuickSwitcher(chip) }
        assertEquals(0, pinClicks)
    }

    private fun clickInnerIsland(chip: QuickSwitcherChipComponent) {
        val center = JBUI.scale(QuickSwitcherChipComponent.CHIP_BOX_PX) / 2
        chip.dispatchEvent(
            MouseEvent(chip, MouseEvent.MOUSE_PRESSED, 0L, 0, center, center, 1, false, MouseEvent.BUTTON1),
        )
    }
}
