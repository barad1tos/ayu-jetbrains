package dev.ayuislands.accent.toolbar

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.components.service
import dev.ayuislands.studio.StudioService
import javax.swing.JComponent

/**
 * Toolbar widget that consolidates Ayu variant + accent + related toggles +
 * quick actions behind one chip in `MainToolbarRight`. The chip itself is FREE;
 * the popup keeps free controls visible and replaces premium controls with one
 * explanatory card when the current entitlement is not licensed.
 *
 * The toolbar uses Studio's confirmed visibility and theme context. Entitlement
 * gates individual popup actions while the chip stays available to Free users.
 */
class QuickSwitcherWidgetAction :
    AnAction(),
    CustomComponentAction {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = service<StudioService>().application.quickSwitcherContext() != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        // No-op — the chip's MouseListener handles click routing directly. The platform
        // still calls this for keyboard activation; we leave it inert because there is no
        // meaningful "default" action (variant? accent? popup?). The popup must open from
        // a mouse coord anchor on the chip itself.
    }

    override fun createCustomComponent(
        presentation: Presentation,
        place: String,
    ): JComponent = QuickSwitcherChipComponent()

    override fun updateCustomComponent(
        component: JComponent,
        presentation: Presentation,
    ) {
        (component as? QuickSwitcherChipComponent)?.refreshFromFocusedProject()
    }
}
