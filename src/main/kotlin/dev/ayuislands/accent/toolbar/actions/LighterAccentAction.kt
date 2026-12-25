package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import dev.ayuislands.accent.color.AccentHsl
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.StudioService

/** Lightens the confirmed accent by one lightness step. */
class LighterAccentAction internal constructor(
    private val capturedAccent: QuickSwitcherAccentAccess?,
) : DumbAwareAction("Lighter", "Lighten the current accent by 5%", null) {
    constructor() : this(null)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible =
            LicenseChecker.canEditPremiumSettings() &&
            capturedAccent.hasQuickSwitcherContext()
    }

    override fun actionPerformed(event: AnActionEvent) {
        if (!LicenseChecker.canEditPremiumSettings()) return
        if (capturedAccent != null) {
            capturedAccent.transform(AccentHsl::lighten)
        } else {
            service<StudioService>().application.changeQuickSwitcherAccent { _, color ->
                color?.let(AccentHsl::lighten)
            }
        }
    }
}
