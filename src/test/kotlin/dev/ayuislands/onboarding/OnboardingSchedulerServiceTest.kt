package dev.ayuislands.onboarding

import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingSchedulerServiceTest {
    @Test
    fun `only an interactive application can show a welcome tab`() {
        val application = mockk<Application>()
        val scheduler = OnboardingSchedulerService(mockk(), mockk())
        mockkStatic(ApplicationManager::class) {
            every { ApplicationManager.getApplication() } returns application
            every { application.isHeadlessEnvironment } returns false
            assertTrue(scheduler.canShowUi)

            every { application.isHeadlessEnvironment } returns true
            assertFalse(scheduler.canShowUi)
        }
    }
}
