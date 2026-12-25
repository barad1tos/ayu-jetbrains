package dev.ayuislands.onboarding

import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontInstallConsent
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontPreset

/** Font card operations backed by the current settings authority. */
internal class OnboardingFontActions(
    val isInstalled: (FontPreset) -> Boolean,
    val select: (FontPreset) -> Unit,
    val install: (FontCatalog.Entry, FontInstallConsent.InstallConsent, (FontInstaller.InstallResult) -> Unit) -> Unit,
)
