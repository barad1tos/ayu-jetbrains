package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioRecoveryLease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Qualifies the admitted target while the existing native owners extend its lease. */
internal fun StudioPlatformTargets.createApplyLeases(): StudioApplyLeases =
    StudioApplyLeases(
        acquire = { plan -> acquirePlatformLease(plan) },
        recover = { journal, _ -> EffectFreeRecovery.takeIf { journal.recovery.owners.isEmpty() } },
    )

private suspend fun StudioPlatformTargets.acquirePlatformLease(plan: AcceptancePlan.Commit): StudioApplyLease {
    val projectScoped = plan.target is StudioTarget.Project
    val project = if (projectScoped) openProjectTargets().singleOrNull { it.target == plan.target }?.project else null
    val generation = plan.lease.targetGeneration
    return object : StudioApplyLease {
        override suspend fun qualifies(): Boolean {
            if (plan.trigger == AcceptanceTrigger.FONT_REMOVAL) return true
            return withContext(Dispatchers.EDT) {
                val matches = !projectScoped || (project != null && matchesLifetime(project, generation))
                matches && (!plan.requiresActiveTarget || isFocused(project))
            }
        }

        override suspend fun capture(owner: EffectOwner) = null

        override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

        override suspend fun release(accepted: StudioDocument?) = Unit
    }
}

/** A settings-only Apply can settle its existing journal without reattaching any native owner. */
private object EffectFreeRecovery : StudioRecoveryLease {
    override suspend fun recover(
        owner: EffectOwner,
        receipts: StudioList<PortableReceipt>,
    ) = null

    override suspend fun release(accepted: StudioDocument?) = Unit
}
