package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.logAccentPinFailure

/** Pins the confirmed accent in the current Ayu project. */
class PinAccentAction internal constructor(
    private val submitPin: (() -> Unit)?,
) : DumbAwareAction("Pin Accent", "Pin the current accent to the focused project", null) {
    constructor() : this(null)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = canPin()
    }

    override fun actionPerformed(event: AnActionEvent) {
        if (!canPin()) return
        if (submitPin == null) {
            service<StudioService>()
                .application
                .pinQuickSwitcherAccent()
                ?.invokeOnCompletion(::logAccentPinFailure)
        } else {
            submitPin.invoke()
        }
    }

    private fun canPin(): Boolean =
        LicenseChecker.canEditPremiumSettings() && (submitPin != null || AccentContext.detect() is AccentContext.Ayu)
}
