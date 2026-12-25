package dev.ayuislands.onboarding

import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant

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
