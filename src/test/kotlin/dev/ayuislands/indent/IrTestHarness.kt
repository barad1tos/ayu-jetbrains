package dev.ayuislands.indent

import com.intellij.openapi.application.Application
import dev.ayuislands.accent.resetIntegrationReceipts
import io.mockk.every

internal fun installIrHarness(
    application: Application,
    type: FakePaletteType,
    palette: String,
    colorCount: Int,
): IrHarness {
    val harness = IrHarness(type, palette, colorCount)
    every { application.getService(IrPaletteProvider::class.java) } returns IrPaletteProvider { harness }
    return harness
}

internal fun resetIrBindings() = resetIntegrationReceipts(IndentRainbowSync)

internal class IrHarness(
    var type: FakePaletteType,
    var palette: String,
    var colorCount: Int,
    var shouldFailNextCountAndRollbackPalette: Boolean = false,
    var shouldFailNextPalette: Boolean = false,
) : IrPaletteAccess {
    override val identity: Any get() = this
    var supportedTypes = FakePaletteType.entries.toSet()
    var onCacheRefresh: () -> Unit = {}
    var beforeWrite: (IrPart) -> Unit = {}

    override fun readPalette(): CurrentIrPalette = CurrentIrPalette(IrPalette(type.name, palette, colorCount), type)

    override fun typeValue(name: String): FakePaletteType? = supportedTypes.firstOrNull { it.name == name }

    override fun writePart(
        part: IrPart,
        target: CurrentIrPalette,
    ) {
        beforeWrite(part)
        when (part) {
            IrPart.TYPE -> type = target.typeValue as FakePaletteType
            IrPart.PALETTE -> writePalette(target.palette.palette)
            IrPart.COUNT -> writeCount(target.palette.colorCount)
        }
    }

    private fun writePalette(value: String?) {
        palette = checkNotNull(value)
        if (shouldFailNextPalette) {
            shouldFailNextPalette = false
            error("palette write rejected after mutation")
        }
    }

    private fun writeCount(value: Int) {
        colorCount = value
        if (shouldFailNextCountAndRollbackPalette) {
            shouldFailNextCountAndRollbackPalette = false
            shouldFailNextPalette = true
            error("color count write rejected after mutation")
        }
    }

    override fun updateCache() = onCacheRefresh()
}

internal enum class FakePaletteType {
    DEFAULT,
    CUSTOM,
    RAINBOW,
}
