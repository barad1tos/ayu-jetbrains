package dev.ayuislands.toolwindow

import com.intellij.openapi.ui.ThreeComponentsSplitter
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowAnchor
import com.intellij.openapi.wm.ToolWindowType
import dev.ayuislands.accent.AccentCheckpoint
import java.awt.Component
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.SwingUtilities

/** Retains the exact side of a docked splitter until the width change has settled. */
internal class DockedWidthOwner(
    private val current: () -> ToolWindow?,
) {
    // The transaction holds legacy writes even after a manual resize takes ownership.
    private var held: Checkpoint? = null

    val isRetained: Boolean get() = held != null

    fun prepare(
        canApply: () -> Boolean,
        desiredWidth: (ToolWindow) -> Int?,
    ): Checkpoint? {
        checkEdt()
        check(!isRetained) { "Docked width recovery must settle before capture" }
        if (!canApply()) return null
        val window = current() ?: return null
        val slot = DockedWidthSlot.find(window) ?: return null
        val desired = desiredWidth(window) ?: return null
        val contentWidth = window.component.width
        if (contentWidth <= 0 || AutoFitCalculator.isJitterOnly(contentWidth, desired)) return null
        val before = slot.size
        val visibleWidth = slot.component.width
        if (before <= 0 || visibleWidth <= 0) return null
        val planned = slot.limit(visibleWidth + (desired - contentWidth))
        if (planned == before || slot.limit(before) != before) return null
        return Checkpoint(window, slot, before, planned, visibleWidth, canApply)
    }

    internal inner class Checkpoint internal constructor(
        private val window: ToolWindow,
        private val slot: DockedWidthSlot,
        val before: Int,
        val planned: Int,
        private val visibleWidth: Int,
        private val canApply: () -> Boolean,
    ) : AccentCheckpoint {
        private var expected = before
        private var writing = false
        private val resizeListener =
            object : ComponentAdapter() {
                override fun componentResized(event: ComponentEvent) {
                    if (hasPending && !writing && slot.size != expected) phase = Phase.FOREIGN
                }
            }

        var phase = Phase.PREPARED
            private set

        override val hasPending: Boolean get() = phase == Phase.OWNED
        val component: Component get() = slot.component
        val first: Boolean get() = slot.first

        fun apply(): Boolean {
            checkEdt()
            check(phase == Phase.PREPARED)
            if (isRetained || !canApply() || !matchesPreparation()) {
                phase = Phase.FOREIGN
                return false
            }
            held = this
            phase = Phase.OWNED
            slot.component.addComponentListener(resizeListener)
            write(planned)
            return ownsWidth() && expected == planned
        }

        override fun restore(blockedBy: List<AccentCheckpoint>) {
            checkEdt()
            check(phase != Phase.ACCEPTED)
            if (phase == Phase.PREPARED) phase = Phase.RESTORED
            if (hasPending) restoreOwned(blockedBy)
            releaseResources()
        }

        override fun commit() {
            checkEdt()
            check(phase != Phase.PREPARED)
            if (hasPending) phase = if (ownsWidth() && expected == planned) Phase.ACCEPTED else Phase.FOREIGN
        }

        override fun releaseResources() {
            checkEdt()
            if (!hasPending && held === this) {
                slot.component.removeComponentListener(resizeListener)
                held = null
            }
        }

        override fun retain() {
            checkEdt()
            check(!hasPending || held === this)
        }

        private fun matchesPreparation(): Boolean =
            matchesTarget() &&
                slot.size == before &&
                slot.component.width == visibleWidth &&
                slot.limit(planned) == planned

        private fun matchesTarget(): Boolean = current() === window && slot.sameAs(DockedWidthSlot.find(window))

        private fun ownsWidth(): Boolean = hasPending && held === this && matchesTarget() && slot.size == expected

        private fun restoreOwned(blockedBy: List<AccentCheckpoint>) {
            if (ownsWidth()) {
                check(blockedBy.none { it is Checkpoint && it.hasPending && it.slot.sameAs(slot) }) {
                    "Docked width restoration is blocked by a newer write"
                }
                if (expected != before) {
                    check(slot.acceptsSize(before)) { "Original docked width is below the current slot minimum" }
                    write(before)
                }
            }
            phase =
                if (ownsWidth()) {
                    check(expected == before) { "Docked width did not restore" }
                    Phase.RESTORED
                } else {
                    Phase.FOREIGN
                }
        }

        private fun write(size: Int) {
            writing = true
            try {
                slot.size = size
            } finally {
                writing = false
                val observed = slot.size
                if (observed == size) {
                    expected = size
                } else if (observed != expected) {
                    phase = Phase.FOREIGN
                }
            }
        }
    }

    internal enum class Phase { PREPARED, OWNED, FOREIGN, RESTORED, ACCEPTED }

    private fun checkEdt() {
        check(SwingUtilities.isEventDispatchThread()) { "Docked width checkpoints require EDT" }
    }
}

internal class DockedWidthSlot private constructor(
    val splitter: ThreeComponentsSplitter,
    val component: Component,
    val first: Boolean,
) {
    var size: Int
        get() = if (first) splitter.firstSize else splitter.lastSize
        set(value) {
            if (first) splitter.firstSize = value else splitter.lastSize = value
        }

    fun limit(width: Int): Int =
        width.coerceAtMost(splitter.getMaxSize(first)).coerceAtLeast(splitter.getMinSize(first))

    // The raw slot setter clamps to the minimum. Layout applies the current maximum.
    fun acceptsSize(width: Int): Boolean = width >= splitter.getMinSize(first)

    fun sameAs(other: DockedWidthSlot?): Boolean =
        other != null && splitter === other.splitter && component === other.component && first == other.first

    companion object {
        fun find(window: ToolWindow): DockedWidthSlot? {
            if (!window.isVisible || window.type != ToolWindowType.DOCKED) return null
            val first =
                when (window.anchor) {
                    ToolWindowAnchor.LEFT -> true
                    ToolWindowAnchor.RIGHT -> false
                    else -> return null
                }
            return generateSequence<Component>(window.component) { it.parent }
                .mapNotNull { side ->
                    val splitter = side.parent as? ThreeComponentsSplitter ?: return@mapNotNull null
                    if (splitter.orientation) return@mapNotNull null
                    val actual = if (first) splitter.firstComponent else splitter.lastComponent
                    if (actual === side) DockedWidthSlot(splitter, side, first) else null
                }.singleOrNull()
        }
    }
}
