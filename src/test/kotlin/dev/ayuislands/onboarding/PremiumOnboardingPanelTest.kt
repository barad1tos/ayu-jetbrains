package dev.ayuislands.onboarding

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontInstallConsent
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontPreset
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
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
        val panel = createRenderedPanel(AyuIslandsState()) { licensed }

        licensed = false
        clickMapleMonoCard(panel)

        verify(exactly = 1) { LicenseChecker.requestLicense("Unlock font installation") }
        verify(exactly = 0) { FontInstallConsent.confirmInstall(any<FontCatalog.Entry>(), any(), any()) }
        verify(exactly = 0) {
            FontInstaller.install(any(), any<FontInstallConsent.InstallConsent>(), any(), any())
        }
    }

    @Test
    fun `installed font remains applicable without a license`() {
        val state = AyuIslandsState().apply { installedFonts.add("Maple Mono") }
        val panel = createRenderedPanel(state) { false }

        clickMapleMonoCard(panel)

        verify(exactly = 1) { FontInstaller.applyOnly(FontPreset.AMBIENT, any()) }
        verify(exactly = 0) { LicenseChecker.requestLicense(any()) }
        verify(exactly = 0) { FontInstallConsent.confirmInstall(any<FontCatalog.Entry>(), any(), any()) }
        verify(exactly = 0) {
            FontInstaller.install(any(), any<FontInstallConsent.InstallConsent>(), any(), any())
        }
    }

    @Test
    fun `legacy font card forwards the confirmed download to the installer`() {
        val panel = createRenderedPanel(AyuIslandsState()) { true }
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
        val consent = mockk<FontInstallConsent.InstallConsent>()
        every { FontInstallConsent.confirmInstall(entry, any(), compact = false) } returns consent
        every { FontInstaller.install(entry, consent, any(), any()) } just Runs

        clickMapleMonoCard(panel)

        verify(exactly = 1) { FontInstaller.install(entry, consent, any(), any()) }
    }

    @Test
    fun `installed font card uses the supplied selection without requesting a license`() {
        val selected = mutableListOf<FontPreset>()
        val actions =
            OnboardingFontActions(
                isInstalled = { it == FontPreset.AMBIENT },
                select = { selected.add(it) },
                install = { _, _, _ -> error("Installed font must not be downloaded") },
            )
        val panel = createRenderedPanel(AyuIslandsState(), actions) { false }

        clickMapleMonoCard(panel)

        assertEquals(listOf(FontPreset.AMBIENT), selected)
        verify(exactly = 0) { FontInstaller.applyOnly(any(), any()) }
        verify(exactly = 0) { LicenseChecker.requestLicense(any()) }
        verify(exactly = 0) { FontInstallConsent.confirmInstall(any<FontCatalog.Entry>(), any(), any()) }
    }

    private fun createRenderedPanel(
        state: AyuIslandsState,
        actions: OnboardingFontActions? = null,
        licensed: () -> Boolean,
    ): PremiumOnboardingPanel {
        mockkObject(AyuVariant.Companion)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        mockkObject(LicenseChecker)
        every { LicenseChecker.isLicensedOrGrace() } answers { licensed() }
        every { LicenseChecker.requestLicense(any()) } just Runs
        mockkObject(FontInstallConsent)
        mockkObject(FontInstaller)
        every { FontInstaller.applyOnly(any(), any()) } just Runs
        val settings = mockk<AyuIslandsSettings>()
        mockkObject(AyuIslandsSettings.Companion)
        every { AyuIslandsSettings.getInstance() } returns settings
        every { settings.state } returns state
        val project = mockk<Project>(relaxed = true)
        every { project.isDisposed } returns false
        return renderPremiumOnboarding(project, actions ?: OnboardingFontActions.legacy(project))
    }
}

internal fun renderPremiumOnboarding(
    project: Project,
    actions: OnboardingFontActions,
    appearance: OnboardingAppearance = legacyOnboardingAppearance(project),
): PremiumOnboardingPanel {
    lateinit var panel: PremiumOnboardingPanel
    SwingUtilities.invokeAndWait {
        val file = mockk<VirtualFile>(relaxed = true)
        panel = PremiumOnboardingPanel(project, file, actions, appearance)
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
