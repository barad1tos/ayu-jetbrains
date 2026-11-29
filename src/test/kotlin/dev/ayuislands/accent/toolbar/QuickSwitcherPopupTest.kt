package dev.ayuislands.accent.toolbar

import com.intellij.ide.ui.LafManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ui.popup.ComponentPopupBuilder
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.ui.SimpleColoredComponent
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.accent.AccentResolutionStep
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.StepOutcome
import dev.ayuislands.accent.toolbar.actions.CopyHexAction
import dev.ayuislands.accent.toolbar.actions.DarkerAccentAction
import dev.ayuislands.accent.toolbar.actions.LighterAccentAction
import dev.ayuislands.accent.toolbar.actions.PinAccentAction
import dev.ayuislands.accent.toolbar.actions.RandomAccentAction
import dev.ayuislands.accent.toolbar.popup.IconPillButton
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.ProfileReference
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.session.StudioQuickSwitcherProfiles
import io.mockk.CapturingSlot
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import java.awt.Component
import java.awt.Container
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
    @AfterTest
    fun tearDown() {
        SwingUtilities.invokeAndWait { QuickSwitcherPopup.closeOpenPopups() }
        unmockkAll()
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
        stubPopupBodyDependencies()
        val contentSlot = slot<JComponent>()
        val (_, popup) = stubPopupBuilder(contentSlot)
        val listener = slot<JBPopupListener>()
        every { popup.addListener(capture(listener)) } just Runs
        val initial = catalogTestDocument()
        val factory = initial.catalog.first()
        val custom = assertIs<ProfileDefinition.User>(initial.catalog.last()).copy(name = factory.name)
        val document = initial.copy(catalog = StudioList(initial.catalog.dropLast(1) + custom))
        val current = document.currents.global.copy(source = ProfileReference(custom.id, 1))
        val profiles =
            StudioQuickSwitcherProfiles(
                document.copy(currents = document.currents.copy(global = current)),
                TargetObservation(StudioTarget.Global, 1, TargetPresence.ACTIVE),
                mockk(),
            )
        val scope =
            object : CoroutineScope {
                override val coroutineContext: CoroutineContext
                    get() = error("Browsing must not start an activation")
            }

        SwingUtilities.invokeAndWait {
            val section = QuickSwitcherProfilesSection(profiles, scope) { error("Nothing selected for review") }
            QuickSwitcherPopup.show(JLabel(), profiles = section)
            val content = contentSlot.captured
            val picker = assertIs<JComboBox<ProfileDefinition>>(content.descendants().single { it is JComboBox<*> })
            assertEquals(document.catalog.toList(), List(picker.itemCount, picker::getItemAt))
            assertEquals(custom, picker.selectedItem)
            assertEquals(factory.name + " · Built-in", profileLabel(picker, 0))
            assertEquals(custom.name + " · " + custom.id.value, profileLabel(picker, picker.itemCount - 1))
            picker.selectedIndex = 0
            assertTrue("Activate" in content.visibleTexts())
            assertTrue("PROFILE" in content.visibleTexts())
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
