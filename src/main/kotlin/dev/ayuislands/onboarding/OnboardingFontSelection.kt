package dev.ayuislands.onboarding

import com.intellij.openapi.project.Project
import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontPreset
import dev.ayuislands.settings.AyuIslandsSettings

/** Reads and selects an already installed font through the current settings authority. */
internal class OnboardingFontSelection(
    val isInstalled: (FontPreset) -> Boolean,
    val select: (FontPreset) -> Unit,
) {
    companion object {
        fun legacy(project: Project) =
            OnboardingFontSelection(
                isInstalled = { preset ->
                    val family = FontCatalog.requirePreset(preset).familyName
                    family in AyuIslandsSettings.getInstance().state.installedFonts
                },
                select = { preset -> FontInstaller.applyOnly(preset, project) },
            )
    }
}
