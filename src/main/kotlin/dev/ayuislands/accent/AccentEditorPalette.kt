package dev.ayuislands.accent

import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.TextAttributes
import java.awt.Color

internal object AccentEditorPalette {
    private const val TAB_UNDERLINE = "TAB_UNDERLINE"

    val colorKeys: List<ColorKey> =
        listOf(
            ColorKey.find("BUTTON_BACKGROUND"),
            ColorKey.find("WARNING_FOREGROUND"),
            ColorKey.find(TAB_UNDERLINE),
        )

    val tabUnderline: ColorKey
        get() = ColorKey.find(TAB_UNDERLINE)

    private data class AttributeOverride(
        val key: String,
        val tintForeground: Boolean = false,
        val tintEffect: Boolean = false,
        val tintErrorStripe: Boolean = false,
    )

    private val overrides =
        listOf(
            AttributeOverride("BOOKMARKS_ATTRIBUTES", tintErrorStripe = true),
            AttributeOverride("DEBUGGER_INLINED_VALUES_MODIFIED", tintForeground = true),
            AttributeOverride("LIVE_TEMPLATE_ATTRIBUTES", tintEffect = true),
            AttributeOverride("LOG_INFO_OUTPUT", tintForeground = true),
            AttributeOverride("RUNTIME_ERROR", tintEffect = true),
            AttributeOverride("SMART_COMPLETION_STATISTICAL_MATCHED_ITEM", tintForeground = true),
            AttributeOverride("TEXT_STYLE_WARNING", tintEffect = true),
            AttributeOverride("TODO_DEFAULT_ATTRIBUTES", tintForeground = true),
            AttributeOverride("WARNING_ATTRIBUTES", tintEffect = true, tintErrorStripe = true),
        )

    /** Read each entry on demand so scheme writes can interleave with subsequent reads. */
    fun attributes(
        accent: Color,
        readAttributes: (TextAttributesKey) -> TextAttributes?,
    ): Sequence<Pair<TextAttributesKey, TextAttributes>> =
        overrides.asSequence().map { override ->
            val key = TextAttributesKey.find(override.key)
            val updated = readAttributes(key)?.clone() ?: TextAttributes()
            if (override.tintForeground) updated.foregroundColor = accent
            if (override.tintEffect) updated.effectColor = accent
            if (override.tintErrorStripe) updated.errorStripeColor = accent
            key to updated
        }
}
