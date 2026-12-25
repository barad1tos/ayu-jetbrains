package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.studio.StudioService

/** Chooses a readable accent using the current theme's contrast palette. */
class RandomAccentAction internal constructor(
    private val capturedAccent: QuickSwitcherAccentAccess?,
) : DumbAwareAction("Random Accent", "Pick a random readable accent", null) {
    constructor() : this(null)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible =
            LicenseChecker.canEditPremiumSettings() &&
            capturedAccent.hasQuickSwitcherContext()
    }

    override fun actionPerformed(event: AnActionEvent) {
        if (!LicenseChecker.canEditPremiumSettings()) return
        if (capturedAccent == null) {
            service<StudioService>().application.changeQuickSwitcherAccent { context, _ -> randomAccent(context) }
        } else {
            capturedAccent.currentContext()?.let(::randomAccent)?.let(capturedAccent.write)
        }
    }

    private fun randomAccent(context: AccentContext): AccentHex? =
        runCatchingPreservingCancellation {
            AccentHex.of(ContrastAwareColorGenerator.generate(context.variant ?: AyuVariant.MIRAGE))
        }.onFailure { LOG.warn("Could not choose a random accent", it) }.getOrNull()

    private companion object {
        val LOG = logger<RandomAccentAction>()
    }
}
