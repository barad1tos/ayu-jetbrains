package dev.ayuislands.accent.elements

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.ui.JBColor
import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.syntax.RgbBlend
import dev.ayuislands.theme.AyuEditorSchemeScope
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color

private const val TAG_BG_ALPHA = 0x30
private const val MAX_CHANNEL_VALUE = 255
private const val ROUNDING_BIAS = 0.5f
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8

internal val matchingTagAttributesKey: TextAttributesKey
    get() = TextAttributesKey.find("MATCHED_TAG_NAME")

internal fun accentMatchingTagAttributes(
    existing: TextAttributes?,
    color: Color,
    schemeName: String,
    background: Color,
): TextAttributes =
    (existing?.clone() ?: TextAttributes()).apply {
        backgroundColor = blendWithEditorBackground(color, editorBackgroundFor(schemeName, background))
        foregroundColor = null
    }

class MatchingTagElement : AccentElement {
    override val id = AccentElementId.MATCHING_TAG
    override val displayName = "Matching Tag"
    private val schemeOwner = EditorSchemeOwner.Element(id)

    override fun apply(color: Color) {
        val scheme = AyuEditorSchemeScope.activeScheme() ?: return
        val key = matchingTagAttributesKey
        val updated =
            accentMatchingTagAttributes(
                scheme.getAttributes(key),
                color,
                scheme.name,
                scheme.defaultBackground,
            )
        AyuEditorSchemeScope.writeAttributes(scheme, schemeOwner, key, updated)
    }

    override fun applyNeutral(variant: AyuVariant) {
        AyuEditorSchemeScope.restore(schemeOwner)
    }

    override fun revert() {
        AyuEditorSchemeScope.restore(schemeOwner)
    }
}

private fun editorBackgroundFor(
    schemeName: String,
    background: Color,
): Color {
    if (background.rgb != Color.WHITE.rgb) return background
    // The platform can report white before a scheme resolves. Substitute the fallback only for a known dark Ayu scheme.
    val darkVariantTag = darkVariantTagOrNull(schemeName) ?: return background
    return RgbBlend.fallbackEditorBgFor(darkVariantTag)
}

private fun darkVariantTagOrNull(schemeName: String): String? =
    when (schemeName.removePrefix("_@user_")) {
        "Ayu Islands Dark" -> "Dark"
        "Ayu Islands Mirage" -> "Mirage"
        else -> null
    }

private fun blendWithEditorBackground(
    accent: Color,
    editorBackground: Color,
): Color {
    val red = blendChannel(editorBackground.red, accent.red)
    val green = blendChannel(editorBackground.green, accent.green)
    val blue = blendChannel(editorBackground.blue, accent.blue)
    val rgb = (red shl RED_SHIFT) or (green shl GREEN_SHIFT) or blue
    return JBColor(rgb, rgb)
}

private fun blendChannel(
    background: Int,
    accent: Int,
): Int =
    (
        background +
            (accent - background) * TAG_BG_ALPHA / MAX_CHANNEL_VALUE.toFloat() +
            ROUNDING_BIAS
    ).toInt().coerceIn(0, MAX_CHANNEL_VALUE)
