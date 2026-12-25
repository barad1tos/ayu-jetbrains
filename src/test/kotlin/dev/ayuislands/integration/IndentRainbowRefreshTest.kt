package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.indent.CurrentIrPalette
import dev.ayuislands.indent.IndentPalette
import dev.ayuislands.indent.IndentRainbowPlugin
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.indent.IrPart
import dev.ayuislands.indent.refreshPalette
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
        assertTrue("The adapter must identify the current vendor configuration", access.identity === config)
        val original = access.readPalette()
        val initialEnabled = config.enabled
        val colors = IndentPalette.forAccent("#73D0FF", AyuVariant.MIRAGE).toColorStrings(45, highlightErrors = true)
        val paletteType = checkNotNull(access.typeValue("CUSTOM"))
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
                    IrPart.entries.forEach { access.writePart(it, CurrentIrPalette(target, paletteType)) }
                    access.refreshPalette()
                    assertEquals("Listeners must complete before the palette write returns", listOf(target), observed)
                } finally {
                    IrPart.entries.forEach { access.writePart(it, original) }
                    access.refreshPalette()
                }
                assertEquals("Restoration must publish before returning", listOf(target, original.palette), observed)
            }

            assertEquals(original, access.readPalette())
            assertEquals(initialEnabled, config.enabled)
        } finally {
            Disposer.dispose(lifetime)
        }
    }
}
