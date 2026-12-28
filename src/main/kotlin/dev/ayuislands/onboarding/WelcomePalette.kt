package dev.ayuislands.onboarding

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import dev.ayuislands.accent.AyuVariant
import java.awt.Color
import java.awt.Font

private const val HOVER_TINT = 0.08
private const val PRESS_TINT = 0.16

/** Visual palette for one styled-button variant — drives fill, border, highlight colors. */
internal data class StyledButtonPalette(
    val fillDefault: Color,
    val fillHover: Color,
    val fillPressed: Color,
    val border: Color,
    val highlight: Color,
    val textColor: Color,
    val textWeight: Int,
)

private val ACCENT_PALETTE =
    StyledButtonPalette(
        fillDefault = OnboardingColors.ACCENT,
        fillHover = OnboardingColors.ACCENT_HOVER,
        fillPressed = OnboardingColors.ACCENT_PRESSED,
        border = OnboardingColors.ACCENT_BORDER,
        highlight = OnboardingColors.ACCENT_HIGHLIGHT,
        textColor = OnboardingColors.ACCENT_TEXT,
        textWeight = Font.BOLD,
    )

private val SECONDARY_PALETTE =
    StyledButtonPalette(
        fillDefault = OnboardingColors.SECONDARY_BG,
        fillHover = OnboardingColors.SECONDARY_HOVER,
        fillPressed = OnboardingColors.SECONDARY_PRESSED,
        border = OnboardingColors.SECONDARY_BORDER,
        highlight = OnboardingColors.SECONDARY_HIGHLIGHT,
        textColor = OnboardingColors.SECONDARY_TEXT,
        textWeight = Font.PLAIN,
    )

/** The bundled variants use the same surfaces in their standard and Islands themes. */
private class Tones(
    variant: AyuVariant,
    surfaceHex: String,
    cardHex: String,
    textHex: String,
    mutedHex: String,
    borderHex: String,
    emphasisHex: String = variant.defaultAccent,
) {
    val surface: Color = Color.decode(surfaceHex)
    val card: Color = Color.decode(cardHex)
    val text: Color = Color.decode(textHex)
    val muted: Color = Color.decode(mutedHex)
    val border: Color = Color.decode(borderHex)
    private val accent: Color = Color.decode(variant.defaultAccent)
    val emphasis: Color = Color.decode(emphasisHex)
    val primary =
        ACCENT_PALETTE.copy(
            fillDefault = accent,
            fillHover = ColorUtil.mix(accent, surface, HOVER_TINT),
            fillPressed = ColorUtil.mix(accent, surface, PRESS_TINT),
            border = emphasis,
        )
    val secondary =
        SECONDARY_PALETTE.copy(
            fillDefault = card,
            fillHover = ColorUtil.mix(card, text, HOVER_TINT),
            fillPressed = ColorUtil.mix(card, text, PRESS_TINT),
            border = border,
            textColor = text,
        )
}

private val mirage = Tones(AyuVariant.MIRAGE, "#242936", "#282E3B", "#CCCAC2", "#A8AFC0", "#454C5D")
private val dark = Tones(AyuVariant.DARK, "#10141C", "#141821", "#BFBDB6", "#9DA4AE", "#353C48")
private val light = Tones(AyuVariant.LIGHT, "#F8F9FA", "#FFFFFF", "#575F66", "#626971", "#D4D8DF", "#995C09")
private val lightHover: Color = Color.decode("#FFF5E5")

/** Local paint bindings keep the same labels, buttons and viewport throughout a preview. */
internal class WelcomePalette(
    var variant: AyuVariant? = null,
) {
    private val tones: Tones?
        get() =
            when (variant) {
                AyuVariant.MIRAGE -> mirage
                AyuVariant.DARK -> dark
                AyuVariant.LIGHT -> light
                null -> null
            }

    val surface: Color = JBColor.lazy { tones?.surface ?: OnboardingColors.SURFACE }
    val text: Color = JBColor.lazy { tones?.text ?: OnboardingColors.TEXT }
    val muted: Color = JBColor.lazy { tones?.muted ?: OnboardingColors.MUTED }
    val emphasis: Color = JBColor.lazy { tones?.emphasis ?: OnboardingColors.ACCENT }
    val border: Color = JBColor.lazy { tones?.border ?: OnboardingCardChrome.CARD_BORDER_COLOR }
    val lightTint: Color? get() = lightHover.takeIf { variant == AyuVariant.LIGHT }

    fun cardFill(default: Color): Color = tones?.card ?: default

    fun button(primary: Boolean): StyledButtonPalette =
        if (primary) tones?.primary ?: ACCENT_PALETTE else tones?.secondary ?: SECONDARY_PALETTE
}
