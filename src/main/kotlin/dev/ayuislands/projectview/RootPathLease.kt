package dev.ayuislands.projectview

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.registry.RegistryValue
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.AccentCheckpoint
import dev.ayuislands.settings.AyuIslandsSettings
import javax.swing.SwingUtilities

@Service(Service.Level.APP)
internal class RootPathLease {
    private var ownership: RootPathLeases? = null
    private var held: Checkpoint? = null

    @RequiresEdt
    fun acquire(
        project: Project,
        registryValue: RegistryValue,
    ) = applyLegacy(project, registryValue, hide = true)

    @RequiresEdt
    fun release(
        project: Project,
        registryValue: RegistryValue,
    ) = applyLegacy(project, registryValue, hide = false)

    @RequiresEdt
    fun prepare(
        projects: Set<Project>,
        hide: Boolean,
        registryValue: RegistryValue,
    ): Checkpoint? {
        checkEdt()
        check(held == null) { "Root path lease recovery must settle before capture" }
        val before = leaseState()
        val native = registryValue.readRootPath()
        val plan = RootPathLeasePolicy.plan(before, native.baseline, projects, hide)
        return if (plan.after == before && plan.write == null) null else Checkpoint(registryValue, before, native, plan)
    }

    @RequiresEdt
    fun restoreAfterRestart(
        registryValue: RegistryValue,
        plan: RootPathRecoveryPlan,
    ): Boolean {
        checkEdt()
        val lease = leaseState()
        if (held != null || lease.owner != null) return false
        val observed = registryValue.readRootPath()
        if (!plan.canRestore(observed, lease.metadata)) return false
        if (observed != plan.before) {
            if (registryValue.isChangedSinceAppStart) return false
            registryValue.writeRootPath(plan.before.restoreWrite())
            if (registryValue.readRootPath() != plan.before || held != null || leaseState() != lease) return false
        }
        if (lease.metadata != plan.beforeMetadata) publish(lease.copy(metadata = plan.beforeMetadata))
        return true
    }

    private fun applyLegacy(
        project: Project,
        registryValue: RegistryValue,
        hide: Boolean,
    ) {
        val before = leaseState()
        if (!hide && !before.canRelease(project)) return
        val native = RootPathBaseline(registryValue.asBoolean(), registryValue.isChangedFromDefault())
        val plan = RootPathLeasePolicy.plan(before, native, setOf(project), hide)
        if (plan.foundDrift) logManualDrift()
        if (plan.after == before && plan.write == null) return
        if (hide && plan.write != null) {
            acquireLegacy(registryValue, before, plan.after, plan.write)
        } else {
            plan.write?.let(registryValue::writeRootPath)
            publish(plan.after)
        }
    }

    private fun acquireLegacy(
        registryValue: RegistryValue,
        before: RootPathLeaseState,
        applied: RootPathLeaseState,
        write: RootPathWrite,
    ) {
        val previous = registryValue.readRootPath()
        publish(applied)
        try {
            registryValue.writeRootPath(write)
        } catch (failure: RuntimeException) {
            try {
                restoreLegacyAcquisition(registryValue, before, applied, previous, write)
            } catch (restoreFailure: RuntimeException) {
                if (restoreFailure !== failure) failure.addSuppressed(restoreFailure)
            }
            throw failure
        }
    }

    private fun restoreLegacyAcquisition(
        registryValue: RegistryValue,
        before: RootPathLeaseState,
        applied: RootPathLeaseState,
        previous: RootPathReading,
        write: RootPathWrite,
    ) {
        if (leaseState() != applied) return
        try {
            val current = registryValue.readRootPath()
            if (current != previous && write.matches(current)) registryValue.writeRootPath(previous.restoreWrite())
        } finally {
            if (leaseState() == applied) {
                val observed = registryValue.readRootPath()
                when {
                    observed == previous -> publish(before)
                    !write.matches(observed) -> publish(before.withManualDrift())
                    // Still owned after a failed restore; retain the existing durable baseline for recovery.
                    else -> Unit
                }
            }
        }
    }

    private fun leaseState(): RootPathLeaseState {
        val state = AyuIslandsSettings.getInstance().state
        val metadata = RootPathMetadata(state.hasRootPathLease, state.wasRootPathShown, state.wasRootPathChanged)
        return RootPathLeaseState(ownership, metadata)
    }

    private fun publish(lease: RootPathLeaseState) {
        ownership = lease.owner
        val state = AyuIslandsSettings.getInstance().state
        val metadata = lease.metadata
        if (!metadata.active) state.hasRootPathLease = false
        state.wasRootPathShown = metadata.shown
        state.wasRootPathChanged = metadata.changed
        if (metadata.active) state.hasRootPathLease = true
    }

    internal inner class Checkpoint internal constructor(
        private val registryValue: RegistryValue,
        private val beforeLease: RootPathLeaseState,
        val beforeNative: RootPathReading,
        private val plan: RootPathLeasePlan,
    ) : AccentCheckpoint {
        var phase = Phase.PREPARED
            private set
        private var expectedNative = beforeNative
        private var nativeRelinquished = false

        val beforeMetadata: RootPathMetadata get() = beforeLease.metadata
        val plannedMetadata: RootPathMetadata get() = plan.after.metadata
        val plannedWrite: RootPathWrite? get() = plan.write

        override val hasPending: Boolean get() = phase == Phase.OWNED

        fun apply(): Boolean {
            checkEdt()
            check(phase == Phase.PREPARED)
            if (held != null || leaseState() != beforeLease || registryValue.readRootPath() != beforeNative) {
                phase = Phase.FOREIGN
                return false
            }
            held = this
            phase = Phase.OWNED
            publish(plan.after)
            if (plan.foundDrift) logManualDrift()
            plan.write?.let(::write)
            return !nativeRelinquished && ownsLease()
        }

        override fun restore(blockedBy: List<AccentCheckpoint>) {
            checkEdt()
            check(phase != Phase.ACCEPTED)
            if (phase == Phase.PREPARED) phase = Phase.RESTORED
            if (!hasPending) return
            if (!ownsLease()) {
                settle(Phase.FOREIGN)
                return
            }
            val current = registryValue.readRootPath()
            if (!nativeRelinquished && current == expectedNative && current != beforeNative) {
                check(blockedBy.none { it is Checkpoint && it.registryValue === registryValue && it.hasPending }) {
                    "Root path restoration is blocked by a newer Registry write"
                }
                write(beforeNative.restoreWrite())
            }
            val restored = registryValue.readRootPath() == beforeNative
            if (ownsLease()) publish(if (restored) beforeLease else beforeLease.withManualDrift())
            settle(if (restored) Phase.RESTORED else Phase.FOREIGN)
        }

        override fun commit() {
            checkEdt()
            check(phase != Phase.PREPARED)
            if (!hasPending) return
            if (!ownsLease()) {
                phase = Phase.FOREIGN
            } else if (nativeRelinquished || registryValue.readRootPath() != expectedNative) {
                publish(plan.after.withManualDrift())
                phase = Phase.FOREIGN
            } else {
                phase = Phase.ACCEPTED
            }
        }

        override fun releaseResources() {
            checkEdt()
            if (!hasPending && held === this) held = null
        }

        override fun retain() {
            checkEdt()
            check(!hasPending || held === this) { "Root path lease recovery lost its hold" }
        }

        private fun ownsLease(): Boolean = held === this && leaseState() == plan.after

        private fun settle(result: Phase) {
            phase = result
            releaseResources()
        }

        private fun write(action: RootPathWrite) {
            try {
                registryValue.writeRootPath(action)
            } finally {
                val observed = registryValue.readRootPath()
                if (observed == expectedNative || action.matches(observed)) {
                    expectedNative = observed
                } else {
                    nativeRelinquished = true
                }
            }
            check(nativeRelinquished || action.matches(expectedNative)) { "Root path Registry write did not settle" }
        }
    }

    internal enum class Phase { PREPARED, OWNED, FOREIGN, RESTORED, ACCEPTED }

    companion object {
        fun getInstance(): RootPathLease = service()

        private val LOG = logger<RootPathLease>()

        private fun logManualDrift() {
            LOG.warn("Project view Registry value changed outside Ayu; preserving the manual value")
        }

        private fun checkEdt() {
            check(SwingUtilities.isEventDispatchThread()) { "Root path lease checkpoints require EDT" }
        }
    }
}

private fun RegistryValue.readRootPath(): RootPathReading =
    RootPathReading(asString(), RootPathBaseline(asBoolean(), isChangedFromDefault()))

private fun RegistryValue.writeRootPath(action: RootPathWrite) {
    when (action) {
        is RootPathWrite.SetVisibility -> setValue(action.shown)
        is RootPathWrite.RestoreRaw -> setValue(action.raw)
        RootPathWrite.Reset -> resetToDefault()
    }
}
