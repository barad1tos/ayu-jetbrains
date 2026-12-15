package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioGlowSelection
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.RecoveryPurpose
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** Binds Glow writes to the Apply journal and releases holds using its durable outcome. */
internal class StudioGlowApplyLease(
    private val delegate: StudioApplyLease,
    private val plan: AcceptancePlan.Commit,
    private val process: StudioProcess,
    private val nativeContext: CoroutineContext,
    private val observeTargets: suspend () -> List<Target>,
    private val refresh: (GlowOverlayManager, StudioDocument?) -> Unit,
    private val qualification: StudioGlowQualification?,
) : StudioApplyLease by delegate {
    /** The host supplies the exact managers and already confirmed native Accent and availability. */
    data class Target(
        val manager: GlowOverlayManager,
        val accents: StudioGlowPlanning.Accents,
        val available: Boolean,
        val scope: Scope,
        val paneOwner: StudioTarget? = null,
        val focusOwner: StudioTarget? = null,
        val focusAccentSource: ((AccentContext) -> AccentHex?)? = null,
    )

    enum class Scope { PANES_AND_FOCUS, FOCUS_ONLY }

    private val holds = StudioGlowHolds()
    private var capturedTargets: List<Target> = emptyList()

    override suspend fun qualifies(): Boolean =
        delegate.qualifies() && (qualification == null || withContext(nativeContext) { qualification.isCurrent() })

    override fun qualifiesPublication(): Boolean =
        delegate.qualifiesPublication() && qualification?.isCurrent() != false

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.GLOW) return delegate.capture(owner)
        if (qualification?.hasNativeTargets == false) return null
        return withContext(nativeContext) {
            capturedTargets = observeTargets()
            StudioGlowOperation.capture(
                capturedTargets.map(::planGlow),
                holds,
                process,
                plan.document.header.transactionId,
                nativeContext,
            )
        }
    }

    private fun planGlow(target: Target): StudioGlowTarget {
        val focusOwner = target.focusOwner ?: plan.target
        val focus =
            StudioGlowPlanning.focusEdit(
                plan.glowSelection(focusOwner),
                settings(focusOwner),
                target.accents.focus,
                target.available,
            )
        if (target.scope == Scope.FOCUS_ONLY) return StudioGlowTarget(target.manager, focusEdit = focus)

        val paneOwner = target.paneOwner ?: plan.target
        val planned =
            StudioGlowPlanning.target(
                target.manager,
                plan.glowSelection(paneOwner),
                settings(paneOwner),
                target.accents,
                target.available,
            )
        return planned.copy(focusEdit = focus)
    }

    private fun settings(target: StudioTarget) =
        StudioGlowProjection.settings(checkNotNull(StudioTargets.current(plan.document, target)).appearance)

    override suspend fun release(accepted: StudioDocument?) {
        withContext(nativeContext) { holds.release { refresh(it, accepted) } }
        delegate.release(accepted)
        if (accepted != null) qualification?.publish?.invoke(accepted, capturedTargets)
    }
}

/** Shared availability changes own dependent effects, while an override keeps its appearance fields. */
internal fun AcceptancePlan.Commit.glowSelection(target: StudioTarget): StudioGlowSelection =
    if (target == this.target) {
        route.glow
    } else {
        val dependencies = route.glow.dependencies
        val shared =
            if (trigger == AcceptanceTrigger.ENTITLEMENT_CHANGE) {
                StudioList((dependencies + GlowDependency.AVAILABILITY).distinct())
            } else {
                dependencies
            }
        StudioGlowSelection(dependencies = shared)
    }

/** Checks availability through thread-safe reads and publishes the effects retained by the attempt. */
internal class StudioGlowQualification(
    val hasNativeTargets: Boolean,
    val isCurrent: () -> Boolean,
    val publish: suspend (StudioDocument, List<StudioGlowApplyLease.Target>) -> Unit,
)

internal class StudioGlowPublication(
    val qualify: suspend (AcceptancePlan.Commit) -> StudioGlowQualification,
    val restore: suspend (StudioDocument, StudioTarget, RecoveryPurpose?) -> Unit,
)

/** Routes live Glow capture and restart recovery through the same owner binding. */
internal fun StudioApplyLeases.withGlow(
    nativeContext: CoroutineContext,
    observeTargets: suspend (AcceptancePlan.Commit) -> List<StudioGlowApplyLease.Target>,
    refresh: (GlowOverlayManager, StudioDocument?) -> Unit,
    observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() },
    publication: StudioGlowPublication? = null,
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.GLOW,
        acquireOwner = { plan, acquireDelegate ->
            val process = observeProcess().getOrThrow()
            StudioGlowApplyLease(
                acquireDelegate(),
                plan,
                process,
                nativeContext,
                observeTargets = { observeTargets(plan) },
                refresh = refresh,
                qualification = publication?.let { withContext(nativeContext) { it.qualify(plan) } },
            )
        },
        reattach = { journal, receipts ->
            StudioGlowRecovery.reattach(journal.token, receipts, observeProcess().getOrNull())
        },
        publishAccepted = publication?.restore,
        publishOnApply = false,
    )
