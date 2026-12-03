package dev.ayuislands

import com.intellij.ide.ui.LafManager
import com.intellij.ide.ui.laf.UIThemeLookAndFeelInfo
import io.mockk.every
import io.mockk.mockk
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AyuLafTest {
    @Test
    fun `owned native refresh locks the editor scheme and ignores a foreign selection`() {
        val manager = managerWithThemes()
        val requested = AyuLaf.installedThemes(manager).single { it.id == "light" }
        SwingUtilities.invokeAndWait {
            AyuLaf.switchOwnedTheme(manager, requested)
            assertFalse(AyuLaf.ownsThemeChange(manager))
        }
        assertEquals("external", AyuLaf.currentTheme(manager)?.id)
    }

    @Suppress("UnstableApiUsage") // The fixture exercises the public SDK adapter with its native argument types.
    private fun managerWithThemes(): LafManager {
        val manager = mockk<LafManager>()
        val dark = mockk<UIThemeLookAndFeelInfo>()
        val light = mockk<UIThemeLookAndFeelInfo>()
        val external = mockk<UIThemeLookAndFeelInfo>()
        every { dark.id } returns "dark"
        every { light.id } returns "light"
        every { external.id } returns "external"
        var selected = dark
        every { manager.installedThemes } returns sequenceOf(dark, light, external)
        every { manager.currentUIThemeLookAndFeel } answers { selected }
        every { manager.setCurrentLookAndFeel(any(), any()) } answers {
            assertTrue(secondArg<Boolean>())
            selected = firstArg<UIThemeLookAndFeelInfo>()
        }
        every { manager.updateUI() } answers {
            assertTrue(AyuLaf.ownsThemeChange(manager))
            AyuIslandsLafListener().lookAndFeelChanged(manager)
            selected = external
            assertFalse(AyuLaf.ownsThemeChange(manager))
        }
        return manager
    }
}
