package dev.ayuislands.accent

import dev.ayuislands.settings.AyuIslandsSettings

sealed interface AccentContext {
    val variant: AyuVariant?

    data class Ayu(
        val ayuVariant: AyuVariant,
    ) : AccentContext {
        override val variant: AyuVariant
            get() = ayuVariant
    }

    data object External : AccentContext {
        override val variant: AyuVariant? = null
    }

    companion object {
        fun detect(): AccentContext? =
            detect {
                AyuIslandsSettings.getInstance().state.externalThemeEnhancementsEnabled
            }

        internal fun detect(externalAllowed: () -> Boolean): AccentContext? {
            val ayuVariant = AyuVariant.detect()
            if (ayuVariant != null) return Ayu(ayuVariant)

            return if (externalAllowed()) External else null
        }

        /** Returns true for both native Ayu themes and opted-in external theme compatibility. */
        fun isAccentActive(): Boolean = detect() != null

        fun detectQuickSwitcher(): AccentContext? {
            val context = detect() ?: return null
            if (context is Ayu) return context

            val state = AyuIslandsSettings.getInstance().state
            return if (state.isExternalQuickSwitcherAllowed()) External else null
        }

        fun isQuickSwitcherActive(): Boolean = detectQuickSwitcher() != null
    }
}

internal fun AccentContext.persistExternalManualAccentIfNeeded(hex: String) {
    if (this != AccentContext.External) return
    val state = AyuIslandsSettings.getInstance().state
    state.externalThemeAccent = hex
    state.externalThemeAccentSource = ExternalAccentSource.MANUAL.name
}
