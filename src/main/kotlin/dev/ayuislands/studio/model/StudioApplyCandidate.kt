package dev.ayuislands.studio.model

internal enum class ApplyOrigin { SETTINGS, QUICK_SWITCHER, ONBOARDING }

internal data class ApplyRequest(
    val session: StudioSessionRecord,
    val targetGeneration: Long,
    val origin: ApplyOrigin = ApplyOrigin.SETTINGS,
    val choices: AcceptanceChoices = AcceptanceChoices(),
    val themeChoice: StudioThemeChoice? = null,
)

internal data class StudioThemeChoice(
    val source: String,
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
