package dev.ayuislands.studio.session

import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.fields.editUiBoolean
import dev.ayuislands.studio.fields.observeEntitlement
import dev.ayuislands.studio.fields.resolveEntitlement
import dev.ayuislands.studio.fields.shownField
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import java.util.UUID

internal data class StudioEntitlementObservation(
    val target: TargetObservation,
    val capabilityRevision: Long,
    val rawLicense: Boolean?,
    val observedAtMs: Long,
    val limitations: StudioList<EffectLimitation>,
)

/** Reapply retained appearance and shared Workspace effects for a definitive entitlement change. */
internal fun planEntitlementChange(
    document: StudioDocument,
    observed: StudioEntitlementObservation,
    operation: UUID,
): AcceptancePlan {
    val runtime = document.runtime.observeEntitlement(observed.rawLicense, observed.observedAtMs)
    if (runtime == document.runtime) return AcceptancePlan.NoChanges

    val target = observed.target
    if (target.presence != TargetPresence.ACTIVE) return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    val current =
        StudioTargets.current(document, target.target)
            ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    val previousEntitlement = document.runtime.confirmedEntitlement()
    val nextEntitlement = runtime.confirmedEntitlement()
    val requested =
        if (nextEntitlement != previousEntitlement) {
            StudioEffectPolicy.entitlementRoute(current.appearance, document.shared.workspace)
        } else {
            StudioEffectRoute()
        }
    val limitations = observed.limitations.filter { it.owner in requested.owners }
    val transactionId = operation.toString()
    val candidate =
        if (previousEntitlement == LicenseEntitlement.UNLICENSED && nextEntitlement == LicenseEntitlement.LICENSED) {
            document.editUiBoolean(WizardAction.ShowPremiumWizard.shownField, false, transactionId)
        } else {
            document
        }
    val header = document.header.copy(revision = document.header.revision + 1, transactionId = transactionId)
    return AcceptancePlan.Commit(
        target = target.target,
        document = candidate.copy(header = header, runtime = runtime),
        route = StudioApplyPreflight.allowedRoute(requested, limitations),
        limitations = StudioList(limitations),
        native = StudioList(emptyList()),
        lease = AcceptanceLease(document.header.revision, target.generation, observed.capabilityRevision),
        rotation = null,
        trigger = AcceptanceTrigger.ENTITLEMENT_CHANGE,
    )
}

internal fun qualifyEntitlement(
    plan: AcceptancePlan.Commit,
    expected: StudioEntitlementObservation,
    observe: () -> StudioEntitlementObservation?,
): () -> Boolean {
    val runtime = plan.document.runtime
    val entitlement = runtime.confirmedEntitlement()
    return {
        val latest = observe()
        latest != null &&
            latest.target == expected.target &&
            latest.capabilityRevision == expected.capabilityRevision &&
            runtime.resolveEntitlement(latest.rawLicense, latest.observedAtMs).entitlement == entitlement
    }
}
