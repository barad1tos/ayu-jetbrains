package dev.ayuislands.accent.elements

import com.intellij.openapi.editor.colors.ColorKey
import dev.ayuislands.accent.AccentElement
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.putAccentUiDefault
import dev.ayuislands.theme.AyuEditorSchemeScope
import dev.ayuislands.theme.EditorSchemeOwner
import java.awt.Color
import javax.swing.SwingUtilities

internal val progressBarUiKeys = listOf("ProgressBar.foreground", "ProgressBar.progressCounterBackground")

internal val progressBarEditorKey: ColorKey
    get() = ColorKey.find("PROGRESS_BAR_TRACK")

class ProgressBarElement : AccentElement {
    override val id = AccentElementId.PROGRESS_BAR
    override val displayName = "Progress Bar"
    private val schemeOwner = EditorSchemeOwner.Element(id)

    override fun apply(color: Color) {
        val scheme = AyuEditorSchemeScope.activeScheme()
        for (key in progressBarUiKeys) {
            putAccentUiDefault(key, color)
        }
        if (scheme == null) return
        runOnEdt {
            AyuEditorSchemeScope.writeColor(scheme, schemeOwner, progressBarEditorKey, color)
        }
    }

    override fun revert() {
        for (key in progressBarUiKeys) {
            putAccentUiDefault(key, null)
        }
        runOnEdt {
            AyuEditorSchemeScope.restore(schemeOwner)
        }
    }

    private inline fun runOnEdt(crossinline block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            block()
        } else {
            SwingUtilities.invokeLater { block() }
        }
    }
}
