package dev.ayuislands.studio.ui

import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.LimitationReason
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement

internal fun ApplyExecution.acceptedLimitationNotice(): String? {
    if (settlement !is ApplySettlement.Accepted || limitations.isEmpty()) return null
    val glow = limitations.firstOrNull { it.owner == EffectOwner.GLOW }
    val reason =
        when (glow?.reason) {
            LimitationReason.PRO_REQUIRED -> "Glow requires Pro"
            LimitationReason.EXTERNAL_THEME -> "Glow unavailable on this theme"
            else -> return "some effects unavailable"
        }
    return if (limitations.size == 1) reason else "$reason · other effects unavailable"
}
