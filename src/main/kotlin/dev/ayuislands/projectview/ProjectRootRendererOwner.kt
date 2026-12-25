package dev.ayuislands.projectview

import com.intellij.openapi.project.Project
import dev.ayuislands.accent.AccentCheckpoint
import dev.ayuislands.accent.UiDefaultsTarget
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import java.beans.PropertyChangeListener
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.tree.TreeCellRenderer

/** Owns the Project View root renderer and its replacement listener. */
internal class ProjectRootRendererOwner(
    private val project: Project,
    private val currentTree: () -> JTree?,
) {
    private val legacyVisibility = { AyuIslandsSettings.getInstance().state?.hideProjectRootPath == true }
    private val requestedHidden = { true }
    private var guard: RendererGuard? = null
    private var held: Checkpoint? = null
    var eligible = false

    val isRetained: Boolean get() = held != null

    fun apply(
        tree: JTree,
        hidePath: Boolean,
        accepted: Boolean,
        confirmedLicense: Boolean?,
    ) {
        if (hidePath) {
            val visibility = if (accepted) requestedHidden else legacyVisibility
            tree.cellRenderer?.let { current ->
                if (current !is RootFilteringRenderer) tree.cellRenderer = wrap(current, visibility)
            }
            bind(tree, visibility, confirmedLicense)
        } else {
            clear(tree)
        }
    }

    fun stopGuard() {
        if (!isRetained) unbind()
    }

    fun refreshAcceptedGuard(confirmedLicense: Boolean?) {
        guard?.tree?.let { bind(it, requestedHidden, confirmedLicense) }
    }

    fun clear(tree: JTree?) {
        if (isRetained) return
        unbind()
        val current = tree?.cellRenderer
        if (current is RootFilteringRenderer) tree.cellRenderer = current.delegate
    }

    fun close() {
        try {
            held?.takeIf { it.hasPending }?.restore()
        } finally {
            unbind()
            held = null
        }
    }

    fun prepare(
        hidePath: Boolean,
        confirmedLicense: Boolean?,
    ): Checkpoint? {
        checkEdt()
        check(!isRetained) { "Project root renderer recovery must settle before capture" }
        val tree = currentTree() ?: return null
        val before = tree.cellRenderer ?: return null
        val delegate = (before as? RootFilteringRenderer)?.delegate ?: before
        val planned = if (hidePath) wrap(delegate, requestedHidden) else delegate
        if (planned === before && guard?.tree !== tree) return null
        return Checkpoint(tree, before, planned, hidePath, confirmedLicense)
    }

    private fun wrap(
        delegate: TreeCellRenderer,
        visibility: () -> Boolean,
    ): RootFilteringRenderer = RootFilteringRenderer(delegate, project, visibility) { eligible }

    private fun bind(
        tree: JTree,
        visibility: () -> Boolean,
        confirmedLicense: Boolean?,
    ) {
        val current = guard
        if (current?.tree === tree &&
            current.visibility === visibility &&
            current.confirmedLicense == confirmedLicense
        ) {
            return
        }
        unbind()
        val listener =
            PropertyChangeListener { event ->
                if (!isRetained && guard?.tree === tree) {
                    val replacement = event.newValue as? TreeCellRenderer ?: return@PropertyChangeListener
                    eligible = confirmedLicense ?: LicenseChecker.isLicensedOrGrace()
                    if (replacement !is RootFilteringRenderer && eligible && visibility()) {
                        tree.cellRenderer = wrap(replacement, visibility)
                    }
                }
            }
        tree.addPropertyChangeListener("cellRenderer", listener)
        guard = RendererGuard(tree, visibility, confirmedLicense, listener)
    }

    private fun unbind() {
        val current = guard ?: return
        current.tree.removePropertyChangeListener("cellRenderer", current.listener)
        guard = null
    }

    internal inner class Checkpoint internal constructor(
        val tree: JTree,
        val before: TreeCellRenderer,
        val planned: TreeCellRenderer,
        private val hidePath: Boolean,
        private val confirmedLicense: Boolean?,
    ) : AccentCheckpoint {
        private val target = UiDefaultsTarget()
        private val priorGuard = guard
        private val priorEligibility = eligible
        private var expected = before
        var phase = Phase.PREPARED
            private set

        override val hasPending: Boolean get() = phase == Phase.OWNED

        fun apply(): Boolean {
            checkEdt()
            check(phase == Phase.PREPARED)
            if (isRetained || !matchesPreparation()) return reject()
            val allowed = confirmedLicense ?: LicenseChecker.isLicensedOrGrace()
            if (hidePath && !allowed) return reject()
            eligible = allowed
            held = this
            phase = Phase.OWNED
            write(planned)
            return ownsRenderer()
        }

        override fun restore(blockedBy: List<AccentCheckpoint>) {
            checkEdt()
            check(phase != Phase.ACCEPTED)
            if (phase == Phase.PREPARED) phase = Phase.RESTORED
            if (!hasPending) return
            if (ownsRenderer()) {
                check(blockedBy.none { it is Checkpoint && it.tree === tree && it.hasPending }) {
                    "Project root renderer restoration is blocked by a newer write"
                }
                eligible = priorEligibility
                write(before)
            }
            phase = if (ownsRenderer()) Phase.RESTORED else Phase.FOREIGN
            releaseResources()
        }

        override fun commit() {
            checkEdt()
            check(phase != Phase.PREPARED)
            if (!hasPending) return
            if (!ownsRenderer()) {
                phase = Phase.FOREIGN
                return
            }
            if (hidePath) bind(tree, requestedHidden, confirmedLicense) else unbind()
            phase = Phase.ACCEPTED
        }

        override fun releaseResources() {
            checkEdt()
            if (!hasPending && held === this) {
                if (phase == Phase.FOREIGN && guard?.tree === tree && currentTree() !== tree) unbind()
                held = null
            }
        }

        // The pending renderer is already retained by its project owner.
        override fun retain() = Unit

        private fun isCurrent(): Boolean = target.isCurrent() && currentTree() === tree

        private fun matchesPreparation(): Boolean = isCurrent() && tree.cellRenderer === before && guard === priorGuard

        private fun reject(): Boolean {
            phase = Phase.FOREIGN
            return false
        }

        private fun ownsRenderer(): Boolean = held === this && isCurrent() && tree.cellRenderer === expected

        private fun write(renderer: TreeCellRenderer) {
            try {
                if (tree.cellRenderer !== renderer) tree.cellRenderer = renderer
            } finally {
                if (tree.cellRenderer === renderer) expected = renderer
            }
            check(!ownsRenderer() || expected === renderer) { "Project root renderer write did not settle" }
        }
    }

    private data class RendererGuard(
        val tree: JTree,
        val visibility: () -> Boolean,
        val confirmedLicense: Boolean?,
        val listener: PropertyChangeListener,
    )

    internal enum class Phase { PREPARED, OWNED, FOREIGN, RESTORED, ACCEPTED }

    private companion object {
        fun checkEdt() {
            check(SwingUtilities.isEventDispatchThread()) { "Project root renderer checkpoints require EDT" }
        }
    }
}
