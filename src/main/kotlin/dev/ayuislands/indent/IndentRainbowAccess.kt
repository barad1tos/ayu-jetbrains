package dev.ayuislands.indent

import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.theme.EditorSchemeChange
import java.lang.reflect.Field
import java.lang.reflect.Method

internal data class IrPalette(
    val type: String,
    val palette: String?,
    val colorCount: Int,
)

internal data class CurrentIrPalette(
    val palette: IrPalette,
    val typeValue: Any,
)

internal interface IrPaletteAccess {
    val identity: Any

    fun readPalette(): CurrentIrPalette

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

    fun writePalette(
        palette: IrPalette,
        typeValue: Any,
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

internal class ReflectiveIrPaletteAccess(
    override val identity: Any,
    private val paletteTypeField: Field,
    private val customPaletteField: Field,
    private val colorCountField: Field,
    private val updateMethod: Method,
    private val companion: Any,
) : IrPaletteAccess {
    override fun readPalette(): CurrentIrPalette {
        val typeValue = paletteTypeField[identity] ?: error("paletteType field returned null")
        val palette =
            when (val paletteValue = customPaletteField[identity]) {
                null -> null
                is String -> paletteValue
                else -> error("customPalette field returned non-string")
            }
        return CurrentIrPalette(
            palette = IrPalette(enumName(typeValue), palette, colorCountField.getInt(identity)),
            typeValue = typeValue,
        )
    }

    override fun writePart(
        part: IrPart,
        target: CurrentIrPalette,
    ) {
        when (part) {
            IrPart.TYPE -> paletteTypeField[identity] = target.typeValue
            IrPart.PALETTE -> customPaletteField[identity] = target.palette.palette
            IrPart.COUNT -> colorCountField.setInt(identity, target.palette.colorCount)
        }
    }

    override fun updateCache() {
        updateMethod.invoke(companion, identity)
    }
}

internal enum class IrPart { TYPE, PALETTE, COUNT }

internal fun enumName(value: Any): String = (value as? Enum<*>)?.name ?: value.toString()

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
