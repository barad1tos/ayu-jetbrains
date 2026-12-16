package dev.ayuislands.accent.toolbar

import com.intellij.icons.AllIcons
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.toolbar.actions.CopyHexAction
import dev.ayuislands.accent.toolbar.actions.DarkerAccentAction
import dev.ayuislands.accent.toolbar.actions.LighterAccentAction
import dev.ayuislands.accent.toolbar.actions.PinAccentAction
import dev.ayuislands.accent.toolbar.actions.QuickSwitcherAccentAccess
import dev.ayuislands.accent.toolbar.actions.RandomAccentAction
import dev.ayuislands.accent.toolbar.popup.Density
import dev.ayuislands.accent.toolbar.popup.IconPillButton
import java.awt.FlowLayout
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Quick-actions row inside the quick-switcher popup. Premium mode shows five
 * 28x28 icon-only [IconPillButton] pills in the canonical order
 * (Pin → Random → Lighter → Darker → Copy Hex); free mode keeps Copy Hex.
 *
 * Icon choices (primary form, all verified present in 2025.1 `AllIcons.*`):
 *   - Pin     → `AllIcons.Actions.PinTab`
 *   - Random  → `AllIcons.Actions.Refresh`
 *   - Lighter → `AllIcons.General.ChevronUp`
 *   - Darker  → `AllIcons.General.ChevronDown`
 *   - CopyHex → `AllIcons.Actions.Copy`
 */
internal class QuickSwitcherQuickActionsRow(
    private val anchor: JComponent,
    context: AccentContext,
    private val showPremiumActions: Boolean = true,
    submitPin: (() -> Unit)? = null,
    capturedAccent: QuickSwitcherAccentAccess? = null,
) {
    private val pin =
        if (showPremiumActions && context is AccentContext.Ayu) {
            IconPillButton(PinAccentAction(submitPin), anchor, AllIcons.Actions.PinTab)
        } else {
            null
        }

    val component: JPanel =
        JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(Density.ACTION_GAP), 0)).apply {
            isOpaque = false
            pin?.let { add(it) }
            if (showPremiumActions) {
                add(IconPillButton(RandomAccentAction(capturedAccent), anchor, AllIcons.Actions.Refresh))
                add(IconPillButton(LighterAccentAction(capturedAccent), anchor, AllIcons.General.ChevronUp))
                add(IconPillButton(DarkerAccentAction(capturedAccent), anchor, AllIcons.General.ChevronDown))
            }
            add(IconPillButton(CopyHexAction(capturedAccent), anchor, AllIcons.Actions.Copy))
        }

    fun setCommandsEnabled(
        enabled: Boolean,
        hasColor: Boolean,
        hasProject: Boolean,
    ) {
        component.components.filterIsInstance<IconPillButton>().forEach { button ->
            button.isEnabled = enabled &&
                when (button.action) {
                    is PinAccentAction -> hasProject && hasColor
                    is RandomAccentAction -> true
                    else -> hasColor
                }
        }
    }

    fun showProjectPin(accent: AccentResolutionChain?) {
        val button = pin ?: return
        val description =
            if (accent?.winner?.source == AccentResolver.Source.PROJECT_OVERRIDE) {
                "Unpin the accent from the focused project"
            } else {
                button.action.templatePresentation.description
            }
        button.toolTipText = description
        button.accessibleContext.accessibleName = description
    }
}
