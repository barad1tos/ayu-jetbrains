package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentApplyOutcome
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.persistExternalManualAccentIfNeeded
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.rotation.ContrastAwareColorGenerator
import dev.ayuislands.settings.mappings.ProjectAccentSwapService

/**
 * Pick a random readable accent for the focused variant via
 * [ContrastAwareColorGenerator] and apply it. Reuses the existing
 * rotation-surface generator — do NOT introduce a parallel palette.
 *
 * Pattern J premium gate on `update`; Pattern B catches RuntimeException only
 * around the generator + apply chain; Pattern D rejection gate on
 * `applyFromHexString` before publishing `notifyExternalApply`.
 */
class RandomAccentAction internal constructor(
    private val capturedAccent: QuickSwitcherAccentAccess?,
) : DumbAwareAction("Random Accent", "Pick a random readable accent", null) {
    constructor() : this(null)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible =
            capturedAccent.hasQuickSwitcherContext() &&
            LicenseChecker.isLicensedOrGrace()
    }

    override fun actionPerformed(event: AnActionEvent) {
        if (!LicenseChecker.isLicensedOrGrace()) return
        val context =
            if (capturedAccent == null) AccentContext.detectQuickSwitcher() else capturedAccent.currentContext()
        if (context == null) return
        val hex =
            try {
                when (context) {
                    is AccentContext.Ayu -> ContrastAwareColorGenerator.generate(context.ayuVariant)
                    AccentContext.External -> ContrastAwareColorGenerator.generate(AyuVariant.MIRAGE)
                }
            } catch (exception: RuntimeException) {
                exception.rethrowIfCancelled()
                LOG.warn("Random: generate failed", exception)
                return
            }
        if (capturedAccent != null) {
            capturedAccent.write(AccentHex.unsafeOf(hex))
            return
        }
        try {
            val outcome = AccentApplicator.applyFromHexString(hex)
            if (outcome !is AccentApplyOutcome.Rejected) {
                context.persistExternalManualAccentIfNeeded(hex)
                ProjectAccentSwapService.getInstance().notifyExternalApply(outcome)
            } else {
                LOG.warn("Random: applyFromHexString rejected hex=$hex")
            }
        } catch (exception: RuntimeException) {
            exception.rethrowIfCancelled()
            LOG.warn("Random: apply failed hex=$hex", exception)
        }
    }

    private companion object {
        val LOG = logger<RandomAccentAction>()
    }
}
