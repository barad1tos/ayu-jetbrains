package dev.ayuislands.studio.session

import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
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
    )

    enum class Scope { PANES_AND_FOCUS, FOCUS_ONLY }

    private val holds = StudioGlowHolds()
    private var capturedTargets: List<Target> = emptyList()

    override suspend fun qualifies(): Boolean =
        delegate.qualifies() && (qualification == null || withContext(nativeContext) { qualification.isCurrent() })

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.GLOW) return delegate.capture(owner)
        if (qualification?.hasNativeTargets == false) return null
        val current = checkNotNull(StudioTargets.current(plan.document, plan.target))
        val settings = StudioGlowProjection.settings(current.appearance)
        val selection = plan.route.glow
        return withContext(nativeContext) {
            capturedTargets = observeTargets()
            val targets =
                capturedTargets.map { target ->
                    when (target.scope) {
                        Scope.PANES_AND_FOCUS ->
                            StudioGlowPlanning.target(
                                target.manager,
                                selection,
                                settings,
                                target.accents,
                                target.available,
                            )

                        Scope.FOCUS_ONLY ->
                            StudioGlowTarget(
                                target.manager,
                                focusEdit =
                                    StudioGlowPlanning.focusEdit(
                                        selection,
                                        settings,
                                        target.accents.focus,
                                        target.available,
                                    ),
                            )
                    }
                }
            StudioGlowOperation.capture(
                targets,
                holds,
                process,
                plan.document.header.transactionId,
                nativeContext,
            )
        }
    }

    override suspend fun release(accepted: StudioDocument?) {
        withContext(nativeContext) { holds.release { refresh(it, accepted) } }
        delegate.release(accepted)
        if (accepted != null && qualification?.hasNativeTargets == true) {
            qualification.publish(accepted, capturedTargets)
        }
    }
}

/** Checks availability for the admitted attempt and publishes the effects retained by that same attempt. */
internal class StudioGlowQualification(
    val hasNativeTargets: Boolean,
    val isCurrent: () -> Boolean,
    val publish: suspend (StudioDocument, List<StudioGlowApplyLease.Target>) -> Unit,
)

internal class StudioGlowPublication(
    val qualify: suspend (AcceptancePlan.Commit) -> StudioGlowQualification,
    val restore: suspend (StudioDocument, StudioTarget) -> Unit,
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
