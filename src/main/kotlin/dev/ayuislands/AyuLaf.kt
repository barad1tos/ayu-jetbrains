package dev.ayuislands

import com.intellij.ide.ui.LafManager
import com.intellij.ide.ui.laf.UIThemeLookAndFeelInfo
import javax.swing.SwingUtilities

internal interface AyuTheme {
    val id: String
    val name: String
}

object AyuLaf {
    private var ownedThemeChange: OwnedThemeChange? = null

    fun currentThemeName(lafManager: LafManager = LafManager.getInstance()): String =
        PlatformThemes.currentName(lafManager)

    internal fun currentTheme(manager: LafManager = LafManager.getInstance()): AyuTheme? =
        PlatformThemes.current(manager)

    internal fun installedThemes(manager: LafManager = LafManager.getInstance()): List<AyuTheme> =
        PlatformThemes.installed(manager)

    internal fun refreshThemeUi(lafManager: LafManager = LafManager.getInstance()) {
        lafManager.updateUI()
    }

    fun switchToThemeByName(
        themeName: String,
        shouldLockEditorScheme: Boolean,
        shouldApplyLater: Boolean,
    ): Boolean {
        val lafManager = LafManager.getInstance()
        val target = PlatformThemes.find(lafManager, themeName) ?: return false
        val apply = {
            switchTheme(lafManager, target, shouldLockEditorScheme)
        }
        if (shouldApplyLater) {
            SwingUtilities.invokeLater(apply)
        } else {
            apply()
        }
        return true
    }

    internal fun switchOwnedTheme(
        lafManager: LafManager,
        target: AyuTheme,
    ) {
        check(SwingUtilities.isEventDispatchThread()) { "Owned theme switches require the EDT" }
        val previous = ownedThemeChange
        ownedThemeChange = OwnedThemeChange(lafManager, target)
        try {
            switchTheme(lafManager, target, shouldLockEditorScheme = true)
        } finally {
            ownedThemeChange = previous
        }
    }

    internal fun ownsThemeChange(source: LafManager): Boolean {
        val change = ownedThemeChange ?: return false
        return change.manager === source && change.target == currentTheme(source)
    }

    private fun switchTheme(
        manager: LafManager,
        target: AyuTheme,
        shouldLockEditorScheme: Boolean,
    ) {
        PlatformThemes.select(manager, target, shouldLockEditorScheme)
        refreshThemeUi(manager)
    }

    private data class OwnedThemeChange(
        val manager: LafManager,
        val target: AyuTheme,
    )

    // Public SDK boundary for the existing theme lookup and the scheme-locking setter.
    @Suppress("UnstableApiUsage")
    private object PlatformThemes {
        fun currentName(manager: LafManager): String = manager.currentUIThemeLookAndFeel?.name.orEmpty()

        fun current(manager: LafManager): AyuTheme? = manager.currentUIThemeLookAndFeel?.let(::ThemeReference)

        fun installed(manager: LafManager): List<AyuTheme> = manager.installedThemes.map(::ThemeReference).toList()

        fun find(
            manager: LafManager,
            name: String,
        ): AyuTheme? = manager.installedThemes.firstOrNull { it.name == name }?.let(::ThemeReference)

        fun select(
            manager: LafManager,
            target: AyuTheme,
            lockScheme: Boolean,
        ) {
            require(target is ThemeReference) { "Theme did not come from the platform" }
            manager.setCurrentLookAndFeel(target.theme, lockScheme)
        }

        private class ThemeReference(
            val theme: UIThemeLookAndFeelInfo,
        ) : AyuTheme {
            override val id: String get() = theme.id
            override val name: String get() = theme.name

            override fun equals(other: Any?): Boolean = other is ThemeReference && theme === other.theme

            override fun hashCode(): Int = System.identityHashCode(theme)
        }
    }
}
