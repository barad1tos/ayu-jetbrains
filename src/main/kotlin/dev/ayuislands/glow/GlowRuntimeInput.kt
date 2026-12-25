package dev.ayuislands.glow

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.glow.waveform.forPlayback
import dev.ayuislands.settings.GlowSettings
import java.awt.Color

/** The runtime owner supplies the confirmed Glow settings and the current eligibility. */
internal data class GlowRuntimeInput(
    val settings: GlowSettings,
    val externalAllowed: Boolean,
    val accent: ((AccentContext) -> AccentHex?)? = null,
    val isLicensed: () -> Boolean,
)

internal class GlowRuntimeSource {
    @Volatile
    var readAccepted: () -> GlowRuntimeInput? = { null }

    fun isLicensed(accepted: GlowRuntimeInput?): Boolean = accepted?.isLicensed?.invoke() == true

    fun context(accepted: GlowRuntimeInput?): AccentContext? {
        if (accepted == null) return null
        return AccentContext.detect { accepted.externalAllowed }
    }

    fun render(accepted: GlowRuntimeInput? = readAccepted()): GlowRenderInput {
        if (accepted != null) {
            return GlowRenderInput(accepted.settings, accepted.externalAllowed, acceptedAccent = accepted.accent)
        }
        return GlowRenderInput(GlowSettings(), externalAllowed = false)
    }

    fun keystrokeAnimation(): GlowAnimation? = settings()?.takeIf(GlowSettings::enabled)?.animation

    fun animation(): GlowAnimation = settings()?.animation ?: GlowAnimation.NONE

    fun enabledIslands(): (String) -> Boolean {
        val settings = settings()
        return { id -> settings?.isIslandEnabled(id) == true }
    }

    fun isIslandEnabled(id: String): Boolean = settings()?.isIslandEnabled(id) == true

    fun waveform(): WaveformConfig = settings()?.waveformConfig() ?: WaveformConfig()

    private fun settings(): GlowSettings? = readAccepted()?.settings
}

internal class GlowRenderInput(
    val settings: GlowSettings,
    val externalAllowed: Boolean,
    private val acceptedAccent: ((AccentContext) -> AccentHex?)? = null,
) {
    fun accentHex(
        context: AccentContext,
        requested: AccentHex?,
    ): String =
        acceptedAccent?.invoke(context)?.value ?: requested?.value
            ?: (context.variant ?: AyuVariant.MIRAGE).defaultAccent
}

internal fun GlowSettings.isIslandEnabled(id: String): Boolean =
    GlowIsland.fromId(id)?.let { islandToggles[it.id] } == true

internal fun GlowSettings.focusAppearance(
    accent: Color,
    available: Boolean = true,
): GlowFocusAppearance =
    GlowFocusAppearance(accent, style, intensity.getValue(style), available && enabled && focusRing)

internal fun GlowSettings.waveformConfig(): WaveformConfig =
    WaveformConfig(
        movement = waveformMovement,
        baseline = waveformBaseline,
        traceDensity = waveformTraceDensity,
        traceLength = waveformTraceLength,
        amplitude = waveformAmplitude,
        intensity = waveformIntensity,
        loopSeconds = waveformLoopSeconds,
    ).forPlayback()
