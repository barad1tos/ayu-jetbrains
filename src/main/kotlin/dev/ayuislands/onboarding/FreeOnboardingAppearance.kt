package dev.ayuislands.onboarding

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.VariantThemeNameResolver
import dev.ayuislands.settings.AyuIslandsSettings

internal sealed interface FreeOnboardingChoice {
    data class Theme(
        val variant: AyuVariant,
    ) : FreeOnboardingChoice

    data class Accent(
        val color: AccentHex,
    ) : FreeOnboardingChoice
}

internal fun interface FreeOnboardingAppearance {
    @RequiresEdt
    fun apply(
        choice: FreeOnboardingChoice,
        completed: (Boolean) -> Unit,
    )
}

internal val legacyFreeOnboardingAppearance =
    FreeOnboardingAppearance { choice, completed ->
        ApplicationManager.getApplication().invokeLater {
            var accepted = false
            try {
                accepted =
                    when (choice) {
                        is FreeOnboardingChoice.Theme -> applyLegacyTheme(choice.variant)
                        is FreeOnboardingChoice.Accent -> applyLegacyAccent(choice.color)
                    }
            } catch (failure: RuntimeException) {
                failure.rethrowIfCancelled()
                LOG.warn("Could not apply the legacy onboarding appearance", failure)
            } finally {
                completed(accepted)
            }
        }
    }

private val LOG = logger<FreeOnboardingAppearance>()

private fun applyLegacyTheme(variant: AyuVariant): Boolean {
    val name = VariantThemeNameResolver.resolveThemeName(variant, islandsUi = true)
    return AyuLaf.switchToThemeByName(name, shouldLockEditorScheme = true, shouldApplyLater = false) &&
        AyuVariant.currentThemeName() == name
}

private fun applyLegacyAccent(color: AccentHex): Boolean {
    val variant = AyuVariant.detect() ?: return false
    val settings = AyuIslandsSettings.getInstance().state
    val hex = color.value
    when (variant) {
        AyuVariant.MIRAGE -> settings.mirageAccent = hex
        AyuVariant.DARK -> settings.darkAccent = hex
        AyuVariant.LIGHT -> settings.lightAccent = hex
    }
    val outcome = AccentApplicator.applyFromHexString(hex)
    if (!outcome.isClean) LOG.warn("Onboarding preset apply did not complete (hex='$hex')")
    return outcome.isClean
}
