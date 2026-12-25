package dev.ayuislands

import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains

class UpdateNotifierTest {
    private val project = mockk<Project>(relaxed = true)
    private val manager = mockk<NotificationGroupManager>()

    @BeforeTest
    fun setUp() {
        mockkStatic(NotificationGroupManager::class)
        every { NotificationGroupManager.getInstance() } returns manager
    }

    @AfterTest
    fun tearDown() {
        unmockkStatic(NotificationGroupManager::class)
    }

    @Test
    fun `2_8 release notification summarizes user-facing changes`() {
        val body = showReleaseNotes("2.8.0")
        assertContains(body, "[Paid] External chrome tint")
        assertContains(body, "[Paid] Typing-responsive ECG glow")
        assertContains(body, "[Free] New-setting wayfinding")
        assertContains(body, "[Fix] Commit panel accessibility")
    }

    @Test
    fun `2_8_5 balloon lists release fixes`() {
        val body = showReleaseNotes("2.8.5")
        assertContains(body, "[Fix] Glow stays smooth")
        assertContains(body, "[Fix] Startup refreshes")
        assertContains(body, "[Fix] Translucent diff and caret backgrounds")
    }

    @Test
    fun `2_8_6 balloon lists waveform containment fix`() {
        val body = showReleaseNotes("2.8.6")
        assertContains(body, "[Fix] Chaotic ECG traces stay inside their editor and tool-window islands")
    }

    @Test
    fun `2_8_7 balloon lists syntax and rendering changes`() {
        val body = showReleaseNotes("2.8.7")
        assertContains(body, "[Paid] Custom syntax tuning follows the active language")
        assertContains(body, "[Paid] Individual syntax primitives can add Bold, Italic, or both")
        assertContains(body, "[Fix] Ayu starts reliably in IntelliJ Platform 2025.1 IDEs")
        assertContains(body, "[Fix] Retina preview and Glow buffers keep logical-pixel sizing")
    }

    @Test
    fun `2_8_8 balloon lists font, preview and accent fixes`() {
        val body = showReleaseNotes("2.8.8")
        assertContains(body, "[Fix] Reapply a font preset to a color scheme without changing its options")
        assertContains(body, "[Fix] Font presets keep your personal editor and console settings")
        assertContains(body, "[Fix] Syntax preview Cancel keeps color edits made elsewhere")
        assertContains(body, "[Fix] Returning to a project restores its accent after an interrupted change")
        assertContains(body, "[Fix] Interrupted accent changes no longer leave colors half-applied")
        assertContains(body, "[Fix] Glow focus borders and macOS appearance detection behave reliably")
    }

    @Test
    fun `a version without release notes does not post a balloon`() {
        UpdateNotifier.showBalloon(project, "9.9.9")

        verify(exactly = 0) { manager.getNotificationGroup(any()) }
    }

    private fun showReleaseNotes(version: String): String {
        val notification = mockk<Notification>(relaxed = true)
        val group = mockk<NotificationGroup>()
        val body = slot<String>()
        every { manager.getNotificationGroup("Ayu Islands") } returns group
        every {
            group.createNotification("Ayu Islands updated to $version", capture(body), NotificationType.INFORMATION)
        } returns notification

        UpdateNotifier.showBalloon(project, version)

        verify(exactly = 1) { notification.notify(project) }
        return body.captured
    }
}
