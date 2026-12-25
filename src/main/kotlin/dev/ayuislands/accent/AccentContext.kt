package dev.ayuislands.accent

import com.intellij.openapi.components.service
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.studio.StudioService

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
                AyuIslandsSettings.getInstance().state?.externalThemeEnhancementsEnabled == true
            }

        internal fun detect(externalAllowed: () -> Boolean): AccentContext? {
            val ayuVariant = AyuVariant.detect()
            if (ayuVariant != null) return Ayu(ayuVariant)

            return if (externalAllowed()) External else null
        }

        /** Returns true for both native Ayu themes and opted-in external theme compatibility. */
        fun isAccentActive(): Boolean = detect() != null

        fun detectQuickSwitcher(): AccentContext? = service<StudioService>().application.quickSwitcherContext()

        fun isQuickSwitcherActive(): Boolean = detectQuickSwitcher() != null
    }
}
