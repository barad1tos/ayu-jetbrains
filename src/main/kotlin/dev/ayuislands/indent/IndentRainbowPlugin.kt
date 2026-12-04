package dev.ayuislands.indent

import com.intellij.openapi.application.ApplicationManager
import indent.rainbow.settings.IrCachedData
import indent.rainbow.settings.IrColorsPaletteType
import indent.rainbow.settings.IrConfig

/** Loaded through the optional Indent Rainbow plugin descriptor. */
internal class IndentRainbowPlugin : IrPaletteProvider {
    override fun current(): IrPaletteAccess? =
        ApplicationManager.getApplication().getService(IrConfig::class.java)?.let(::PluginPaletteAccess)
}

private class PluginPaletteAccess(
    private val config: IrConfig,
) : IrPaletteAccess {
    override val identity: Any get() = config

    override fun readPalette(): CurrentIrPalette =
        CurrentIrPalette(
            IrPalette(config.paletteType.name, config.customPalette, config.customPaletteNumberColors),
            typeValue = config.paletteType,
        )

    override fun typeValue(name: String): IrColorsPaletteType? =
        IrColorsPaletteType.entries.firstOrNull { it.name == name }

    override fun writePart(
        part: IrPart,
        target: CurrentIrPalette,
    ) {
        when (part) {
            IrPart.TYPE -> config.paletteType = target.typeValue as IrColorsPaletteType
            IrPart.PALETTE -> config.customPalette = checkNotNull(target.palette.palette)
            IrPart.COUNT -> config.customPaletteNumberColors = target.palette.colorCount
        }
    }

    override fun updateCache() {
        IrCachedData.update(config)
    }
}
