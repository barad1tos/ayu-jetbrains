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
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StudioLegacyFields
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
    initializeLicensedStartup: Boolean,
): AcceptancePlan {
    val target = observed.target
    val runtime = document.runtime.observeEntitlement(observed.rawLicense, observed.observedAtMs)
    val previousEntitlement = document.runtime.confirmedEntitlement()
    val nextEntitlement = runtime.confirmedEntitlement()
    val transactionId = operation.toString()
    val recorded = document.copy(runtime = runtime)
    val initialized =
        if (initializeLicensedStartup) {
            if (observed.rawLicense == null || nextEntitlement != LicenseEntitlement.LICENSED) {
                return AcceptancePlan.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED)
            }
            recorded.withLicensedStartupDefaults(target.target, StudioLegacyFields.proStartupValues, transactionId)
        } else {
            recorded
        }
    val candidate = initialized.rearmPremiumWizard(previousEntitlement, nextEntitlement, transactionId)
    if (candidate == document) return AcceptancePlan.NoChanges

    if (target.presence != TargetPresence.ACTIVE) return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    val current =
        StudioTargets.current(candidate, target.target)
            ?: return AcceptancePlan.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
    val requested =
        if (nextEntitlement != previousEntitlement) {
            StudioEffectPolicy.entitlementRoute(current.appearance, candidate.shared.workspace)
        } else {
            StudioEffectPolicy.licensedStartupRoute(document, candidate, target.target)
        }
    val limitations = observed.limitations.filter { it.owner in requested.owners }
    val header = document.header.copy(revision = document.header.revision + 1, transactionId = transactionId)
    return AcceptancePlan.Commit(
        target = target.target,
        document = candidate.copy(header = header),
        route = StudioApplyPreflight.allowedRoute(requested, limitations),
        limitations = StudioList(limitations),
        native = StudioList(emptyList()),
        lease = AcceptanceLease(document.header.revision, target.generation, observed.capabilityRevision),
        rotation = null,
        trigger = AcceptanceTrigger.ENTITLEMENT_CHANGE,
    )
}

private fun StudioDocument.rearmPremiumWizard(
    previous: LicenseEntitlement,
    next: LicenseEntitlement,
    transactionId: String,
): StudioDocument =
    if (previous == LicenseEntitlement.UNLICENSED && next == LicenseEntitlement.LICENSED) {
        editUiBoolean(WizardAction.ShowPremiumWizard.shownField, false, transactionId)
    } else {
        this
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
