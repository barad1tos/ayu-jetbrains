package dev.ayuislands.onboarding

import dev.ayuislands.accent.AyuVariant
import javax.swing.Timer

private const val DWELL_MS = 200
private const val GAP_MS = 60

/** One EDT-owned preview per editor. Only a confirmed choice can change the resting view. */
internal class WelcomePreview(
    private var confirmed: AyuVariant?,
    private val timer: Timer,
    private val display: (AyuVariant?) -> Unit,
) {
    private var pointer: AyuVariant? = null
    private var visible: AyuVariant? = null
    private var submitted: FreeOnboardingChoice.Theme? = null

    val active: Boolean get() = visible != null || pointer != null

    init {
        timer.isRepeats = false
        timer.addActionListener { show(pointer) }
    }

    fun enter(variant: AyuVariant) {
        pointer = variant
        if (visible == null) schedule(DWELL_MS) else show(variant)
    }

    fun exit(variant: AyuVariant) {
        if (pointer != variant) return
        pointer = null
        if (visible == null) cancel() else schedule(GAP_MS)
    }

    fun focus(variant: AyuVariant) {
        pointer = null
        show(variant)
    }

    fun blur(variant: AyuVariant) {
        if (visible == null || (visible == variant && pointer == null)) cancel()
    }

    fun cancel() {
        pointer = null
        show(null)
    }

    fun activate(choice: FreeOnboardingChoice.Theme) {
        timer.stop()
        submitted = choice.takeIf { visible == it.variant }
        if (submitted == null) cancel()
    }

    fun complete(
        choice: FreeOnboardingChoice.Theme,
        accepted: Boolean,
    ) {
        if (accepted) refresh(choice.variant)
        // Two clicks on the same variant are distinct requests in the Apply queue.
        if (submitted === choice) cancel()
    }

    fun refresh(variant: AyuVariant?) {
        confirmed = variant
        if (!active) display(confirmed)
    }

    private fun schedule(delay: Int) {
        timer.initialDelay = delay
        timer.restart()
    }

    private fun show(variant: AyuVariant?) {
        timer.stop()
        submitted = null
        visible = variant
        display(variant ?: confirmed)
    }
}
