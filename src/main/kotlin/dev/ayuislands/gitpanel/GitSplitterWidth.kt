package dev.ayuislands.gitpanel

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.ui.Splitter
import com.intellij.ui.JBSplitter
import com.intellij.ui.OnePixelSplitter
import dev.ayuislands.accent.AccentCheckpoint
import java.awt.Component
import java.beans.PropertyChangeListener
import javax.swing.SwingUtilities

/** Keeps the per-panel divider separate from the application-wide property shared by Git Log tabs. */
internal object GitSplitterWidth {
    private val supportedTypes = setOf(Splitter::class.java, JBSplitter::class.java, OnePixelSplitter::class.java)

    internal enum class Phase { PREPARED, OWNED, FOREIGN, RESTORED, ACCEPTED }

    internal enum class Key(
        val propertyName: String,
    ) {
        CHANGES("vcs.log.changes.splitter.proportion"),
        DIFF("vcs.log.diff.splitter.proportion"),
        ;

        companion object {
            fun observed(name: String): Key? = entries.singleOrNull { it.propertyName == name }
        }
    }

    fun prepare(
        splitter: Splitter,
        proportion: Float,
        canApply: () -> Boolean,
        currentRoot: () -> Component?,
        retained: MutableSet<Splitter>,
    ): Geometry? {
        if (splitter.isVertical || splitter.width <= 0 || splitter in retained) return null
        if (splitter.javaClass !in supportedTypes) return null
        val name = (splitter as? JBSplitter)?.splitterProportionKey
        val key = name?.takeUnless(String::isEmpty)?.let { Key.observed(it) ?: return null }
        val planned = proportion.coerceIn(splitter.minimumProportion, splitter.maximumProportion)
        if (planned == splitter.proportion || splitter.firstComponent == null || splitter.secondComponent == null) {
            return null
        }
        val root = currentRoot() ?: return null
        return Geometry(splitter, planned, key, root, canApply, currentRoot, retained)
    }

    fun properties(
        panes: List<Geometry>,
        platform: PropertiesComponent,
    ): List<Property> =
        panes.groupBy { it.key }.mapNotNull { (key, targets) ->
            if (key == null) return@mapNotNull null
            val before = platform.getValue(key.propertyName)
            val planned = targets.last().planned.toString()
            if (planned == before) null else Property(key, before, planned, targets, platform)
        }

    fun writeProperty(
        platform: PropertiesComponent,
        key: Key,
        value: String?,
    ) {
        if (value == null) platform.unsetValue(key.propertyName) else platform.setValue(key.propertyName, value)
    }

    internal sealed class Checkpoint<T>(
        val before: T,
        val planned: T,
    ) : AccentCheckpoint {
        var phase = Phase.PREPARED
            protected set
        private var expected = before
        protected var writing = false
            private set

        override val hasPending: Boolean get() = phase == Phase.OWNED

        fun apply(): Boolean {
            check(phase == Phase.PREPARED)
            if (!ready() || !matchesTarget() || read() != before) {
                phase = Phase.FOREIGN
                return false
            }
            phase = Phase.OWNED
            acquire()
            writeAndObserve(planned)
            return ownsCurrent() && expected == planned
        }

        override fun restore(blockedBy: List<AccentCheckpoint>) {
            check(phase != Phase.ACCEPTED)
            try {
                if (phase == Phase.PREPARED) phase = Phase.RESTORED
                if (!hasPending) return
                if (!ownsCurrent()) {
                    phase = Phase.FOREIGN
                    return
                }
                if (expected != before) writeAndObserve(before)
                if (hasPending) {
                    check(expected == before && ownsCurrent()) { "Git splitter state did not restore" }
                    phase = Phase.RESTORED
                }
            } finally {
                releaseResources()
            }
        }

        override fun commit() {
            if (hasPending) phase = if (ownsCurrent() && expected == planned) Phase.ACCEPTED else Phase.FOREIGN
        }

        override fun retain() = Unit

        fun ownsCurrent(): Boolean = hasPending && matchesTarget() && read() == expected

        protected abstract fun matchesTarget(): Boolean

        protected abstract fun ready(): Boolean

        protected abstract fun read(): T

        protected abstract fun write(value: T)

        protected open fun acquire() = Unit

        private fun writeAndObserve(value: T) {
            writing = true
            try {
                write(value)
            } finally {
                writing = false
                val observed = read()
                if (observed == value) {
                    expected = observed
                } else if (observed != expected) {
                    phase = Phase.FOREIGN
                }
            }
        }
    }

    internal class Geometry(
        val splitter: Splitter,
        planned: Float,
        val key: Key?,
        private val root: Component,
        private val canApply: () -> Boolean,
        private val currentRoot: () -> Component?,
        private val retained: MutableSet<Splitter>,
    ) : Checkpoint<Float>(splitter.proportion, planned) {
        private val first = splitter.firstComponent
        private val second = splitter.secondComponent
        private val bound = splitter as? JBSplitter
        private val binding = bound?.splitterProportionKey
        private var attached = false
        var changedOutside = false
            private set
        private val dividerListener =
            PropertyChangeListener {
                if (hasPending && !writing) {
                    changedOutside = true
                    // Legacy refresh stays blocked until Apply settles, even after rollback loses ownership.
                    phase = Phase.FOREIGN
                }
            }

        override fun ready(): Boolean = canApply() && splitter !in retained

        override fun matchesTarget(): Boolean {
            if (currentRoot() !== root || splitter.isVertical) return false
            if (splitter !== root && !SwingUtilities.isDescendingFrom(splitter, root)) return false
            if (splitter.firstComponent !== first || splitter.secondComponent !== second) return false
            return bound?.splitterProportionKey == binding
        }

        override fun read(): Float = splitter.proportion

        override fun acquire() {
            check(retained.add(splitter))
            attached = true
            splitter.addPropertyChangeListener(Splitter.PROP_PROPORTION, dividerListener)
        }

        override fun releaseResources() {
            if (!hasPending && attached) {
                splitter.removePropertyChangeListener(Splitter.PROP_PROPORTION, dividerListener)
                retained.remove(splitter)
                attached = false
            }
        }

        override fun write(value: Float) {
            check(value in splitter.minimumProportion..splitter.maximumProportion)
            if (key == null || bound == null) {
                splitter.proportion = value
                return
            }
            // The public setter saves through its binding by default. The property has its own journal record.
            bound.splitterProportionKey = null
            try {
                bound.proportion = value
            } finally {
                bound.splitterProportionKey = binding
            }
        }
    }

    internal class Property(
        val key: Key,
        before: String?,
        planned: String,
        private val targets: List<Geometry>,
        private val platform: PropertiesComponent,
    ) : Checkpoint<String?>(before, planned) {
        override fun ready(): Boolean = targets.all { it.ownsCurrent() }

        override fun matchesTarget(): Boolean = targets.none { it.changedOutside }

        override fun read(): String? = platform.getValue(key.propertyName)

        override fun write(value: String?) = writeProperty(platform, key, value)
    }
}
