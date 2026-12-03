package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.indent.CurrentIrPalette
import dev.ayuislands.indent.IndentPalette
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.indent.IrPaletteAccess
import dev.ayuislands.indent.IrPart
import dev.ayuislands.indent.ResolvedIrState
import indent.rainbow.IrColorsPaletteNew
import indent.rainbow.settings.IrCachedData
import indent.rainbow.settings.IrColorsPaletteType
import indent.rainbow.settings.IrConfig
import javax.swing.SwingUtilities

class IndentRainbowRefreshTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testSwingRefreshPublishesSynchronously() {
        val application = ApplicationManager.getApplication()
        val config = IrConfig.INSTANCE
        val access = VendorPaletteAccess(config)
        val resolved = ResolvedIrState(access)
        val original = resolved.readPalette()
        val initialEnabled = config.enabled
        val colors = IndentPalette.forAccent("#73D0FF", AyuVariant.MIRAGE).toColorStrings(45, highlightErrors = true)
        val target = IrPalette(IrColorsPaletteType.CUSTOM.name, colors.joinToString(", "), colors.size)
        val observed = mutableListOf<IrPalette>()
        val lifetime = Disposer.newDisposable("IndentRainbowRefreshTest.listener")

        try {
            application.messageBus.connect(lifetime).subscribe(
                EditorColorsManager.TOPIC,
                EditorColorsListener {
                    assertTrue("Editor listeners must run inside the write action", application.isWriteAccessAllowed)
                    val expected = IrColorsPaletteNew.parse(config.customPalette)
                    val cached = IrCachedData.get(config).customColorPalette
                    assertEquals(
                        "The cache must update before editor listeners run",
                        expected?.indentColors?.toList(),
                        cached?.indentColors?.toList(),
                    )
                    assertEquals(expected?.errorColor, cached?.errorColor)
                    observed += access.readPalette().palette
                },
            )

            SwingUtilities.invokeAndWait {
                assertFalse("Swing callback must start outside a write action", application.isWriteAccessAllowed)
                IrCachedData.get(config)
                try {
                    resolved.writePalette(target, IrColorsPaletteType.CUSTOM)
                    assertEquals("Listeners must complete before the palette write returns", listOf(target), observed)
                } finally {
                    resolved.writePalette(original.palette, original.typeValue)
                }
                assertEquals("Restoration must publish before returning", listOf(target, original.palette), observed)
            }

            assertEquals(original, resolved.readPalette())
            assertEquals(initialEnabled, config.enabled)
        } finally {
            Disposer.dispose(lifetime)
        }
    }

    private class VendorPaletteAccess(
        private val config: IrConfig,
    ) : IrPaletteAccess {
        override val identity: Any get() = config

        override fun readPalette(): CurrentIrPalette =
            CurrentIrPalette(
                IrPalette(config.paletteType.name, config.customPalette, config.customPaletteNumberColors),
                typeValue = config.paletteType,
            )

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
}
