package dev.ayuislands.onboarding

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentApplyOutcome
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.toolbar.VariantThemeNameResolver
import dev.ayuislands.settings.AyuIslandsSettings

internal sealed interface FreeOnboardingChoice {
    data class Theme(
        val variant: AyuVariant,
    ) : FreeOnboardingChoice

    data class Accent(
        val variant: AyuVariant,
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
        when (choice) {
            is FreeOnboardingChoice.Theme ->
                AyuLaf.switchToThemeByName(
                    VariantThemeNameResolver.resolveThemeName(choice.variant, islandsUi = true),
                    shouldLockEditorScheme = true,
                    shouldApplyLater = true,
                )
            is FreeOnboardingChoice.Accent -> applyLegacyAccent(choice)
        }
        completed(true)
    }

private val LOG = logger<FreeOnboardingAppearance>()

private fun applyLegacyAccent(choice: FreeOnboardingChoice.Accent) {
    val settings = AyuIslandsSettings.getInstance().state
    val hex = choice.color.value
    when (choice.variant) {
        AyuVariant.MIRAGE -> settings.mirageAccent = hex
        AyuVariant.DARK -> settings.darkAccent = hex
        AyuVariant.LIGHT -> settings.lightAccent = hex
    }
    ApplicationManager.getApplication().invokeLater {
        when (AccentApplicator.applyFromHexString(hex)) {
            is AccentApplyOutcome.Applied -> Unit
            is AccentApplyOutcome.Rejected -> LOG.warn("Onboarding preset apply rejected (hex='$hex')")
            is AccentApplyOutcome.Torn -> LOG.warn("Onboarding preset apply incomplete (hex='$hex')")
        }
    }
}
