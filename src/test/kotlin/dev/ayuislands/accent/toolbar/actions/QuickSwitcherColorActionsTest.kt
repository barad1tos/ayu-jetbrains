package dev.ayuislands.accent.toolbar.actions

import com.intellij.ide.actions.ActionsCollector
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionManagerEx
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.color.AccentHsl
import dev.ayuislands.accent.toolbar.stubToolbarStudio
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.studio.StudioApplicationLifetime
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.fields.observeEntitlement
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class QuickSwitcherColorActionsTest {
    private val context = AccentContext.Ayu(AyuVariant.MIRAGE)
    private val initial = AccentHex.unsafeOf("#789ABC")
    private val command = slot<(AccentContext, AccentHex?) -> AccentHex?>()
    private val actionManager = mockk<ActionManagerEx>()
    private val project = mockk<Project>()
    private lateinit var studio: StudioApplicationLifetime

    @BeforeTest
    fun setUp() {
        val application = mockk<Application>()
        mockkStatic(ApplicationManager::class)
        every { ApplicationManager.getApplication() } returns application
        every { application.isDispatchThread } returns false
        every { application.getService(ActionsCollector::class.java) } returns mockk(relaxed = true)
        val dumbService = mockk<DumbService>()
        every { dumbService.isDumb } returns false
        every { project.getService(DumbService::class.java) } returns dumbService
        every { actionManager.performWithActionCallbacks(any(), any(), any()) } answers { thirdArg<Runnable>().run() }
        studio = stubToolbarStudio(application)
        justRun { studio.changeQuickSwitcherAccent(capture(command)) }
        mockkObject(LicenseChecker, ContrastAwareColorGenerator)
        every { LicenseChecker.canEditPremiumSettings() } returns true
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `menu lightness actions use the accepted color`() {
        val event = newEvent()
        ActionUtil.performActionDumbAwareWithCallbacks(LighterAccentAction(), event)
        assertEquals(AccentHsl.lighten(initial), command.captured(context, initial))
        assertNull(command.captured(context, null))

        ActionUtil.performActionDumbAwareWithCallbacks(DarkerAccentAction(), event)
        assertEquals(AccentHsl.darken(initial), command.captured(AccentContext.External, initial))
        verify(exactly = 2) { studio.changeQuickSwitcherAccent(any()) }
    }

    @Test
    fun `random uses the accepted variant and the external default palette`() {
        every { ContrastAwareColorGenerator.generate(AyuVariant.DARK) } returns "#5CCFE6"
        every { ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE) } returns "#DFBFFF"
        ActionUtil.performActionDumbAwareWithCallbacks(RandomAccentAction(), newEvent())

        assertEquals("#5CCFE6", command.captured(AccentContext.Ayu(AyuVariant.DARK), null)?.value)
        assertEquals("#DFBFFF", command.captured(AccentContext.External, null)?.value)
    }

    @Test
    fun `failed color generation preserves the accepted accent and propagates cancellation`() {
        ActionUtil.performActionDumbAwareWithCallbacks(RandomAccentAction(), newEvent())
        every { ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE) } throws IllegalStateException("unavailable")
        assertNull(command.captured(context, initial))

        val cancelled = ProcessCanceledException()
        every { ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE) } throws cancelled
        assertSame(cancelled, assertFailsWith<ProcessCanceledException> { command.captured(context, initial) })
    }

    @Test
    fun `popup lightness writes through its captured accent access`() {
        val writes = mutableListOf<AccentHex>()
        val captured = QuickSwitcherAccentAccess({ context }, { initial }) { writes.add(it) }

        ActionUtil.performActionDumbAwareWithCallbacks(LighterAccentAction(captured), newEvent())
        ActionUtil.performActionDumbAwareWithCallbacks(DarkerAccentAction(captured), newEvent())

        assertEquals(listOf(AccentHsl.lighten(initial), AccentHsl.darken(initial)), writes)
        verify(exactly = 0) { studio.changeQuickSwitcherAccent(any()) }
    }

    @Test
    fun `a retained appearance does not authorize a new premium action during a license check`() {
        val initial = catalogTestDocument()
        val accepted = initial.copy(runtime = initial.runtime.observeEntitlement(true, 1_000L))
        every { studio.platform.studio.confirmedDocument() } returns accepted
        every { LicenseChecker.canEditPremiumSettings() } answers { callOriginal() }
        every { LicenseChecker.isLicensed() } returns null

        assertTrue(LicenseChecker.isLicensedOrGrace())
        val action = LighterAccentAction()
        val event = newEvent()
        ActionUtil.performDumbAwareUpdate(action, event, false)
        assertFalse(event.presentation.isEnabledAndVisible)
        ActionUtil.performActionDumbAwareWithCallbacks(action, event)
        verify(exactly = 0) { studio.changeQuickSwitcherAccent(any()) }
    }

    @Test
    fun `color actions require a visible switcher and valid entitlement`() {
        val actions = listOf(LighterAccentAction(), DarkerAccentAction(), RandomAccentAction())
        for (action in actions) {
            val event = newEvent()
            every { LicenseChecker.canEditPremiumSettings() } returns true
            every { studio.quickSwitcherContext() } returns AccentContext.External
            assertEquals(ActionUpdateThread.BGT, action.actionUpdateThread)
            ActionUtil.performDumbAwareUpdate(action, event, false)
            assertTrue(event.presentation.isEnabledAndVisible)

            every { studio.quickSwitcherContext() } returns null
            ActionUtil.performDumbAwareUpdate(action, event, false)
            assertFalse(event.presentation.isEnabledAndVisible)

            every { studio.quickSwitcherContext() } returns AccentContext.External
            every { LicenseChecker.canEditPremiumSettings() } returns false
            ActionUtil.performDumbAwareUpdate(action, event, false)
            ActionUtil.performActionDumbAwareWithCallbacks(action, event)
            assertFalse(event.presentation.isEnabledAndVisible)
        }
        verify(exactly = 0) { studio.changeQuickSwitcherAccent(any()) }
    }

    private fun newEvent(): AnActionEvent {
        val event = mockk<AnActionEvent>(relaxed = true)
        every { event.presentation } returns Presentation()
        every { event.actionManager } returns actionManager
        every { event.project } returns project
        return event
    }
}
