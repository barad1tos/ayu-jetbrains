package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.components.service
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.studio.StudioService

/**
 * Builds a fresh group for the chip's context menu. Pin always pins the current accent.
 * The popup builds its own actions in the same order and can toggle a pin through
 * its captured session. `QuickSwitcherActionParityTest` checks the menu order.
 */
object QuickSwitcherActionGroup {
    fun build(): DefaultActionGroup =
        DefaultActionGroup().apply {
            add(PinAccentAction())
            add(RandomAccentAction())
            add(LighterAccentAction())
            add(DarkerAccentAction())
            add(CopyHexAction())
        }
}

internal class QuickSwitcherAccentAccess(
    val currentContext: () -> AccentContext?,
    val read: () -> AccentHex?,
    val write: (AccentHex) -> Unit,
) {
    fun transform(change: (AccentHex) -> AccentHex) {
        read()?.let { write(change(it)) }
    }
}

internal fun QuickSwitcherAccentAccess?.hasQuickSwitcherContext(): Boolean =
    this != null || service<StudioService>().application.quickSwitcherContext() != null
