package dev.ayuislands.indent

import dev.ayuislands.settings.AyuIslandsState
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

internal class ResolvedIrState(
    private val native: IrPaletteAccess,
) {
    var checkpoint: IrCheckpoint? = null

    fun readPalette(): CurrentIrPalette = native.readPalette()

    fun typeValue(name: String): Enum<*>? = native.typeValue(name)

    fun writePalette(
        palette: IrPalette,
        typeValue: Enum<*>,
    ) {
        val target = CurrentIrPalette(palette, typeValue)
        val receipt = checkpoint
        for (part in IrPart.entries) {
            if (receipt == null) writePart(part, target) else receipt.write(this, part, target)
        }
        refresh()
    }

    fun isTarget(candidate: Any?): Boolean = native.identity === candidate

    fun writePart(
        part: IrPart,
        target: CurrentIrPalette,
    ) = native.writePart(part, target)

    fun refresh() {
        native.updateCache()
        // IR's refresh helper invalidates PSI through an internal IDE API.
        // Notify editor listeners through the same public path as our scheme overrides.
        EditorSchemeChange.publish()
        checkpoint?.refreshed()
    }
}

internal enum class IrPart { TYPE, PALETTE, COUNT }

internal fun AyuIslandsState.storeIrBase(palette: IrPalette) {
    irBaseType = palette.type
    irBasePalette = palette.palette
    irBaseColorCount = palette.colorCount
}

internal fun AyuIslandsState.storeIrApplied(palette: IrPalette) {
    irAppliedType = palette.type
    irAppliedPalette = palette.palette
    irAppliedColorCount = palette.colorCount
}

internal fun AyuIslandsState.irBasePalette(): IrPalette? =
    IrPalette(
        type = irBaseType ?: return null,
        palette = irBasePalette,
        colorCount = irBaseColorCount,
    )

internal fun AyuIslandsState.irAppliedPalette(): IrPalette? =
    IrPalette(
        type = irAppliedType ?: return null,
        palette = irAppliedPalette ?: return null,
        colorCount = irAppliedColorCount,
    )

internal fun AyuIslandsState.irPendingPalette(): IrPalette? =
    IrPalette(
        type = irAppliedType ?: return null,
        palette = irAppliedPalette,
        colorCount = irAppliedColorCount,
    )
