package dev.ayuislands.indent

import dev.ayuislands.accent.AyuVariant

private const val HEX_RADIX = 16
private const val HEX_PAD_LENGTH = 2
private const val PAD_CHAR = '0'
private const val INDENT_COUNT = 6
private const val MIN_ALPHA = 1
private const val MAX_ALPHA = 255
internal const val CUSTOM_PALETTE_TYPE = "CUSTOM"

data class IndentPalette(
    val errorColor: String,
    val accentColor: String,
) {
    internal fun customPalette(
        preset: String?,
        customAlpha: Int,
        highlightErrors: Boolean,
    ): IrPalette {
        val colors = toColorStrings(IndentPreset.effectiveAlpha(preset, customAlpha), highlightErrors)
        return IrPalette(CUSTOM_PALETTE_TYPE, colors.joinToString(", "), colors.size)
    }

    fun toColorStrings(
        alpha: Int,
        highlightErrors: Boolean = true,
    ): List<String> {
        val pyramidSteps = (1..INDENT_COUNT) + (INDENT_COUNT - 1 downTo 2)
        val firstStepAlpha = (alpha * 1 / INDENT_COUNT).coerceIn(MIN_ALPHA, MAX_ALPHA)

        val errorStr =
            if (highlightErrors) {
                val errorAlphaHex = alpha.toString(HEX_RADIX).uppercase().padStart(HEX_PAD_LENGTH, PAD_CHAR)
                errorAlphaHex + errorColor
            } else {
                val alphaHex = firstStepAlpha.toString(HEX_RADIX).uppercase().padStart(HEX_PAD_LENGTH, PAD_CHAR)
                alphaHex + accentColor
            }

        val indentColors =
            pyramidSteps.map { step ->
                val stepAlpha = (alpha * step / INDENT_COUNT).coerceIn(MIN_ALPHA, MAX_ALPHA)
                val stepAlphaHex = stepAlpha.toString(HEX_RADIX).uppercase().padStart(HEX_PAD_LENGTH, PAD_CHAR)
                stepAlphaHex + accentColor
            }

        return listOf(errorStr) + indentColors
    }

    companion object {
        private const val EXTERNAL_ERROR_COLOR = "F27983"

        private val ERROR_COLORS =
            mapOf(
                AyuVariant.MIRAGE to EXTERNAL_ERROR_COLOR,
                AyuVariant.DARK to "F26D78",
                AyuVariant.LIGHT to "FF7383",
            )

        fun forAccent(
            accentHex: String,
            variant: AyuVariant,
        ): IndentPalette {
            val accent = accentHex.removePrefix("#")
            val error = ERROR_COLORS[variant] ?: ERROR_COLORS.getValue(AyuVariant.MIRAGE)
            return IndentPalette(errorColor = error, accentColor = accent)
        }

        fun forExternalAccent(accentHex: String): IndentPalette {
            val accent = accentHex.removePrefix("#")
            return IndentPalette(errorColor = EXTERNAL_ERROR_COLOR, accentColor = accent)
        }
    }
}
