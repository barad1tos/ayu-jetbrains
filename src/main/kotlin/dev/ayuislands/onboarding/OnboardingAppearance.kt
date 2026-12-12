package dev.ayuislands.onboarding

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.font.FontPreset
import dev.ayuislands.font.FontPresetApplicator
import dev.ayuislands.font.FontSettings
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.glow.GlowPreset
import dev.ayuislands.settings.AyuIslandsSettings

internal fun interface OnboardingAppearance {
    @RequiresEdt
    fun apply(
        glow: GlowPreset,
        font: FontPreset,
        completed: (Boolean) -> Unit,
    )
}

internal fun legacyOnboardingAppearance(project: Project): OnboardingAppearance =
    OnboardingAppearance { glow, font, completed ->
        applyPreset(glow, font, project)
        completed(true)
    }

private val LOG = logger<OnboardingAppearance>()

private fun logIncompletePreset(
    presetName: String,
    field: String,
) {
    LOG.warn("Preset $presetName missing $field, skipping apply")
}

private fun applyPreset(
    glowPreset: GlowPreset,
    fontPreset: FontPreset,
    project: Project,
) {
    val presetName = glowPreset.name
    val style = glowPreset.style ?: return logIncompletePreset(presetName, "style")
    val intensity = glowPreset.intensity ?: return logIncompletePreset(presetName, "intensity")
    val width = glowPreset.width ?: return logIncompletePreset(presetName, "width")
    val animation = glowPreset.animation ?: return logIncompletePreset(presetName, "animation")
    val state = AyuIslandsSettings.getInstance().state

    state.glowEnabled = true
    state.glowStyle = style.name
    state.glowPreset = glowPreset.name
    state.setIntensityForStyle(style, intensity)
    state.setWidthForStyle(style, width)
    state.glowAnimation = animation.name

    state.fontPresetEnabled = true
    state.fontPresetName = fontPreset.name
    try {
        FontPresetApplicator.apply(
            FontSettings
                .decode(null, fontPreset)
                .copy(applyToConsole = state.fontApplyToConsole),
        )
    } catch (exception: RuntimeException) {
        LOG.warn("Failed to apply font preset ${fontPreset.name}", exception)
    }

    ApplicationManager.getApplication().invokeLater {
        if (!project.isDisposed) {
            try {
                GlowOverlayManager.getInstance(project).initialize()
                GlowOverlayManager.syncGlowForAllProjects()
            } catch (exception: RuntimeException) {
                LOG.warn("Failed to sync glow after onboarding preset", exception)
            }
        }
    }

    LOG.info("Onboarding preset applied: ${glowPreset.name}")
}
