package dev.ayuislands.studio.model

import dev.ayuislands.font.FontSettings

internal data class StudioEffectRoute(
    val owners: StudioList<EffectOwner> = StudioList(emptyList()),
    val workspace: StudioList<FieldAddress> = StudioList(emptyList()),
    val integrations: StudioIntegrationSelection = StudioIntegrationSelection(),
    val glow: StudioGlowSelection = StudioGlowSelection(),
    val syncAppearance: Boolean = false,
    val themeChoice: StudioThemeChoice? = null,
    val fontRemoval: StudioNativeChange.FontRemoval? = null,
    val fontSelection: FontSettings? = null,
    val accentGeometryOnly: Boolean = false,
)

/** Ordinary reapplication never rearms suspended integrations. */
internal data class StudioIntegrationSelection(
    val enablesCodeGlance: Boolean = false,
    val enablesIndentRainbow: Boolean = false,
)
