package dev.ayuislands.licensing

internal data class TrialExpiryWarnings(
    val markSevenDay: Boolean,
    val markThreeDay: Boolean,
)

private const val SEVEN_DAY_WARNING = 7L
private const val THREE_DAY_WARNING = 3L

/** A late first visit can consume both thresholds with one notification. */
internal fun dueTrialExpiryWarnings(
    daysRemaining: Long,
    sevenDayShown: Boolean,
    threeDayShown: Boolean,
): TrialExpiryWarnings? {
    val markSevenDay = daysRemaining <= SEVEN_DAY_WARNING && !sevenDayShown
    val markThreeDay = daysRemaining <= THREE_DAY_WARNING && !threeDayShown
    return if (markSevenDay || markThreeDay) TrialExpiryWarnings(markSevenDay, markThreeDay) else null
}
