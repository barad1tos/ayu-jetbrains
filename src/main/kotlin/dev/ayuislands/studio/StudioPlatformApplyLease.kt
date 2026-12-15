package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import dev.ayuislands.studio.model.AcceptancePlan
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
import java.awt.KeyboardFocusManager
import java.awt.Window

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
        private var qualifiedWindow: Window? = null

        override suspend fun qualifies(): Boolean =
            withContext(Dispatchers.EDT) {
                val matches = matchesTargetLifetime()
                if (!matches || !plan.requiresActiveTarget) return@withContext matches
                val window = activeWindowRoot()
                if (!isFocused(project)) return@withContext false
                qualifiedWindow = window
                true
            }

        override fun qualifiesPublication(): Boolean =
            matchesTargetLifetime() &&
                (!plan.requiresActiveTarget || qualifiedWindow === activeWindowRoot())

        private fun matchesTargetLifetime(): Boolean =
            !projectScoped || (project != null && matchesLifetime(project, generation))

        override suspend fun capture(owner: EffectOwner) = null

        override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

        override suspend fun release(accepted: StudioDocument?) = Unit
    }
}

private fun activeWindowRoot(): Window? {
    val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    return generateSequence(window, Window::getOwner).lastOrNull()
}

/** A settings-only Apply can settle its existing journal without reattaching any native owner. */
private object EffectFreeRecovery : StudioRecoveryLease {
    override suspend fun recover(
        owner: EffectOwner,
        receipts: StudioList<PortableReceipt>,
    ) = null

    override suspend fun release(accepted: StudioDocument?) = Unit
}
