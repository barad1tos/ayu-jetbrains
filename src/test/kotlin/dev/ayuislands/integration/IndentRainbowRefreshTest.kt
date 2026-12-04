package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.indent.IndentPalette
import dev.ayuislands.indent.IndentRainbowPlugin
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.indent.ResolvedIrState
import indent.rainbow.IrColorsPaletteNew
import indent.rainbow.settings.IrCachedData
import indent.rainbow.settings.IrConfig
import javax.swing.SwingUtilities

class IndentRainbowRefreshTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testSwingRefreshPublishesSynchronously() {
        val application = ApplicationManager.getApplication()
        val config = IrConfig.INSTANCE
        // This fixture disables Marketplace plugin descriptors and supplies the vendor types on its classpath.
        val access = checkNotNull(IndentRainbowPlugin().current())
        val resolved = ResolvedIrState(access)
        assertTrue("The adapter must identify the current vendor configuration", resolved.isTarget(config))
        val original = resolved.readPalette()
        val initialEnabled = config.enabled
        val colors = IndentPalette.forAccent("#73D0FF", AyuVariant.MIRAGE).toColorStrings(45, highlightErrors = true)
        val paletteType = checkNotNull(resolved.typeValue("CUSTOM"))
        val target = IrPalette(paletteType.name, colors.joinToString(", "), colors.size)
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
                    resolved.writePalette(target, paletteType)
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
}
