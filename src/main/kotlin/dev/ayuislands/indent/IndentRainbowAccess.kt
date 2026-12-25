package dev.ayuislands.indent

import com.intellij.openapi.application.ApplicationManager
import dev.ayuislands.theme.EditorSchemeChange

internal data class IrPalette(
    val type: String,
    val palette: String?,
    val colorCount: Int,
)

internal data class CurrentIrPalette(
    val palette: IrPalette,
    val typeValue: Enum<*>,
)

internal fun interface IrPaletteProvider {
    fun current(): IrPaletteAccess?
}

internal interface IrPaletteAccess {
    val identity: Any

    fun readPalette(): CurrentIrPalette

    fun typeValue(name: String): Enum<*>?

    fun writePart(
        part: IrPart,
        target: CurrentIrPalette,
    )

    fun updateCache()
}

internal fun IrPaletteAccess.refreshPalette() {
    updateCache()
    // Notify editor listeners through the same public path as our scheme overrides.
    EditorSchemeChange.publish()
}

internal enum class IrPart { TYPE, PALETTE, COUNT }

internal fun currentIndentRainbowPaletteAccess(): IrPaletteAccess? =
    ApplicationManager.getApplication().getService(IrPaletteProvider::class.java)?.current()
