package dev.ayuislands.onboarding

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontInstallConsent
import dev.ayuislands.font.FontPreset
import dev.ayuislands.licensing.LicenseChecker
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import java.awt.event.MouseEvent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.event.AncestorEvent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PremiumOnboardingPanelTest {
    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `font click after license downgrade cannot request consent or install`() {
        var licensed = true
        val panel =
            createRenderedPanel(
                OnboardingFontActions(
                    isInstalled = { false },
                    select = { error("Uninstalled font must not be selected") },
                    install = { _, _, _ -> error("License loss must block installation") },
                ),
            ) { licensed }

        licensed = false
        clickMapleMonoCard(panel)

        verify(exactly = 1) { LicenseChecker.requestLicense("Unlock font installation") }
        verify(exactly = 0) { FontInstallConsent.confirmInstall(any<FontCatalog.Entry>(), any(), any()) }
    }

    @Test
    fun `font card forwards consent to the supplied installation command`() {
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
        val consent = mockk<FontInstallConsent.InstallConsent>()
        val installs = mutableListOf<Pair<FontCatalog.Entry, FontInstallConsent.InstallConsent>>()
        val panel =
            createRenderedPanel(
                OnboardingFontActions(
                    isInstalled = { false },
                    select = { error("Uninstalled font must not be selected") },
                    install = { selected, agreed, _ -> installs.add(selected to agreed) },
                ),
            ) { true }
        every { FontInstallConsent.confirmInstall(entry, any(), compact = false) } returns consent

        clickMapleMonoCard(panel)

        assertEquals(listOf(entry to consent), installs)
    }

    @Test
    fun `installed font card uses the supplied selection without requesting a license`() {
        val selected = mutableListOf<FontPreset>()
        val panel =
            createRenderedPanel(
                OnboardingFontActions(
                    isInstalled = { it == FontPreset.AMBIENT },
                    select = { selected.add(it) },
                    install = { _, _, _ -> error("Installed font must not be downloaded") },
                ),
            ) { false }

        clickMapleMonoCard(panel)

        assertEquals(listOf(FontPreset.AMBIENT), selected)
        verify(exactly = 0) { LicenseChecker.requestLicense(any()) }
        verify(exactly = 0) { FontInstallConsent.confirmInstall(any<FontCatalog.Entry>(), any(), any()) }
    }

    private fun createRenderedPanel(
        actions: OnboardingFontActions,
        licensed: () -> Boolean,
    ): PremiumOnboardingPanel {
        mockkObject(AyuVariant.Companion)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        mockkObject(LicenseChecker)
        every { LicenseChecker.requestLicense(any()) } just Runs
        mockkObject(FontInstallConsent)
        val project = mockk<Project>(relaxed = true)
        every { project.isDisposed } returns false
        return renderPremiumOnboarding(project, actions, licensed = licensed)
    }
}

internal fun renderPremiumOnboarding(
    project: Project,
    actions: OnboardingFontActions,
    appearance: OnboardingAppearance = OnboardingAppearance { _, _, done -> done(true) },
    licensed: () -> Boolean = { true },
): PremiumOnboardingPanel {
    lateinit var panel: PremiumOnboardingPanel
    SwingUtilities.invokeAndWait {
        val file = mockk<VirtualFile>(relaxed = true)
        panel = PremiumOnboardingPanel(project, file, actions, appearance, licensed)
        panel.ancestorListeners.forEach {
            it.ancestorAdded(AncestorEvent(panel, AncestorEvent.ANCESTOR_ADDED, panel, panel))
        }
    }
    SwingUtilities.invokeAndWait {}
    return panel
}

internal fun clickMapleMonoCard(panel: PremiumOnboardingPanel) {
    SwingUtilities.invokeAndWait {
        val fontCard =
            panel.descendants().filterIsInstance<JPanel>().first { it.toolTipText?.contains("Maple Mono") == true }
        clickCard(fontCard)
    }
}

internal fun clickAmbientPresetCard(panel: PremiumOnboardingPanel) {
    SwingUtilities.invokeAndWait {
        val title = panel.descendants().filterIsInstance<JLabel>().single { it.text == "Ambient" }
        clickCard(title.parent)
    }
}

private fun clickCard(card: java.awt.Container) {
    val event = MouseEvent(card, MouseEvent.MOUSE_CLICKED, 0L, 0, 1, 1, 1, false)
    card.mouseListeners.forEach { it.mouseClicked(event) }
}

private fun java.awt.Container.descendants(): Sequence<java.awt.Component> =
    components.asSequence().flatMap { component ->
        sequenceOf(component) +
            if (component is java.awt.Container) component.descendants() else emptySequence()
    }
