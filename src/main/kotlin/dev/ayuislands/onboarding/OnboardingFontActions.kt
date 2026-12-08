package dev.ayuislands.onboarding

import com.intellij.openapi.project.Project
import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontInstallConsent
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontPreset
import dev.ayuislands.settings.AyuIslandsSettings

/** Font card operations backed by the current settings authority. */
internal class OnboardingFontActions(
    val isInstalled: (FontPreset) -> Boolean,
    val select: (FontPreset) -> Unit,
    val install: (FontCatalog.Entry, FontInstallConsent.InstallConsent, (FontInstaller.InstallResult) -> Unit) -> Unit,
) {
    companion object {
        fun legacy(project: Project) =
            OnboardingFontActions(
                isInstalled = { preset ->
                    val family = FontCatalog.requirePreset(preset).familyName
                    family in AyuIslandsSettings.getInstance().state.installedFonts
                },
                select = { preset -> FontInstaller.applyOnly(preset, project) },
                install = { entry, consent, complete -> FontInstaller.install(entry, consent, project, complete) },
            )
    }
}
