package dev.ayuislands

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import dev.ayuislands.onboarding.FreeOnboardingVirtualFile
import dev.ayuislands.onboarding.OnboardingOrchestrator
import dev.ayuislands.onboarding.OnboardingSchedulerService
import dev.ayuislands.onboarding.OnboardingVirtualFile
import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.ui.FocusWinningTabOpener
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/** Schedules native onboarding for the project whose window has focus. */
internal object StartupLicenseHandler {
    private val LOG = logger<StartupLicenseHandler>()

    // Calibrated on MacBook Pro M1 Pro (measured 17ms for 10K SHA-256 iterations)
    private const val BASELINE_MS = 17L
    private const val BASE_DELAY_MS = 15_000
    private const val MIN_DELAY_MS = 3_000
    private const val MAX_DELAY_MS = 45_000

    /**
     * Computes an adaptive onboarding delay based on CPU speed.
     * Faster machines get shorter delays, slower machines get longer.
     *
     * Must be called from a background thread (runs the benchmark).
     */
    fun computeAdaptiveDelay(): Int {
        val measuredMs = StartupBenchmark.measureCpuSpeed()
        val coefficient = measuredMs.toDouble() / BASELINE_MS
        val delay = (BASE_DELAY_MS * coefficient).toInt()
        return delay.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS).also {
            LOG.info(
                "Ayu onboarding delay: ${it}ms " +
                    "(coefficient: ${"%.2f".format(coefficient)})",
            )
        }
    }

    /**
     * Focus-race protocol shared with the What's New launcher: EDT hop,
     * disposed guard, focus check, [OnboardingOrchestrator.gate] claim, and
     * release-on-failure so one failed `openFile` can't permanently block the
     * wizard for the whole JVM session.
     */
    private val wizardOpener =
        FocusWinningTabOpener(
            gate = OnboardingOrchestrator.gate,
            log = LOG,
            logPrefix = "Ayu onboarding",
            subject = "wizard",
        )

    /**
     * Schedule a wizard display. Every interactive project running the startup activity schedules
     * its own coroutine. When the coroutines fire after the delay, only the project
     * whose frame is currently active will actually open the wizard — the focus-aware
     * claim logic lives in [FocusWinningTabOpener].
     */
    fun handleWizardAction(
        action: WizardAction,
        project: Project,
        delayMs: Int,
        onOpened: (WizardAction.Open) -> Unit,
    ) {
        val wizard = action as? WizardAction.Open ?: return
        val scheduler = OnboardingSchedulerService.forInteractiveProject(project) ?: return
        LOG.info("Ayu onboarding: scheduling $wizard (delay: ${delayMs}ms)")
        scheduler.scope().launch {
            delay(delayMs.milliseconds)
            if (project.isDisposed) return@launch
            wizardOpener.open(
                project = project,
                onSuccess = { onOpened(wizard) },
            ) { target ->
                val file =
                    when (wizard) {
                        WizardAction.ShowFreeWizard -> FreeOnboardingVirtualFile()
                        WizardAction.ShowPremiumWizard -> OnboardingVirtualFile()
                    }
                check(FileEditorManager.getInstance(target).openFile(file, true).isNotEmpty()) {
                    "No editor was opened for $wizard"
                }
            }
        }
    }
}
