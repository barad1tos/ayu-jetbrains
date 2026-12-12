package dev.ayuislands.studio.model

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.font.FontPreset
import dev.ayuislands.glow.GlowPreset

internal enum class ApplyOrigin { SETTINGS, QUICK_SWITCHER, ONBOARDING }

internal sealed interface StudioApplyCommand {
    data class Onboarding(
        val target: TargetObservation,
        val choice: StudioOnboardingChoice,
    ) : StudioApplyCommand
}

internal sealed interface StudioOnboardingChoice {
    data class Preset(
        val glow: GlowPreset,
        val font: FontPreset,
    ) : StudioOnboardingChoice

    data class Theme(
        val selection: StudioThemeChoice,
    ) : StudioOnboardingChoice

    data class Accent(
        val variant: AyuVariant,
        val color: AccentHex,
    ) : StudioOnboardingChoice
}

internal data class ApplyRequest(
    val session: StudioSessionRecord,
    val targetGeneration: Long,
    val origin: ApplyOrigin = ApplyOrigin.SETTINGS,
    val choices: AcceptanceChoices = AcceptanceChoices(),
    val themeChoice: StudioThemeChoice? = null,
) : StudioApplyCommand

/** An explicit source pins a rendered choice. Otherwise the lease captures the native source at admission. */
internal data class StudioThemeChoice(
    val source: String?,
    val selected: String,
)

internal data class ApplyContext(
    val observation: AcceptanceObservation,
    val liveSessions: StudioList<StudioSessionRecord>,
)

internal sealed interface ApplyCandidate {
    data class Blocked(
        val reason: AcceptanceBlock,
    ) : ApplyCandidate

    data class Review(
        val items: StudioList<AcceptanceReview>,
    ) : ApplyCandidate

    data class Ready(
        val document: StudioDocument,
        val draft: DraftRecord,
        val hasWork: Boolean,
    ) : ApplyCandidate
}
