package dev.ayuislands.projectview

import com.intellij.openapi.project.Project

internal data class RootPathBaseline(
    val shown: Boolean,
    val changed: Boolean,
)

internal data class RootPathReading(
    val raw: String,
    val baseline: RootPathBaseline,
) {
    fun restoreWrite(): RootPathWrite = if (baseline.changed) RootPathWrite.RestoreRaw(raw) else RootPathWrite.Reset
}

internal data class RootPathLeases(
    val baseline: RootPathBaseline,
    val projects: Set<Project>,
    val drifted: Boolean = false,
)

/** The dormant values are independent of whether a baseline is active. */
internal data class RootPathMetadata(
    val active: Boolean,
    val shown: Boolean,
    val changed: Boolean,
) {
    val baseline: RootPathBaseline?
        get() = if (active) RootPathBaseline(shown, changed) else null
}

internal data class RootPathLeaseState(
    val owner: RootPathLeases?,
    val metadata: RootPathMetadata,
) {
    fun withManualDrift(): RootPathLeaseState =
        if (owner == null) copy(metadata = metadata.copy(active = false)) else copy(owner = owner.copy(drifted = true))

    fun canRelease(project: Project): Boolean = owner?.let { project in it.projects } ?: metadata.active
}

internal sealed interface RootPathWrite {
    data class SetVisibility(
        val shown: Boolean,
    ) : RootPathWrite

    data class RestoreRaw(
        val raw: String,
    ) : RootPathWrite

    data object Reset : RootPathWrite

    fun matches(reading: RootPathReading): Boolean =
        when (this) {
            is SetVisibility -> reading.raw == shown.toString()
            is RestoreRaw -> reading.raw == raw
            Reset -> !reading.baseline.changed
        }
}

internal data class RootPathRecoveryPlan(
    val before: RootPathReading,
    val beforeMetadata: RootPathMetadata,
    val plannedWrite: RootPathWrite?,
    val plannedMetadata: RootPathMetadata,
) {
    fun canRestore(
        observed: RootPathReading,
        metadata: RootPathMetadata,
    ): Boolean {
        if (observed == before) return metadata == beforeMetadata || metadata == plannedMetadata
        if (metadata != plannedMetadata) return false
        val write = plannedWrite ?: return false
        if (!write.matches(observed)) return false
        return when (write) {
            is RootPathWrite.SetVisibility -> observed.baseline.shown == write.shown
            is RootPathWrite.RestoreRaw -> true
            RootPathWrite.Reset -> beforeMetadata.baseline == observed.baseline
        }
    }
}

internal data class RootPathLeasePlan(
    val after: RootPathLeaseState,
    val write: RootPathWrite? = null,
    val foundDrift: Boolean = false,
)

/** The 2.x callers and Studio use the same shared Registry lease decisions. */
internal object RootPathLeasePolicy {
    private val emptyMetadata = RootPathMetadata(active = false, shown = false, changed = false)

    fun plan(
        before: RootPathLeaseState,
        native: RootPathBaseline,
        projects: Set<Project>,
        hide: Boolean,
    ): RootPathLeasePlan =
        when {
            projects.isEmpty() -> RootPathLeasePlan(before)
            hide -> acquire(before, native, projects)
            else -> release(before, native.shown, projects)
        }

    private fun acquire(
        before: RootPathLeaseState,
        native: RootPathBaseline,
        projects: Set<Project>,
    ): RootPathLeasePlan {
        val owner = before.owner
        if (owner != null) {
            val drifted = owner.drifted || native.shown
            val joined = owner.copy(projects = owner.projects + projects, drifted = drifted)
            return RootPathLeasePlan(before.copy(owner = joined), foundDrift = drifted && !owner.drifted)
        }
        val saved = before.metadata.baseline
        val joined = RootPathLeases(saved ?: native, projects.toSet(), drifted = saved != null && native.shown)
        if (saved != null) return RootPathLeasePlan(before.copy(owner = joined), foundDrift = joined.drifted)
        return RootPathLeasePlan(
            before.copy(owner = joined, metadata = RootPathMetadata(true, native.shown, native.changed)),
            RootPathWrite.SetVisibility(shown = false),
        )
    }

    private fun release(
        before: RootPathLeaseState,
        shown: Boolean,
        projects: Set<Project>,
    ): RootPathLeasePlan {
        val owner = before.owner
        if (owner == null) {
            val saved = before.metadata.baseline ?: return RootPathLeasePlan(before)
            return releaseLast(saved, drifted = shown, foundDrift = shown)
        }
        if (owner.projects.none { it in projects }) return RootPathLeasePlan(before)
        val drifted = owner.drifted || shown
        val foundDrift = drifted && !owner.drifted
        val remaining = owner.projects - projects
        if (remaining.isEmpty()) return releaseLast(owner.baseline, drifted, foundDrift)
        val retained = owner.copy(projects = remaining, drifted = drifted)
        return RootPathLeasePlan(before.copy(owner = retained), foundDrift = foundDrift)
    }

    private fun releaseLast(
        baseline: RootPathBaseline,
        drifted: Boolean,
        foundDrift: Boolean,
    ): RootPathLeasePlan {
        val write =
            when {
                drifted -> null
                baseline.changed -> RootPathWrite.SetVisibility(baseline.shown)
                else -> RootPathWrite.Reset
            }
        return RootPathLeasePlan(RootPathLeaseState(null, emptyMetadata), write, foundDrift)
    }
}
