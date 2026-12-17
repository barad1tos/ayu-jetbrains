package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentApplyOutcome
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.color.AccentHsl
import dev.ayuislands.accent.persistExternalManualAccentIfNeeded
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.mappings.ProjectAccentSwapService

/**
 * Lighten the focused project's resolved accent by one HSL-lightness step
 * (`AccentHsl.STEP = 0.05`). Clamped to `[0.10, 0.95]` by [AccentHsl] so
 * repeated clicks at the ceiling are no-ops (apply still fires with the
 * unchanged hex — an "Already at maximum" balloon hint is a future
 * deliverable).
 */
class LighterAccentAction internal constructor(
    private val capturedAccent: QuickSwitcherAccentAccess?,
) : DumbAwareAction("Lighter", "Lighten the current accent by 5%", null) {
    constructor() : this(null)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible =
            capturedAccent.hasQuickSwitcherContext() &&
            LicenseChecker.isLicensedOrGrace()
    }

    override fun actionPerformed(event: AnActionEvent) {
        if (!LicenseChecker.isLicensedOrGrace()) return
        if (capturedAccent != null) {
            capturedAccent.transform(AccentHsl::lighten)
            return
        }
        val context = AccentContext.detectQuickSwitcher() ?: return
        val project = AccentApplicator.resolveFocusedProject()
        val currentHex =
            try {
                AccentResolver.resolve(project, context)
            } catch (exception: RuntimeException) {
                exception.rethrowIfCancelled()
                LOG.warn("Lighter: resolve failed", exception)
                return
            }
        // `AccentResolver.resolve` contract guarantees a validated `#RRGGBB`;
        // wrap via `unsafeOf` to lift the contract into the type (Pattern K).
        val newHex = AccentHsl.lighten(AccentHex.unsafeOf(currentHex)).value
        try {
            val outcome = AccentApplicator.applyFromHexString(newHex)
            if (outcome !is AccentApplyOutcome.Rejected) {
                context.persistExternalManualAccentIfNeeded(newHex)
                ProjectAccentSwapService.getInstance().notifyExternalApply(outcome)
            } else {
                LOG.warn("Lighter: applyFromHexString rejected hex=$newHex")
            }
        } catch (exception: RuntimeException) {
            exception.rethrowIfCancelled()
            LOG.warn("Lighter: apply failed hex=$newHex", exception)
        }
    }

    private companion object {
        val LOG = logger<LighterAccentAction>()
    }
}
