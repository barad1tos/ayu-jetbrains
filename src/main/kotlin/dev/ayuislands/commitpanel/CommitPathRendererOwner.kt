package dev.ayuislands.commitpanel

import dev.ayuislands.accent.AccentCheckpoint
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.PanelWidthMode
import java.beans.PropertyChangeListener
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.tree.TreeCellRenderer

/** Keeps the Commit renderer and replacement listener together on the EDT. */
internal class CommitPathRendererOwner(
    private val currentTree: () -> JTree?,
    private val acceptedWidthMode: () -> PanelWidthMode?,
) {
    private var guard: RendererGuard? = null
    private var held: Checkpoint? = null
    private var legacyLicensed = false
    private val legacyReplacement = ::replaceLegacy

    fun applyLegacy(
        mode: PanelWidthMode,
        licensed: Boolean,
    ) {
        if (held != null) return
        legacyLicensed = licensed
        val tree = if (licensed && mode != PanelWidthMode.DEFAULT) currentTree() else null
        if (guard?.tree !== tree || tree == null) clear()
        if (tree == null) return
        val current = tree.cellRenderer ?: return
        val delegate =
            when {
                current !is CommitPathShorteningRenderer -> current
                guard?.replacement === legacyReplacement -> null
                else -> current.delegate
            }
        if (delegate != null) write(tree, legacyRenderer(delegate))
        bind(tree, legacyReplacement)
    }

    fun close() {
        try {
            held?.takeIf { it.hasPending }?.restore()
        } finally {
            held = null
            legacyLicensed = false
            clear()
        }
    }

    fun prepare(presentation: CommitPathPresentation): Checkpoint? {
        check(SwingUtilities.isEventDispatchThread())
        check(held == null) { "Commit renderer recovery must settle before capture" }
        val tree = currentTree() ?: return null
        val before = tree.cellRenderer ?: return null
        val delegate = (before as? CommitPathShorteningRenderer)?.delegate ?: before
        val replacement: ((TreeCellRenderer) -> CommitPathShorteningRenderer)? =
            if (presentation.widthMode == PanelWidthMode.DEFAULT) {
                null
            } else {
                { renderer ->
                    CommitPathShorteningRenderer(renderer, presentation = { presentation }, canApply = { true })
                }
            }
        val planned = replacement?.invoke(delegate) ?: delegate
        if (before === planned && guard?.tree !== tree) return null
        return Checkpoint(tree, before, planned, replacement)
    }

    private fun legacyRenderer(delegate: TreeCellRenderer): CommitPathShorteningRenderer =
        CommitPathShorteningRenderer(delegate, presentation = ::legacyPresentation, canApply = { legacyLicensed })

    private fun legacyPresentation(): CommitPathPresentation =
        AyuIslandsSettings.getInstance().state.commitPathPresentation(acceptedWidthMode())

    private fun replaceLegacy(delegate: TreeCellRenderer): CommitPathShorteningRenderer? {
        legacyLicensed = LicenseChecker.isLicensedOrGrace()
        if (legacyLicensed && legacyPresentation().widthMode != PanelWidthMode.DEFAULT) {
            return legacyRenderer(delegate)
        }
        clear()
        return null
    }

    private fun bind(
        tree: JTree,
        replacement: (TreeCellRenderer) -> CommitPathShorteningRenderer?,
    ) {
        val previous = guard
        if (previous?.tree === tree && previous.replacement === replacement) return
        unbind()
        val listener =
            PropertyChangeListener { event ->
                if (held != null || guard?.tree !== tree) return@PropertyChangeListener
                val renderer = event.newValue as? TreeCellRenderer ?: return@PropertyChangeListener
                if (renderer is CommitPathShorteningRenderer) return@PropertyChangeListener
                replacement(renderer)?.let { write(tree, it) }
            }
        tree.addPropertyChangeListener("cellRenderer", listener)
        guard = RendererGuard(tree, listener, replacement)
    }

    private fun clear() {
        val tree = guard?.tree
        unbind()
        tree ?: return
        val renderer = tree.cellRenderer as? CommitPathShorteningRenderer ?: return
        write(tree, renderer.delegate)
    }

    private fun unbind() {
        val current = guard ?: return
        current.tree.removePropertyChangeListener("cellRenderer", current.listener)
        guard = null
    }

    private fun write(
        tree: JTree,
        renderer: TreeCellRenderer,
    ) {
        if (tree.cellRenderer === renderer) return
        tree.cellRenderer = renderer
        tree.treeDidChange()
        tree.revalidate()
        tree.repaint()
    }

    internal inner class Checkpoint internal constructor(
        val tree: JTree,
        val before: TreeCellRenderer,
        val planned: TreeCellRenderer,
        private val replacement: ((TreeCellRenderer) -> CommitPathShorteningRenderer)?,
    ) : AccentCheckpoint {
        private val previousGuard = guard
        private var expected = before
        var phase = Phase.PREPARED
            private set

        override val hasPending: Boolean get() = phase == Phase.OWNED

        fun apply(): Boolean {
            check(phase == Phase.PREPARED)
            if (held != null || !matchesPreparation()) {
                phase = Phase.FOREIGN
                return false
            }
            held = this
            phase = Phase.OWNED
            replace(planned)
            return ownsRenderer() && expected === planned
        }

        override fun restore(blockedBy: List<AccentCheckpoint>) {
            check(phase != Phase.ACCEPTED)
            if (phase == Phase.PREPARED) phase = Phase.RESTORED
            if (!hasPending) return
            if (ownsRenderer()) {
                check(blockedBy.none { it is Checkpoint && it.tree === tree && it.hasPending }) {
                    "Commit renderer restoration is blocked by a newer write"
                }
                replace(before)
            }
            check(!ownsRenderer() || expected === before) { "Commit renderer did not restore its baseline" }
            phase = if (ownsRenderer()) Phase.RESTORED else Phase.FOREIGN
            releaseResources()
        }

        override fun commit() {
            check(phase != Phase.PREPARED)
            if (!hasPending) return
            if (!ownsRenderer()) {
                phase = Phase.FOREIGN
                return
            }
            if (replacement == null) unbind() else bind(tree, replacement)
            phase = Phase.ACCEPTED
        }

        override fun releaseResources() {
            if (!hasPending && held === this) held = null
        }

        // The owner keeps the checkpoint until its native write settles.
        override fun retain() = Unit

        private fun matchesPreparation(): Boolean =
            currentTree() === tree && tree.cellRenderer === before && guard === previousGuard

        private fun ownsRenderer(): Boolean = held === this && currentTree() === tree && tree.cellRenderer === expected

        private fun replace(renderer: TreeCellRenderer) {
            try {
                write(tree, renderer)
            } finally {
                if (tree.cellRenderer === renderer) expected = renderer
            }
        }
    }

    private data class RendererGuard(
        val tree: JTree,
        val listener: PropertyChangeListener,
        val replacement: (TreeCellRenderer) -> CommitPathShorteningRenderer?,
    )

    internal enum class Phase { PREPARED, OWNED, ACCEPTED, RESTORED, FOREIGN }
}
