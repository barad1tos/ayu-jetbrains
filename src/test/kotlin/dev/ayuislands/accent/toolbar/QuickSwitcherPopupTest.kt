package dev.ayuislands.accent.toolbar

import com.intellij.ide.ui.LafManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.ui.popup.ComponentPopupBuilder
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.ui.SimpleColoredComponent
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentApplyOutcome
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.accent.AccentResolutionStep
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.StepOutcome
import dev.ayuislands.accent.color.AccentHsl
import dev.ayuislands.accent.toolbar.actions.CopyHexAction
import dev.ayuislands.accent.toolbar.actions.DarkerAccentAction
import dev.ayuislands.accent.toolbar.actions.LighterAccentAction
import dev.ayuislands.accent.toolbar.actions.PinAccentAction
import dev.ayuislands.accent.toolbar.actions.RandomAccentAction
import dev.ayuislands.accent.toolbar.popup.IconPillButton
import dev.ayuislands.accent.toolbar.popup.IslandsUiPill
import dev.ayuislands.accent.toolbar.popup.PopupSwatch
import dev.ayuislands.accent.toolbar.popup.SegmentedControl
import dev.ayuislands.accent.toolbar.popup.ToggleTile
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.ProfileReference
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.SettlementProblem
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioGlowProjection
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioQuickToggle
import dev.ayuislands.studio.session.Submission
import io.mockk.CapturingSlot
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.awt.Component
import java.awt.Container
import java.awt.datatransfer.DataFlavor
import java.awt.event.MouseEvent
import javax.swing.AbstractButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Locks the popup smoke contract:
 *   - early-return when `AyuVariant.detect() == null` (non-Ayu belt-and-braces),
 *   - the exact six-flag builder combination required by the JBPopup contract.
 *
 * Does NOT exercise variant/accent grid wiring — those have their own tests; this
 * file only verifies the popup envelope.
 */
class QuickSwitcherPopupTest {
    private val edt =
        object : CoroutineDispatcher() {
            override fun isDispatchNeeded(context: CoroutineContext): Boolean = !SwingUtilities.isEventDispatchThread()

            override fun dispatch(
                context: CoroutineContext,
                block: Runnable,
            ) = SwingUtilities.invokeLater(block)
        }

    @AfterTest
    fun tearDown() {
        SwingUtilities.invokeAndWait { QuickSwitcherPopup.closeOpenPopups() }
        unmockkAll()
    }

    @Test
    fun `cancelled readback preserves the accepted popup change`(): Unit =
        runBlocking {
            mockkStatic(ApplicationManager::class)
            every { ApplicationManager.getApplication() } returns mockk(relaxed = true)
            val document = catalogTestDocument()
            val coordinator = mockk<StudioApplyCoordinator>()
            coEvery { coordinator.submit(any(), any()) } coAnswers {
                val work = firstArg<ApplyRequest>().session.work
                val current = document.currents.global.copy(appearance = work.drafts.single().appearance)
                val saved = document.copy(currents = document.currents.copy(global = current))
                Submission.Admitted(ApplyExecution(ApplySettlement.Accepted(saved), failure = null))
            }
            coEvery { coordinator.acknowledge(any()) } returns true
            val target = TargetObservation(StudioTarget.Global, 1, TargetPresence.ACTIVE)
            val session =
                StudioQuickSwitcherSession.open(document, target, coordinator) { confirmed ->
                    if (confirmed != document) {
                        throw CancellationException("Accent readback interrupted")
                    }
                    { polyglotFallbackChain() }
                }
            val next = !session.toggleSelected(StudioQuickToggle.GLOW)

            assertFailsWith<CancellationException> { session.setToggle(StudioQuickToggle.GLOW, next) }

            assertEquals(next, session.toggleSelected(StudioQuickToggle.GLOW))
            assertNull(session.confirmedAccent(AccentContext.Ayu(AyuVariant.MIRAGE)))
        }

    @Test
    fun `show is a no-op when AyuVariant detect returns null`() {
        mockkObject(AyuVariant.Companion)
        every { AyuVariant.detect() } returns null
        mockkObject(AccentContext.Companion)
        every { AccentContext.detectQuickSwitcher() } returns null
        mockkStatic(JBPopupFactory::class)
        val factory = mockk<JBPopupFactory>(relaxed = true)
        every { JBPopupFactory.getInstance() } returns factory
        mockkStatic(ApplicationManager::class)
        every { ApplicationManager.getApplication() } returns mockk(relaxed = true)

        QuickSwitcherPopup.show(JLabel())

        verify(exactly = 0) { factory.createComponentPopupBuilder(any(), any()) }
    }

    @Test
    fun `show builds the popup with the exact six-flag JBPopup builder combo`() {
        stubPopupBodyDependencies()
        val (builder, popup) = stubPopupBuilder()

        QuickSwitcherPopup.show(JLabel())

        verify(exactly = 1) { builder.setRequestFocus(true) }
        verify(exactly = 1) { builder.setCancelOnClickOutside(true) }
        verify(exactly = 1) { builder.setCancelOnWindowDeactivation(false) }
        verify(exactly = 1) { builder.setMovable(false) }
        verify(exactly = 1) { builder.setResizable(false) }
        verify(exactly = 1) { builder.setCancelKeyEnabled(true) }
        verify(exactly = 1) { popup.showUnderneathOf(any()) }
    }

    @Test
    fun `show builds popup in external quick-switcher context`() {
        stubPopupBodyDependencies(
            context = AccentContext.External,
            detectedVariant = null,
        )
        val (_, popup) = stubPopupBuilder()

        QuickSwitcherPopup.show(JLabel())

        verify(exactly = 1) { popup.showUnderneathOf(any()) }
    }

    @Test
    fun `show renders accent diagnostics inline in popup content`() {
        val chain = polyglotFallbackChain()
        stubPopupBodyDependencies(chain = chain)
        val contentSlot = slot<JComponent>()
        stubPopupBuilder(contentSlot)

        QuickSwitcherPopup.show(JLabel())

        verify(exactly = 1) {
            AccentResolver.resolveChain(
                null,
                any<AccentContext>(),
            )
        }
        val texts = contentSlot.captured.visibleTexts()
        assertTrue(texts.contains("Show resolution chain..."))
    }

    @Test
    fun `the Free popup offers saved profiles in catalog order without activating them when browsing`() {
        val context = AccentContext.Ayu(AyuVariant.MIRAGE)
        stubPopupBodyDependencies()
        every { AccentContext.detectQuickSwitcher() } returns null
        mockkStatic(CopyPasteManager::class)
        val clipboard = mockk<CopyPasteManager>(relaxed = true)
        every { CopyPasteManager.getInstance() } returns clipboard
        val contentSlot = slot<JComponent>()
        val (_, popup) = stubPopupBuilder(contentSlot)
        val listener = slot<JBPopupListener>()
        every { popup.addListener(capture(listener)) } just Runs
        val initial = catalogTestDocument()
        val factory = initial.catalog.first()
        val custom = assertIs<ProfileDefinition.User>(initial.catalog.last()).copy(name = factory.name)
        val document = initial.copy(catalog = StudioList(initial.catalog.dropLast(1) + custom))
        val current = document.currents.global.copy(source = ProfileReference(custom.id, 1))
        val accent = polyglotFallbackChain()
        var readbackAvailable = true
        val profiles =
            StudioQuickSwitcherSession(
                document.copy(currents = document.currents.copy(global = current)),
                TargetObservation(StudioTarget.Global, 1, TargetPresence.ACTIVE),
                mockk(),
                readAccent = { _, _, _ -> accent.takeIf { readbackAvailable } },
            )
        val scope =
            object : CoroutineScope {
                override val coroutineContext: CoroutineContext
                    get() = error("Browsing must not start an activation")
            }

        SwingUtilities.invokeAndWait {
            val section =
                QuickSwitcherProfilesSection(profiles, scope, currentContext = { context }) {
                    error("Nothing selected for review")
                }
            QuickSwitcherPopup.showStudio(JLabel(), context, section, licensed = false)
            val content = contentSlot.captured
            val picker = assertIs<JComboBox<ProfileDefinition>>(content.descendants().single { it is JComboBox<*> })
            assertEquals(document.catalog.toList(), List(picker.itemCount, picker::getItemAt))
            assertEquals(custom, picker.selectedItem)
            assertEquals(factory.name + " · Built-in", profileLabel(picker, 0))
            assertEquals(custom.name + " · " + custom.id.value, profileLabel(picker, picker.itemCount - 1))
            picker.selectedIndex = 0
            assertTrue("Activate" in content.visibleTexts())
            assertTrue("PROFILE" in content.visibleTexts())
            assertTrue("Follow system accent" in content.visibleTexts())
            assertTrue("Glow" !in content.visibleTexts())
            assertEquals(listOf("CopyHexAction"), content.actionTypes())
            val copy = content.descendants().filterIsInstance<IconPillButton>().single()
            val event = mockk<AnActionEvent>(relaxed = true)
            every { event.presentation } returns Presentation()
            val copyHex = assertIs<CopyHexAction>(copy.action)
            copyHex.update(event)
            assertTrue(event.presentation.isEnabledAndVisible)
            copyHex.actionPerformed(event)
            readbackAvailable = false
            copyHex.actionPerformed(event)
            verify(exactly = 1) {
                (clipboard::setContents)(match { it.getTransferData(DataFlavor.stringFlavor) == accent.winner.hex })
            }
            verify(exactly = 1) { (clipboard::setContents)(any()) }
            verify(exactly = 0) { AccentResolver.resolve(any(), any<AccentContext>()) }
            listener.captured.onClosed(mockk(relaxed = true))
            val activate = content.descendants().filterIsInstance<AbstractButton>().single { it.text == "Activate" }
            assertFalse(activate.isEnabled)
        }
    }

    private fun profileLabel(
        picker: JComboBox<ProfileDefinition>,
        index: Int,
    ): String {
        val component =
            picker.renderer.getListCellRendererComponent(
                JList(),
                picker.getItemAt(index),
                index,
                false,
                false,
            )
        return assertIs<SimpleColoredComponent>(component).iterator().asSequence().joinToString("")
    }

    @Test
    fun `the Studio popup swatch and premium controls submit scoped edits through Apply`() {
        val context = AccentContext.Ayu(AyuVariant.MIRAGE)
        var currentContext: AccentContext? = context
        stubPopupBodyDependencies(licensed = true)
        every { AccentContext.detectQuickSwitcher() } returns null
        every { AccentContext.isQuickSwitcherActive() } returns false
        every { AccentApplicator.applyFromHexString(any()) } answers { AccentApplyOutcome.Rejected(firstArg()) }
        val generatedAccent = "#5CCFE6"
        mockkObject(ContrastAwareColorGenerator)
        every { ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE) } returns generatedAccent
        val content = slot<JComponent>()
        stubPopupBuilder(content)
        val document = catalogTestDocument()
        val request = slot<ApplyRequest>()
        val coordinator = mockk<StudioApplyCoordinator>()
        var holdApply = false
        val allowApply = CompletableDeferred<Unit>()
        coEvery { coordinator.submit(capture(request), any()) } coAnswers {
            val work = request.captured.session.work
            if (holdApply) allowApply.await()
            val current = document.currents.global.copy(appearance = work.drafts.single().appearance)
            val accepted = document.copy(currents = document.currents.copy(global = current))
            Submission.Admitted(ApplyExecution(ApplySettlement.Accepted(accepted), failure = null))
        }
        coEvery { coordinator.acknowledge(any()) } returns true
        val popup =
            StudioQuickSwitcherSession(
                document,
                TargetObservation(StudioTarget.Global, 7, TargetPresence.ACTIVE),
                coordinator,
                readAccent = { accepted, target, observedContext ->
                    assertEquals(TargetObservation(StudioTarget.Global, 7, TargetPresence.ACTIVE), target)
                    assertEquals(context, observedContext)
                    val hex = StudioAccentEditing.sample(accepted.currents.global.appearance, AyuVariant.MIRAGE).value
                    val step =
                        AccentResolutionStep(AccentResolver.Source.GLOBAL, hex, StepOutcome.WON, "Accepted accent")
                    AccentResolutionChain(listOf(step), step, null)
                },
            )
        val scope = CoroutineScope(edt)
        lateinit var swatch: PopupSwatch
        lateinit var glow: ToggleTile
        lateinit var random: RandomAccentAction
        var initialGlow = false
        try {
            SwingUtilities.invokeAndWait {
                val profiles = QuickSwitcherProfilesSection(popup, scope, currentContext = { currentContext }) {}
                QuickSwitcherPopup.showStudio(JLabel(), context, profiles, licensed = true)
                val current = StudioAccentEditing.sample(document.currents.global.appearance, AyuVariant.MIRAGE)
                swatch =
                    content.captured
                        .descendants()
                        .filterIsInstance<PopupSwatch>()
                        .first { it.hex != current && !it.selected }
                swatch.setSize(36, 24)
                swatch.dispatchEvent(MouseEvent(swatch, MouseEvent.MOUSE_PRESSED, 0, 0, 4, 4, 1, false))
                swatch.dispatchEvent(MouseEvent(swatch, MouseEvent.MOUSE_RELEASED, 0, 0, 4, 4, 1, false))

                assertTrue(request.isCaptured, "The swatch should submit through the shared Apply coordinator")
                val submitted = request.captured
                assertEquals(ApplyOrigin.QUICK_SWITCHER, submitted.origin)
                assertEquals(7L, submitted.targetGeneration)
                val draft =
                    submitted.session.work.drafts
                        .single()
                assertEquals(swatch.hex, StudioAccentEditing.sample(draft.appearance, AyuVariant.MIRAGE))
                verify(exactly = 0) { AccentApplicator.applyFromHexString(any()) }
            }
            SwingUtilities.invokeAndWait {
                assertTrue(swatch.selected, "The confirmed accent must replace the legacy swatch selection")
                glow =
                    content.captured
                        .descendants()
                        .filterIsInstance<ToggleTile>()
                        .single { "Glow" in it.visibleTexts() }
                initialGlow = glow.toggleSwitch.isSelected
                holdApply = true
                glow.toggleSwitch.flip()
                val draft =
                    request.captured.session.work.drafts
                        .single()
                assertEquals(!initialGlow, StudioGlowProjection.settings(draft.appearance).enabled)
                assertEquals(initialGlow, glow.toggleSwitch.isSelected, "The indicator waits for Apply")
                assertFalse(glow.isEnabled)
                assertFalse(glow.toggleSwitch.isEnabled)
                holdApply = false
                allowApply.complete(Unit)
            }
            SwingUtilities.invokeAndWait {
                assertEquals(!initialGlow, glow.toggleSwitch.isSelected)
                val event = mockk<AnActionEvent>(relaxed = true)
                every { event.presentation } returns Presentation()
                val actions =
                    content.captured
                        .descendants()
                        .filterIsInstance<IconPillButton>()
                        .map { it.action }
                val darker = actions.filterIsInstance<DarkerAccentAction>().single()
                darker.update(event)
                assertTrue(event.presentation.isEnabledAndVisible, "Darker uses the Studio context")
                val lighter = actions.filterIsInstance<LighterAccentAction>().single()
                lighter.update(event)
                assertTrue(event.presentation.isEnabledAndVisible, "Lighter uses the Studio context")
                lighter.actionPerformed(event)
                val updated =
                    request.captured.session.work.drafts
                        .single()
                        .appearance
                assertEquals(AccentHsl.lighten(swatch.hex), StudioAccentEditing.sample(updated, AyuVariant.MIRAGE))
                random = actions.filterIsInstance<RandomAccentAction>().single()
                random.update(event)
                assertTrue(event.presentation.isEnabledAndVisible, "Random uses the Studio context")
            }
            SwingUtilities.invokeAndWait {
                random.actionPerformed(mockk(relaxed = true))
                val randomized =
                    request.captured.session.work.drafts
                        .single()
                        .appearance
                assertEquals(generatedAccent, StudioAccentEditing.sample(randomized, AyuVariant.MIRAGE).value)
            }
            SwingUtilities.invokeAndWait {
                currentContext = AccentContext.Ayu(AyuVariant.DARK)
                random.actionPerformed(mockk(relaxed = true))
                coVerify(exactly = 4) { coordinator.submit(any(), any()) }
                verify(exactly = 1) { ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE) }
                verify(exactly = 0) { AccentContext.detectQuickSwitcher() }
                verify(exactly = 0) { AccentContext.isQuickSwitcherActive() }
                verify(exactly = 0) { AccentApplicator.resolveFocusedProject() }
                verify(exactly = 0) { AccentApplicator.applyFromHexString(any()) }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the Studio popup pins the displayed accent only while licensed`() {
        val context = AccentContext.Ayu(AyuVariant.MIRAGE)
        val chain = polyglotFallbackChain()
        stubPopupBodyDependencies(context = context, chain = chain, licensed = true)
        every { AccentContext.detect() } returns null
        val content = slot<JComponent>()
        stubPopupBuilder(content)
        val initial = catalogTestDocument()
        val key = StudioProjectKey("/workspace/project")
        val project = StudioProjectRecord(key, "Project", initial.currents.global)
        val document = initial.copy(currents = initial.currents.copy(projects = StudioList(listOf(project))))
        val target = StudioTarget.Project(key)
        val request = slot<ApplyRequest>()
        val coordinator = mockk<StudioApplyCoordinator>()
        coEvery { coordinator.submit(capture(request), any()) } returns Submission.NoChanges
        coEvery { coordinator.acknowledge(any()) } returns true
        val observation = TargetObservation(target, 7, TargetPresence.ACTIVE)
        var readbackAvailable = false
        val popup =
            StudioQuickSwitcherSession(document, observation, coordinator) { _, _, _ ->
                check(readbackAvailable) { "Accent could not be observed" }
                chain
            }
        val scope = CoroutineScope(edt)
        try {
            SwingUtilities.invokeAndWait {
                fun showPin(): IconPillButton {
                    val profiles = QuickSwitcherProfilesSection(popup, scope, currentContext = { context }) {}
                    QuickSwitcherPopup.showStudio(JLabel(), context, profiles, licensed = true)
                    assertEquals(
                        listOf(
                            "PinAccentAction",
                            "RandomAccentAction",
                            "LighterAccentAction",
                            "DarkerAccentAction",
                            "CopyHexAction",
                        ),
                        content.captured.actionTypes(),
                    )
                    assertFalse("More…" in content.captured.visibleTexts())
                    assertTrue("Glow" in content.captured.visibleTexts())
                    return content.captured
                        .descendants()
                        .filterIsInstance<IconPillButton>()
                        .single { it.action is PinAccentAction }
                }
                val unavailable = showPin()
                assertFalse(unavailable.isEnabled)
                assertIs<PinAccentAction>(unavailable.action).actionPerformed(mockk(relaxed = true))
                assertFalse(request.isCaptured)

                readbackAvailable = true
                val pill = showPin()
                assertTrue(pill.isEnabled)
                val action = assertIs<PinAccentAction>(pill.action)
                val event = mockk<AnActionEvent>(relaxed = true)
                every { event.presentation } returns Presentation()
                action.update(event)
                assertTrue(event.presentation.isEnabledAndVisible)
                every { LicenseChecker.isLicensedOrGrace() } returns false
                action.actionPerformed(mockk(relaxed = true))
                assertFalse(request.isCaptured)
                every { LicenseChecker.isLicensedOrGrace() } returns true
                action.actionPerformed(mockk(relaxed = true))

                val submitted = request.captured
                assertEquals(target, submitted.session.target)
                assertEquals(7L, submitted.targetGeneration)
                val edits =
                    submitted.session.work.shared
                        .filterIsInstance<SharedIntent.Field>()
                val colors = edits.single { it.after.key.name == "projectAccents" }
                val names = edits.single { it.after.key.name == "projectDisplayNames" }
                val entries = assertIs<RawValue.OrderedMap>(colors.after.value).entries
                val pin = entries.single { it.key == key.value }
                assertEquals(RawValue.Text(requireNotNull(chain.winner.hex)), pin.value)
                val projectNames = assertIs<RawValue.OrderedMap>(names.after.value).entries
                assertEquals(RawValue.Text(project.displayName), projectNames.single { it.key == key.value }.value)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `show preserves free controls and replaces premium controls with one locked block`() {
        stubPopupBodyDependencies(licensed = true)
        val licensedContent = slot<JComponent>()
        stubPopupBuilder(licensedContent)

        QuickSwitcherPopup.show(JLabel())

        val licensedTexts = licensedContent.captured.visibleTexts()
        assertTrue(licensedTexts.containsAll(listOf("TOGGLES", "ACTIONS", "Follow system accent")))
        assertFalse(licensedTexts.contains("PREMIUM"))
        assertTrue(
            licensedContent.captured.actionTypes().containsAll(
                listOf(
                    PinAccentAction::class.java.simpleName,
                    RandomAccentAction::class.java.simpleName,
                    LighterAccentAction::class.java.simpleName,
                    DarkerAccentAction::class.java.simpleName,
                    CopyHexAction::class.java.simpleName,
                ),
            ),
        )
        SwingUtilities.invokeAndWait { QuickSwitcherPopup.closeOpenPopups() }
        every { LicenseChecker.isLicensedOrGrace() } returns false
        val unlicensedContent = slot<JComponent>()
        stubPopupBuilder(unlicensedContent)

        QuickSwitcherPopup.show(JLabel())

        val unlicensedTexts = unlicensedContent.captured.visibleTexts()
        assertTrue(unlicensedTexts.containsAll(listOf("TOGGLES", "ACTIONS", "Follow system accent")))
        assertFalse(unlicensedTexts.contains("Chrome tinting"))
        assertFalse(unlicensedTexts.contains("Glow"))
        assertFalse(unlicensedTexts.contains("Accent rotation"))
        assertFalse(unlicensedTexts.contains("Pin Accent"))
        assertFalse(unlicensedTexts.contains("Random Accent"))
        assertFalse(unlicensedTexts.contains("Lighter"))
        assertFalse(unlicensedTexts.contains("Darker"))
        assertTrue(unlicensedTexts.contains("PREMIUM"))
        assertTrue(unlicensedTexts.contains("Learn about Premium"))
        assertEquals(listOf(CopyHexAction::class.java.simpleName), unlicensedContent.captured.actionTypes())
        assertTrue(
            unlicensedTexts.any {
                it.contains("Chrome tinting") &&
                    it.contains("Glow") &&
                    it.contains("Accent rotation") &&
                    it.contains("Pin")
            },
        )
    }

    @Test
    fun `closeOpenPopups cancels tracked popups and closed popups are removed`() {
        stubPopupBodyDependencies()
        val (_, popup) = stubPopupBuilder()
        val listenerSlot = slot<JBPopupListener>()
        every { popup.addListener(capture(listenerSlot)) } just Runs
        QuickSwitcherPopup.show(JLabel())

        SwingUtilities.invokeAndWait { QuickSwitcherPopup.closeOpenPopups() }

        verify(exactly = 1) { popup.cancel() }
        QuickSwitcherPopup.show(JLabel())
        listenerSlot.captured.onClosed(mockk(relaxed = true))
        SwingUtilities.invokeAndWait { QuickSwitcherPopup.closeOpenPopups() }
        verify(exactly = 1) { popup.cancel() }
    }

    @Test
    fun `show toggles chip popup-attached ring while popup is open`() {
        stubPopupBodyDependencies()
        val (_, popup) = stubPopupBuilder()
        val listenerSlot = slot<JBPopupListener>()
        every { popup.addListener(capture(listenerSlot)) } just Runs

        val chip = QuickSwitcherChipComponent()
        QuickSwitcherPopup.show(JLabel(), chip)

        verify(exactly = 1) { popup.addListener(any()) }
        assertFalse(
            chip.isPopupAttached,
            "Chip must stay detached until popup listener fires",
        )

        listenerSlot.captured.beforeShown(mockk(relaxed = true))
        SwingUtilities.invokeAndWait { }
        assertTrue(
            chip.isPopupAttached,
            "Chip must render attached ring while popup is open",
        )

        listenerSlot.captured.onClosed(mockk(relaxed = true))
        SwingUtilities.invokeAndWait { }
        assertFalse(
            chip.isPopupAttached,
            "Chip must clear attached ring after popup closes",
        )
    }

    @Test
    fun `Studio reports Quick Switcher theme choices from the Apply result and IDE readback`() {
        stubPopupBodyDependencies()
        val content = slot<JComponent>()
        stubPopupBuilder(content)
        val document = catalogTestDocument()
        val coordinator = mockk<StudioApplyCoordinator>()
        val outcome = CompletableDeferred<Submission<ApplyExecution>>()
        val requested = slot<ApplyRequest>()
        val accepted = Submission.Admitted(ApplyExecution(ApplySettlement.Accepted(document), failure = null))
        var admission: suspend () -> Submission<ApplyExecution> = { outcome.await() }
        coEvery { coordinator.submit(capture(requested), any()) } coAnswers { admission() }
        coEvery { coordinator.acknowledge(any()) } returns true
        var activeTheme = "Ayu Mirage"
        val switchedTheme = "Ayu Mirage (Islands UI)"
        every { AyuLaf.currentThemeName(any()) } answers { activeTheme }
        val session =
            StudioQuickSwitcherSession(
                document,
                TargetObservation(StudioTarget.Global, 7, TargetPresence.ACTIVE),
                coordinator,
                readAccent = { _, _, _ -> polyglotFallbackChain() },
            )
        val scope = CoroutineScope(edt)
        lateinit var pill: IslandsUiPill
        lateinit var variant: SegmentedControl
        try {
            SwingUtilities.invokeAndWait {
                QuickSwitcherPopup.show(JLabel(), profiles = QuickSwitcherProfilesSection(session, scope, edt = edt) {})
                pill =
                    content.captured
                        .descendants()
                        .filterIsInstance<IslandsUiPill>()
                        .single()
                variant =
                    content.captured
                        .descendants()
                        .filterIsInstance<SegmentedControl>()
                        .single()
                pill.click()
                val request = requested.captured
                assertEquals(ApplyOrigin.QUICK_SWITCHER, request.origin)
                assertEquals(7L, request.targetGeneration)
                assertEquals(StudioThemeChoice(activeTheme, switchedTheme), request.themeChoice)
                val intent =
                    assertIs<SharedIntent.Field>(
                        request.session.work.shared
                            .single(),
                    )
                assertEquals("lastDarkAppearanceTheme", intent.after.key.name)
                assertEquals(RawValue.Text(switchedTheme), intent.after.value)
                assertFalse(pill.isSelected)
                assertFalse(pill.isEnabled)
                assertTrue(variant.components.none { it.isEnabled })
                verify(exactly = 0) { AyuLaf.switchToThemeByName(any(), any(), any()) }
                outcome.complete(Submission.Admitted(ApplyExecution(ApplySettlement.NotAccepted, failure = null)))
            }
            SwingUtilities.invokeAndWait {
                assertFalse(pill.isSelected)
                assertTrue(pill.isEnabled)
                assertTrue("Theme could not be applied" in content.captured.visibleTexts())
                admission = { Submission.Review(StudioList(listOf(AcceptanceReview.LiveSession("settings")))) }
                pill.click()
            }
            SwingUtilities.invokeAndWait {
                assertFalse(pill.isSelected)
                assertTrue("Review required" in content.captured.visibleTexts())
                verify(exactly = 0) { AyuLaf.switchToThemeByName(any(), any(), any()) }
                val pending = CompletableDeferred<Submission<ApplyExecution>>()
                admission = { pending.await() }
                pill.click()
                activeTheme = "Ayu Light"
                pending.complete(accepted)
            }
            SwingUtilities.invokeAndWait {
                assertEquals(AyuVariant.LIGHT, variant.selectedVariant)
                assertFalse(pill.isEnabled)
                verify(exactly = 0) { AyuLaf.switchToThemeByName(any(), any(), any()) }
                activeTheme = "Ayu Mirage"
                QuickSwitcherPopup.show(JLabel(), profiles = QuickSwitcherProfilesSection(session, scope, edt = edt) {})
                pill =
                    content.captured
                        .descendants()
                        .filterIsInstance<IslandsUiPill>()
                        .single()
                admission = {
                    activeTheme = switchedTheme
                    accepted
                }
                pill.click()
            }
            SwingUtilities.invokeAndWait {
                assertEquals(switchedTheme, activeTheme)
                assertTrue(pill.isSelected)
                assertFalse(pill.isEnabled)
                assertTrue(content.captured.visibleTexts().any { it.startsWith("Theme active.") })
                verify(exactly = 0) { AyuLaf.switchToThemeByName(any(), any(), any()) }

                QuickSwitcherPopup.show(JLabel(), profiles = QuickSwitcherProfilesSection(session, scope, edt = edt) {})
                val opened =
                    content.captured
                        .descendants()
                        .filterIsInstance<SegmentedControl>()
                        .single()
                val mirage =
                    opened.components.filterIsInstance<JComponent>().single {
                        it.accessibleContext.accessibleName == "Variant: Mirage"
                    }
                activeTheme = "Ayu Light"
                mirage.click()
                assertEquals(AyuVariant.LIGHT, opened.selectedVariant)
                assertFalse(mirage.isEnabled)
            }
            SwingUtilities.invokeAndWait {
                activeTheme = "Ayu Mirage"
                QuickSwitcherPopup.show(JLabel(), profiles = QuickSwitcherProfilesSection(session, scope, edt = edt) {})
                pill =
                    content.captured
                        .descendants()
                        .filterIsInstance<IslandsUiPill>()
                        .single()
                admission = {
                    activeTheme = switchedTheme
                    val recovery = ApplySettlement.RecoveryRequired(SettlementProblem.TimedOut)
                    Submission.Admitted(ApplyExecution(recovery, failure = null))
                }
                pill.click()
            }
            SwingUtilities.invokeAndWait {
                assertTrue(pill.isSelected)
                assertFalse(pill.isEnabled)
                assertTrue("Recovery required" in content.captured.visibleTexts())
                verify(exactly = 0) { AyuLaf.switchToThemeByName(any(), any(), any()) }
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `overlapping popups cannot save a theme choice from a stale source`() {
        stubPopupBodyDependencies()
        val document = catalogTestDocument()
        val coordinator = mockk<StudioApplyCoordinator>()
        val acknowledge = CompletableDeferred<Unit>()
        var activeTheme = "Ayu Mirage"
        var saves = 0
        coEvery { coordinator.submit(any(), any()) } answers {
            saves++
            activeTheme = "Ayu Dark"
            Submission.Admitted(ApplyExecution(ApplySettlement.Accepted(document), failure = null))
        }
        coEvery { coordinator.acknowledge(any()) } coAnswers {
            acknowledge.await()
            true
        }
        every { AyuLaf.currentThemeName(any()) } answers { activeTheme }
        val scope = CoroutineScope(edt)

        fun section() =
            QuickSwitcherProfilesSection(
                StudioQuickSwitcherSession(
                    document,
                    TargetObservation(StudioTarget.Global, 7, TargetPresence.ACTIVE),
                    coordinator,
                    readAccent = { _, _, _ -> null },
                ),
                scope,
                edt = edt,
            ) {}

        lateinit var second: QuickSwitcherProfilesSection
        try {
            SwingUtilities.invokeAndWait {
                val first = section()
                second = section()
                first.chooseTheme("Ayu Mirage", "Ayu Dark")
                second.chooseTheme("Ayu Mirage", "Ayu Light")
                assertEquals(1, saves, "A second popup must leave the earlier choice intact")
                acknowledge.complete(Unit)
            }
            SwingUtilities.invokeAndWait { }
            SwingUtilities.invokeAndWait {
                assertEquals("Ayu Dark", activeTheme)
                assertEquals(1, saves, "A popup with a stale source must leave the saved choice intact")
                assertTrue("Theme changed. Reopen the switcher" in second.component.visibleTexts())
            }
        } finally {
            scope.cancel()
            acknowledge.complete(Unit)
            SwingUtilities.invokeAndWait { }
        }
    }

    private fun JComponent.click() {
        dispatchEvent(MouseEvent(this, MouseEvent.MOUSE_CLICKED, 0, 0, 4, 4, 1, false))
    }

    private fun stubPopupBodyDependencies(
        context: AccentContext = AccentContext.Ayu(AyuVariant.MIRAGE),
        detectedVariant: AyuVariant? = AyuVariant.MIRAGE,
        chain: AccentResolutionChain = polyglotFallbackChain(),
        licensed: Boolean = false,
    ) {
        mockkObject(AyuVariant.Companion)
        every { AyuVariant.detect() } returns detectedVariant
        mockkObject(AccentContext.Companion)
        every { AccentContext.detectQuickSwitcher() } returns context
        // The grid resolves the current accent at construction — stub the chain.
        mockkObject(AccentApplicator)
        every { AccentApplicator.resolveFocusedProject() } returns null
        mockkObject(AccentResolver)
        every { AccentResolver.resolve(any(), any<AccentContext>()) } returns "#FFB454"
        every { AccentResolver.resolve(any(), any<AyuVariant>()) } returns "#FFB454"
        every { AccentResolver.resolveChain(any(), any<AccentContext>()) } returns chain
        // VariantSwitcherRow reads the active theme name during construction.
        mockkStatic(LafManager::class)
        val lafManager = mockk<LafManager>(relaxed = true)
        every { LafManager.getInstance() } returns lafManager
        mockkObject(AyuLaf)
        every { AyuLaf.currentThemeName(lafManager) } returns ""
        // The premium block reads settings and license state while binding rows.
        val settings = mockk<AyuIslandsSettings>(relaxed = true)
        every { settings.state } returns AyuIslandsState()
        mockkObject(AyuIslandsSettings.Companion)
        every { AyuIslandsSettings.getInstance() } returns settings
        mockkObject(LicenseChecker)
        every { LicenseChecker.isLicensedOrGrace() } returns licensed
        // The quick-actions row instantiates actions that query ApplicationManager.
        mockkStatic(ApplicationManager::class)
        val mockApp = mockk<Application>(relaxed = true)
        every { ApplicationManager.getApplication() } returns mockApp
        val actionManager = mockk<ActionManager>(relaxed = true)
        every { mockApp.getService(ActionManager::class.java) } returns actionManager
    }

    private fun stubPopupBuilder(
        contentSlot: CapturingSlot<JComponent>? = null,
    ): Pair<ComponentPopupBuilder, JBPopup> {
        mockkStatic(JBPopupFactory::class)
        val factory = mockk<JBPopupFactory>(relaxed = true)
        val builder = mockk<ComponentPopupBuilder>(relaxed = true)
        val popup = mockk<JBPopup>(relaxed = true)
        every { JBPopupFactory.getInstance() } returns factory
        if (contentSlot == null) {
            every { factory.createComponentPopupBuilder(any(), any()) } returns builder
        } else {
            every {
                factory.createComponentPopupBuilder(capture(contentSlot), any())
            } returns builder
        }
        every { builder.setRequestFocus(any()) } returns builder
        every { builder.setCancelOnClickOutside(any()) } returns builder
        every { builder.setCancelOnWindowDeactivation(any()) } returns builder
        every { builder.setMovable(any()) } returns builder
        every { builder.setResizable(any()) } returns builder
        every { builder.setCancelKeyEnabled(any()) } returns builder
        every { builder.createPopup() } returns popup
        return builder to popup
    }

    private fun polyglotFallbackChain(): AccentResolutionChain {
        val steps =
            listOf(
                AccentResolutionStep(
                    source = AccentResolver.Source.PROJECT_OVERRIDE,
                    hex = null,
                    outcome = StepOutcome.NOT_SET,
                    detail = "not set",
                ),
                AccentResolutionStep(
                    source = AccentResolver.Source.LANGUAGE_OVERRIDE,
                    hex = null,
                    outcome = StepOutcome.NOT_DOMINANT,
                    detail = "Kotlin 52%, Java 48%",
                ),
                AccentResolutionStep(
                    source = AccentResolver.Source.PROJECT_FALLBACK,
                    hex = "#FFB454",
                    outcome = StepOutcome.WON,
                    detail = "polyglot project",
                ),
            )
        return AccentResolutionChain(steps = steps, winner = steps.last(), verdict = null)
    }

    private fun Component.visibleTexts(): List<String> =
        descendants()
            .filter { it.isVisible }
            .mapNotNull { component ->
                when (component) {
                    is AbstractButton -> component.text
                    is JLabel -> component.text
                    else -> null
                }?.takeIf { it.isNotBlank() }
            }.toList()

    private fun Component.actionTypes(): List<String> =
        descendants()
            .filterIsInstance<IconPillButton>()
            .map { it.action::class.java.simpleName }
            .toList()

    private fun Component.descendants(): Sequence<Component> =
        sequence {
            yield(this@descendants)
            if (this@descendants is Container) {
                components.forEach { yieldAll(it.descendants()) }
            }
        }
}
