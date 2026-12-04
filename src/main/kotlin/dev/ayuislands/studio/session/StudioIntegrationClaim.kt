package dev.ayuislands.studio.session

import dev.ayuislands.integration.IntegrationOwnership

/** Describes an optional integration's claim without reading or writing its vendor settings. */
internal data class StudioIntegrationClaim<Snapshot : Any>(
    val migrated: Boolean,
    val ownership: IntegrationOwnership,
    val base: Snapshot?,
    val applied: Snapshot?,
) {
    fun plan(
        current: Snapshot,
        requested: Snapshot?,
        explicitEnable: Boolean,
    ): StudioIntegrationPlan<Snapshot>? {
        if (ownership == IntegrationOwnership.OWNED && applied != current) return suspendClaim()
        if (requested == null) {
            if (ownership != IntegrationOwnership.OWNED) return null
            val original = checkNotNull(base) { "The owned integration has no recorded baseline" }
            val released = StudioIntegrationClaim<Snapshot>(true, IntegrationOwnership.UNOWNED, null, null)
            return StudioIntegrationPlan(original, released)
        }
        if (!explicitEnable) {
            if (ownership == IntegrationOwnership.SUSPENDED) return null
            if (!migrated && ownership == IntegrationOwnership.UNOWNED) return suspendClaim()
        }
        val original = if (ownership == IntegrationOwnership.OWNED) checkNotNull(base) else current
        val updated = StudioIntegrationClaim(true, IntegrationOwnership.OWNED, original, requested)
        return StudioIntegrationPlan(requested, updated)
    }

    private fun suspendClaim(): StudioIntegrationPlan<Snapshot> =
        StudioIntegrationPlan(null, copy(migrated = true, ownership = IntegrationOwnership.SUSPENDED))
}

internal data class StudioIntegrationPlan<Snapshot : Any>(
    val target: Snapshot?,
    val claim: StudioIntegrationClaim<Snapshot>,
)
