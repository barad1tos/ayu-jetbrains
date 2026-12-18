package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentWriteState
import dev.ayuislands.accent.ChromePeerOverrides.PeerCheckpoint
import dev.ayuislands.accent.ChromeTarget
import dev.ayuislands.accent.LiveChromeRefresher
import dev.ayuislands.accent.UiOverrideState
import dev.ayuislands.accent.UiOverrideTransition
import dev.ayuislands.accent.UiOverrideValue
import dev.ayuislands.accent.planUiOverride
import java.awt.Color
import java.util.WeakHashMap
import javax.swing.JComponent

internal const val CHROME_PEER = "accent-chrome-peer"

/** Retains accepted raw backgrounds on EDT for the live components Studio has tinted. */
internal class StudioChromePeerOwner {
    private val claims = WeakHashMap<JComponent, Claim>()
    private var lastField = 0L

    fun capture(tints: Map<ChromeTarget, Color>): List<StudioAccentWrite> {
        val requested = linkedMapOf<JComponent, Color>()
        for (entry in tints.entries) {
            LiveChromeRefresher.visitPeers(entry.key, visit = { requested[it] = entry.value })
        }
        return (requested.keys + claims.keys).mapNotNull { component ->
            prepare(component, requested[component])
        }
    }

    private fun prepare(
        component: JComponent,
        requested: Color?,
    ): StudioAccentWrite? {
        val claim = claims.getOrPut(component) { Claim((++lastField).toString()) }
        if (requested == null && claim.state == UiOverrideState.Unowned) return null
        val checkpoint = PeerCheckpoint(component)
        val transition =
            planUiOverride(
                claim.state,
                UiOverrideValue(checkpoint.original),
                requested?.let(::UiOverrideValue),
            )
        if (transition.write == null && transition.next == claim.state) return null
        return PeerWrite(claim, checkpoint, transition)
    }

    private class Claim(
        val field: String,
        var state: UiOverrideState = UiOverrideState.Unowned,
    )

    private class PeerWrite(
        private val claim: Claim,
        private val checkpoint: PeerCheckpoint,
        private val transition: UiOverrideTransition,
    ) : StudioAccentWrite {
        private val previous = claim.state
        private var started = false

        override val resource = CHROME_PEER
        override val field = claim.field
        override val before = checkpoint.original
        override val planned = if (transition.write == null) before else transition.write.raw as Color?

        override fun apply(): Boolean {
            if (claim.state !== previous || !checkpoint.permitsWrite()) return false
            started = true
            if (transition.write != null) {
                checkpoint.write(planned)
                checkpoint.component.repaint()
            }
            return checkpoint.rawBackground() === planned
        }

        override fun observe(): AccentWriteState =
            when {
                !checkpoint.isUnsettled -> AccentWriteState.RESTORED
                !checkpoint.permitsWrite() -> AccentWriteState.RELINQUISHED
                started -> AccentWriteState.OWNED
                else -> AccentWriteState.PREPARED
            }

        override fun restore(isBlocked: Boolean) {
            if (!started) {
                checkpoint.commit()
                return
            }
            check(!isBlocked) { "Chrome peer restoration blocked by a newer write" }
            checkpoint.restore(emptyList())
        }

        override fun accept() {
            if (transition.next == UiOverrideState.Unowned || checkpoint.permitsWrite()) {
                claim.state = transition.next
            } else {
                relinquish()
            }
            checkpoint.commit()
        }

        override fun relinquish() {
            if (claim.state === previous) claim.state = UiOverrideState.Relinquished
        }
    }
}
