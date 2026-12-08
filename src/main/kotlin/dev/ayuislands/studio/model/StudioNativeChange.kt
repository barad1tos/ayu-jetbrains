package dev.ayuislands.studio.model

import dev.ayuislands.font.FontRemovalFiles

/** Records the native change for recovery without persisting profile or preference intent. */
internal sealed interface StudioNativeChange {
    data class Theme(
        val selection: StudioThemeChange,
    ) : StudioNativeChange

    data object Appearance : StudioNativeChange

    data object AccentContext : StudioNativeChange

    data object FontSelection : StudioNativeChange

    data class FontRemoval(
        val removal: FontRemovalFiles,
    ) : StudioNativeChange
}

/** Explicit user selection and a still-enabled system follower share the native theme owner. */
internal sealed interface StudioThemeChange {
    data class Explicit(
        val name: String,
    ) : StudioThemeChange

    data object FollowSystem : StudioThemeChange
}
