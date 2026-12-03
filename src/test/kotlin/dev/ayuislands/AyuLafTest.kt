package dev.ayuislands

import com.intellij.ide.ui.LafManager
import com.intellij.ide.ui.laf.UIThemeLookAndFeelInfo
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.studio.session.StudioIdeThemeHost
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AyuLafTest {
    @Test
    fun `owned native refresh locks the editor scheme and ignores a foreign selection`() {
        val manager = managerWithThemes()
        val schemes = mockk<EditorColorsManager>()
        val scheme = mockk<EditorColorsScheme>()
        mockkStatic(LafManager::class, EditorColorsManager::class) {
            every { LafManager.getInstance() } returns manager
            every { EditorColorsManager.getInstance() } returns schemes
            every { schemes.globalScheme } returns scheme
            val host = StudioIdeThemeHost()
            val requested = host.installed().single { it.name == "Ayu Light" }
            SwingUtilities.invokeAndWait {
                host.switchTo(requested)
                val observed = host.observe()
                assertSame(scheme, observed.scheme)
                assertEquals("external", observed.theme?.id)
                assertFalse(AyuLaf.ownsThemeChange(manager))
            }
        }
    }

    @Suppress("UnstableApiUsage") // The fixture exercises the public SDK adapter with its native argument types.
    private fun managerWithThemes(): LafManager {
        val manager = mockk<LafManager>()
        val dark = mockk<UIThemeLookAndFeelInfo>()
        val light = mockk<UIThemeLookAndFeelInfo>()
        val external = mockk<UIThemeLookAndFeelInfo>()
        every { dark.name } returns "Ayu Dark"
        every { light.name } returns "Ayu Light"
        every { external.name } returns "IDE Default"
        every { external.id } returns "external"
        var selected: UIThemeLookAndFeelInfo? = dark
        every { manager.installedThemes } returns sequenceOf(dark, light, external)
        every { manager.currentUIThemeLookAndFeel } answers { selected }
        every { manager.setCurrentLookAndFeel(any(), any()) } answers {
            assertTrue(secondArg<Boolean>())
            selected = firstArg<UIThemeLookAndFeelInfo>()
        }
        every { manager.updateUI() } answers {
            assertTrue(AyuLaf.ownsThemeChange(manager))
            AyuIslandsLafListener().lookAndFeelChanged(manager)
            selected = null
            assertFalse(AyuLaf.ownsThemeChange(manager))
            selected = external
            assertFalse(AyuLaf.ownsThemeChange(manager))
        }
        return manager
    }
}
