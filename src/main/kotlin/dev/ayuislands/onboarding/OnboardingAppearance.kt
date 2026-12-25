package dev.ayuislands.onboarding

import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.font.FontPreset
import dev.ayuislands.glow.GlowPreset

internal fun interface OnboardingAppearance {
    @RequiresEdt
    fun apply(
        glow: GlowPreset,
        font: FontPreset,
        completed: (Boolean) -> Unit,
    )
}
