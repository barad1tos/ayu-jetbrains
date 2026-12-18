package dev.ayuislands.accent.elements

import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.putAccentUiDefault
import dev.ayuislands.theme.AyuEditorSchemeScope
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color

internal val linkUiKeys =
    listOf(
        "Link.activeForeground",
        "Link.hoverForeground",
        "Link.secondaryForeground",
        "Notification.linkForeground",
        "GotItTooltip.linkForeground",
        "Tooltip.Learning.linkForeground",
    )

internal val linkEditorColorKeys: List<ColorKey> by lazy {
    listOf(ColorKey.find("HYPERLINK_COLOR"), ColorKey.find("LINK_FOREGROUND"))
}

internal val linkEditorAttributeKeys: List<TextAttributesKey> by lazy {
    listOf(
        TextAttributesKey.find("CTRL_CLICKABLE"),
        TextAttributesKey.find("FOLLOWED_HYPERLINK_ATTRIBUTES"),
        TextAttributesKey.find("HYPERLINK_ATTRIBUTES"),
    )
}

internal fun accentLinkAttributes(
    existing: TextAttributes?,
    color: Color,
): TextAttributes =
    (existing?.clone() ?: TextAttributes()).apply {
        foregroundColor = color
        effectColor = color
    }

class LinksElement : AccentElement {
    override val id = AccentElementId.LINKS
    override val displayName = "Links"
    private val schemeOwner = EditorSchemeOwner.Element(id)

    override fun apply(color: Color) {
        for (key in linkUiKeys) {
            putAccentUiDefault(key, color)
        }
        val scheme = AyuEditorSchemeScope.activeScheme() ?: return
        for (key in linkEditorColorKeys) {
            AyuEditorSchemeScope.writeColor(scheme, schemeOwner, key, color)
        }
        for (attrKey in linkEditorAttributeKeys) {
            val updated = accentLinkAttributes(scheme.getAttributes(attrKey), color)
            AyuEditorSchemeScope.writeAttributes(scheme, schemeOwner, attrKey, updated)
        }
    }

    override fun revert() {
        for (key in linkUiKeys) {
            putAccentUiDefault(key, null)
        }
        AyuEditorSchemeScope.restore(schemeOwner)
    }
}
