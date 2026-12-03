package dev.ayuislands.studio.session

import com.intellij.ide.ui.LafManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.AyuLaf
import dev.ayuislands.AyuTheme
import javax.swing.LookAndFeel
import javax.swing.UIManager

internal data class StudioThemeState(
    val theme: AyuTheme?,
    val lookAndFeel: LookAndFeel,
    val scheme: EditorColorsScheme,
)

internal interface StudioThemeHost {
    fun observe(): StudioThemeState

    fun installed(): List<AyuTheme>

    fun switchTo(theme: AyuTheme)
}

/** The caller supplies the EDT dispatcher for all platform reads and writes. */
internal class StudioIdeThemeHost : StudioThemeHost {
    override fun observe(): StudioThemeState =
        StudioThemeState(
            AyuLaf.currentTheme(),
            checkNotNull(UIManager.getLookAndFeel()),
            EditorColorsManager.getInstance().globalScheme,
        )

    override fun installed(): List<AyuTheme> = AyuLaf.installedThemes()

    override fun switchTo(theme: AyuTheme) = AyuLaf.switchOwnedTheme(LafManager.getInstance(), theme)
}
