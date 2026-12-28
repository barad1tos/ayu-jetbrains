package dev.ayuislands.onboarding

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OnboardingComponentsTest {
    @Test
    fun `welcome card keeps the title readable on the fixed card surface`() {
        val content =
            CardLabelContent(
                title = "Ayu Islands Mirage",
                subtitle = "Balanced contrast",
                footnote = "Includes syntax tuning",
            )
        val card = WelcomeCard(content, WelcomeCardStyle.CHOICE)
        card.applySize(WelcomeSize.SPACIOUS)

        val titleLabel = assertIs<com.intellij.ui.components.JBLabel>(card.components[0])
        assertEquals("Ayu Islands Mirage", titleLabel.text)
        val contrast = WcagForeground.contrastRatio(titleLabel.foreground, OnboardingCardChrome.CARD_BG_COLOR)
        assertTrue(contrast >= WcagForeground.TextTarget.PRIMARY_TEXT.minRatio)

        val subtitleLabel = assertIs<com.intellij.ui.components.JBLabel>(card.components[2])
        assertEquals("Balanced contrast", subtitleLabel.text)
        assertEquals(OnboardingColors.MUTED, subtitleLabel.foreground)
    }

    @Test
    fun `footer descriptions keep regular weight when the platform supplies bold labels`() {
        val card = WelcomeCard(CardLabelContent("Plugin Sync", "CodeGlance + IR"), WelcomeCardStyle.FOOTER)
        val title = assertIs<com.intellij.ui.components.JBLabel>(card.components[0])
        val description = assertIs<com.intellij.ui.components.JBLabel>(card.components[2])
        description.font = description.font.deriveFont(Font.BOLD)
        val family = description.font.family

        for (size in listOf(WelcomeSize.SPACIOUS, WelcomeSize.COMPACT, WelcomeSize.SPACIOUS)) {
            card.applySize(size)
            assertTrue(title.font.isBold)
            assertEquals(Font.PLAIN, description.font.style)
            assertEquals(family, description.font.family)
        }
    }

    @Test
    fun `paintCardChrome paints the idle Ayu card fill instead of platform defaults`() {
        val image = BufferedImage(CARD_WIDTH, CARD_HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.paintCardChrome(
                CARD_WIDTH,
                CARD_HEIGHT,
                hovered = false,
                tintColor = OnboardingColors.ACCENT,
            )
        } finally {
            graphics.dispose()
        }

        val center = Color(image.getRGB(CARD_WIDTH / 2, CARD_HEIGHT / 2), true)
        assertEquals(
            OnboardingCardChrome.CARD_BG_COLOR.rgb,
            center.rgb,
            "Idle onboarding cards must render with the Ayu card fill.",
        )
        assertEquals(255, center.alpha, "Idle card fill must be opaque for readable text.")
    }

    @Test
    fun `paintCardChrome uses translucent accent tint on hovered cards`() {
        val image = BufferedImage(CARD_WIDTH, CARD_HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.paintCardChrome(
                CARD_WIDTH,
                CARD_HEIGHT,
                hovered = true,
                tintColor = OnboardingColors.ACCENT,
            )
        } finally {
            graphics.dispose()
        }

        val center = Color(image.getRGB(CARD_WIDTH / 2, CARD_HEIGHT / 2), true)
        assertNotEquals(
            OnboardingCardChrome.CARD_BG_COLOR.rgb,
            center.rgb,
            "Hovered onboarding cards must use the accent gradient instead of the idle fill.",
        )
        assertTrue(center.alpha in 1 until 255, "Hover tint must stay translucent over the card surface.")

        val topHighlight = Color(image.getRGB(CARD_WIDTH / 2, 2), true)
        assertTrue(topHighlight.alpha > 0, "The glass highlight must remain visible above the hover tint.")
        assertNotEquals(center.rgb, topHighlight.rgb, "The highlight strip must visibly differ from the card center.")
    }

    @Test
    fun `one set of labels stays readable across variants and all button states`() {
        val palette = WelcomePalette()
        val emphasis = palette.emphasis
        val surface = palette.surface
        val muted = palette.muted
        for (variant in AyuVariant.entries + null) {
            palette.variant = variant
            val card = palette.cardFill(OnboardingCardChrome.CARD_BG_COLOR)
            for (ink in listOf(palette.text, muted, emphasis)) {
                for (fill in listOfNotNull(card, surface, palette.lightTint)) {
                    assertTextContrast(ink, fill)
                }
            }
            assertButtonContrast(palette.button(true))
            assertButtonContrast(palette.button(false))
        }
        assertEquals(OnboardingColors.SURFACE.rgb, surface.rgb)
        assertEquals(OnboardingColors.ACCENT.rgb, emphasis.rgb)
        assertEquals(OnboardingColors.MUTED.rgb, muted.rgb)
    }

    private fun assertButtonContrast(button: StyledButtonPalette) {
        for (fill in listOf(button.fillDefault, button.fillHover, button.fillPressed)) {
            assertTextContrast(button.textColor, fill)
        }
    }

    private fun assertTextContrast(
        ink: Color,
        fill: Color,
    ) {
        val ratio = WcagForeground.contrastRatio(ink, fill)
        assertTrue(ratio >= WcagForeground.TextTarget.PRIMARY_TEXT.minRatio, "$ink on $fill measured $ratio")
    }

    private companion object {
        const val CARD_WIDTH = 96
        const val CARD_HEIGHT = 64
    }
}
