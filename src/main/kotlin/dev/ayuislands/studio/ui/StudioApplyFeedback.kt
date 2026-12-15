package dev.ayuislands.studio.ui

import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.LimitationReason
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement

internal fun ApplyExecution.acceptedLimitationNotice(): String? {
    if (settlement !is ApplySettlement.Accepted || limitations.isEmpty()) return null
    val glow = limitations.singleOrNull()?.takeIf { it.owner == EffectOwner.GLOW }
    return when (glow?.reason) {
        LimitationReason.PRO_REQUIRED -> "Glow requires Ayu Islands Pro"
        LimitationReason.EXTERNAL_THEME -> "Glow is unavailable on this theme"
        else -> "some effects unavailable"
    }
}
