package dev.ayuislands.studio.session

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.theme.AyuEditorSchemeBinder
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOwner
import dev.ayuislands.vcs.VcsColorApplier
import dev.ayuislands.vcs.VcsColorSnapshot
import dev.ayuislands.vcs.VcsPaletteChange
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

internal fun StudioApplyLeases.withVcs(
    nativeContext: CoroutineContext,
    editor: StudioEditorSchemes,
    observeVariant: () -> AyuVariant? = { AyuVariant.detect() },
    observeEntitlement: () -> LicenseEntitlement,
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.VCS,
        acquireOwner = { plan, acquireDelegate ->
            StudioVcsApplyLease(acquireDelegate(), plan, nativeContext, editor, observeVariant, observeEntitlement)
        },
        reattach = { journal, receipts ->
            StudioEditorSchemeOperation.reattachRegistered(
                StudioEditorSchemeDomain.VCS,
                journal.token.transactionId,
                receipts,
                nativeContext,
                editor,
            )
        },
    )

private class StudioVcsApplyLease(
    private val delegate: StudioApplyLease,
    private val plan: AcceptancePlan.Commit,
    private val nativeContext: CoroutineContext,
    private val editor: StudioEditorSchemes,
    private val observeVariant: () -> AyuVariant?,
    private val observeEntitlement: () -> LicenseEntitlement,
) : StudioApplyLease by delegate {
    private data class Eligibility(
        val variant: AyuVariant?,
        val entitlement: LicenseEntitlement,
    )

    private var eligibility: Eligibility? = null
    private var operations = emptyList<StudioEditorSchemeOperation>()
    private var paletteVariant: AyuVariant? = null

    override suspend fun qualifies(): Boolean =
        delegate.qualifies() &&
            eligibility?.let { expected -> expected == observeEligibility() } != false &&
            operations.all { it.qualifies() } &&
            paletteVariant?.let { variant -> observesMatchingScheme(variant) } != false

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.VCS) return delegate.capture(owner)
        val accepted = checkNotNull(StudioTargets.current(plan.document, plan.target))
        val requested = StudioVcsProjection.snapshot(accepted.appearance)
        val observed = observeEligibility()
        val transactionId = plan.document.header.transactionId
        eligibility = observed
        if (requested.enabled && observed.entitlement == LicenseEntitlement.UNKNOWN) return null
        if (requested.enabled && observed.entitlement == LicenseEntitlement.LICENSED) {
            val variant = observed.variant ?: return null
            operations = listOfNotNull(capturePalette(transactionId, requested, variant))
            if (operations.isNotEmpty()) paletteVariant = variant
        } else {
            val rearm =
                !requested.enabled && plan.trigger == AcceptanceTrigger.USER_APPLY && plan.route.themeChoice == null
            operations = captureRestore(transactionId, rearm)
        }
        return StudioEditorSchemeOperation.compose(operations)
    }

    private suspend fun observeEligibility(): Eligibility =
        withContext(nativeContext) { Eligibility(observeVariant(), observeEntitlement()) }

    private suspend fun observesMatchingScheme(variant: AyuVariant): Boolean =
        withContext(nativeContext) {
            editor.observe().active?.let { AyuEditorSchemeBinder.matchesVariant(it.name, variant) } == true
        }

    private suspend fun capturePalette(
        transactionId: String,
        requested: VcsColorSnapshot,
        variant: AyuVariant,
    ): StudioEditorSchemeOperation? =
        StudioEditorSchemeOperation.capture(
            StudioEditorSchemeDomain.VCS,
            transactionId,
            nativeContext,
            editor,
        ) { scheme ->
            if (!AyuEditorSchemeBinder.matchesVariant(scheme.name, variant)) return@capture emptyList()
            val owner = EditorSchemeOwner.Vcs
            VcsColorApplier.prepare(scheme, requested, variant, isLicensed = true).map { change ->
                when (change) {
                    is VcsPaletteChange.ColorValue ->
                        EditorSchemeOverrides.prepareColorOverride(scheme, owner, change.key, change.value)
                    is VcsPaletteChange.AttributeValue ->
                        EditorSchemeOverrides.prepareAttributeOverride(scheme, owner, change.key, change.value)
                }
            }
        }

    private suspend fun captureRestore(
        transactionId: String,
        rearm: Boolean,
    ): List<StudioEditorSchemeOperation> =
        StudioEditorSchemeOperation.captureRegistered(
            StudioEditorSchemeDomain.VCS,
            transactionId,
            nativeContext,
            editor,
            RegisteredSchemePreparation(
                registered = { scheme ->
                    EditorSchemeOverrides.Recovery.prepareRestore(scheme, EditorSchemeOwner.Vcs, rearm)
                },
            ),
        )
}
