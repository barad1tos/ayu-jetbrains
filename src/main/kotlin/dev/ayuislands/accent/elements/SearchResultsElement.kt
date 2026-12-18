package dev.ayuislands.accent.elements

import com.intellij.ui.JBColor
import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.putAccentUiDefault
import java.awt.Color
import javax.swing.UIManager

private const val PANEL_BACKGROUND = "Panel.background"
private const val ACTIVE_ALPHA = 0x26
private const val INACTIVE_ALPHA = 0x1A
private const val MAX_CHANNEL_VALUE = 255
private const val ROUNDING_BIAS = 0.5f
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8

private data class SelectionColor(
    val key: String,
    val backgroundKey: String,
    val alpha: Int,
)

private val selectionColors =
    listOf("List", "Tree", "Table").flatMap { component ->
        val background = "$component.background"
        listOf(
            SelectionColor("$component.selectionBackground", background, ACTIVE_ALPHA),
            SelectionColor("$component.selectionInactiveBackground", background, INACTIVE_ALPHA),
        )
    }

internal val searchResultBackgroundKeys = selectionColors.map(SelectionColor::backgroundKey).toSet() + PANEL_BACKGROUND
internal val searchResultUiKeys = selectionColors.map(SelectionColor::key)

internal fun accentSearchResultColors(
    accent: Color,
    backgrounds: Map<String, Color?>,
): Map<String, Color> =
    selectionColors.associate { (key, backgroundKey, alpha) ->
        val background = backgrounds[backgroundKey] ?: backgrounds[PANEL_BACKGROUND] ?: accent
        key to blendWithBackground(accent, alpha, background)
    }

private fun blendWithBackground(
    accent: Color,
    alpha: Int,
    background: Color,
): Color {
    val ratio = alpha.toFloat() / MAX_CHANNEL_VALUE
    val red = blendChannel(background.red, accent.red, ratio)
    val green = blendChannel(background.green, accent.green, ratio)
    val blue = blendChannel(background.blue, accent.blue, ratio)
    val rgb = (red shl RED_SHIFT) or (green shl GREEN_SHIFT) or blue
    return JBColor(rgb, rgb)
}

private fun blendChannel(
    background: Int,
    accent: Int,
    ratio: Float,
): Int =
    (
        background +
            (accent - background) * ratio +
            ROUNDING_BIAS
    ).toInt().coerceIn(0, MAX_CHANNEL_VALUE)

class SearchResultsElement : AccentElement {
    override val id = AccentElementId.SEARCH_RESULTS
    override val displayName = "Search Results"

    override fun apply(color: Color) {
        val backgrounds = searchResultBackgroundKeys.associateWith(UIManager::getColor)
        for ((key, value) in accentSearchResultColors(color, backgrounds)) {
            putAccentUiDefault(key, value)
        }
    }

    override fun revert() {
        for (key in searchResultUiKeys) {
            putAccentUiDefault(key, null)
        }
    }
}
