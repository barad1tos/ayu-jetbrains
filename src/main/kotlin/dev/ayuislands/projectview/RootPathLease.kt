package dev.ayuislands.projectview

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.registry.RegistryValue
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.AccentCheckpoint
import javax.swing.SwingUtilities

@Service(Service.Level.APP)
internal class RootPathLease {
    private var current: RootPathLeaseState? = null
    private var held: Checkpoint? = null

    @RequiresEdt
    fun prepare(
        projects: Set<Project>,
        hide: Boolean,
        registryValue: RegistryValue,
        acceptedMetadata: RootPathMetadata,
    ): Checkpoint? {
        checkEdt()
        check(held == null) { "Root path lease recovery must settle before capture" }
        val retained = current?.owner
        val live =
            retained
                ?.projects
                ?.filterNot(Project::isDisposed)
                .orEmpty()
                .toSet()
        val owner = retained?.copy(projects = live)?.takeIf { live.isNotEmpty() }
        val before = RootPathLeaseState(owner, current?.metadata ?: acceptedMetadata)
        current = before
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
        val lease = current ?: RootPathLeaseState(null, plan.beforeMetadata)
        if (held != null || lease.owner != null) return false
        val observed = registryValue.readRootPath()
        if (!plan.canRestore(observed, lease.metadata)) return false
        if (observed != plan.before) {
            if (registryValue.isChangedSinceAppStart) return false
            registryValue.writeRootPath(plan.before.restoreWrite())
            if (registryValue.readRootPath() != plan.before) return false
            if (held != null || (current ?: lease) != lease) return false
        }
        current = lease.copy(metadata = plan.beforeMetadata)
        return true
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
            if (held != null ||
                (current ?: beforeLease) != beforeLease ||
                registryValue.readRootPath() != beforeNative
            ) {
                phase = Phase.FOREIGN
                return false
            }
            held = this
            phase = Phase.OWNED
            current = plan.after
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
            val observed = registryValue.readRootPath()
            if (!nativeRelinquished && observed == expectedNative && observed != beforeNative) {
                check(blockedBy.none { it is Checkpoint && it.registryValue === registryValue && it.hasPending }) {
                    "Root path restoration is blocked by a newer Registry write"
                }
                write(beforeNative.restoreWrite())
            }
            val restored = registryValue.readRootPath() == beforeNative
            if (ownsLease()) current = if (restored) beforeLease else beforeLease.withManualDrift()
            settle(if (restored) Phase.RESTORED else Phase.FOREIGN)
        }

        fun confirmedMetadata(): RootPathMetadata {
            checkEdt()
            check(ownsLease() && !nativeRelinquished && registryValue.readRootPath() == expectedNative) {
                "The Project View Registry value changed before Apply was accepted"
            }
            return plan.after.metadata
        }

        override fun commit() {
            checkEdt()
            check(phase != Phase.PREPARED)
            if (!hasPending) return
            if (!ownsLease()) {
                phase = Phase.FOREIGN
            } else if (nativeRelinquished || registryValue.readRootPath() != expectedNative) {
                current = plan.after.withManualDrift()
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

        private fun ownsLease(): Boolean = held === this && current == plan.after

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
