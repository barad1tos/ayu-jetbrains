package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.CgpAccess
import dev.ayuislands.accent.CgpPart
import dev.ayuislands.accent.CgpViewport
import dev.ayuislands.accent.currentCodeGlanceViewport
import dev.ayuislands.integration.IntegrationOwnership
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Retains the observed viewport until its ownership can be published with Apply. */
internal class StudioCodeGlanceCapture private constructor(
    val operation: StudioOwnerOperation?,
    private val claim: StudioIntegrationClaim<CgpViewport>,
    private val access: CgpAccess,
    private val expected: CgpViewport,
    private val dispatcher: CoroutineDispatcher,
) {
    suspend fun qualifies(): Boolean = withContext(dispatcher) { access.isTarget(currentCodeGlanceViewport()) }

    suspend fun settledRuntime(runtime: StudioRuntimeState): StudioRuntimeState {
        val confirmed =
            withContext(dispatcher) {
                access.isTarget(currentCodeGlanceViewport()) && access.readViewport() == expected
            }
        check(confirmed) { "The CodeGlance Pro viewport changed before Apply was accepted" }
        return StudioCodeGlanceOwnership.publish(runtime, claim)
    }

    companion object {
        private val journal = StudioIntegrationReceipts("code-glance-viewport", CgpPart.entries)
        private val effectOwners = setOf(EffectOwner.ACCENT, EffectOwner.PLUGINS)

        fun captures(receipt: PortableReceipt): Boolean = journal.captures(receipt)

        suspend fun settle(
            capture: StudioCodeGlanceCapture?,
            runtime: StudioRuntimeState,
            explicitEnable: Boolean,
        ): StudioRuntimeState {
            if (capture != null) return capture.settledRuntime(runtime)
            return if (explicitEnable) StudioCodeGlanceOwnership.confirmExplicitEnable(runtime) else runtime
        }

        suspend fun capture(
            plan: AcceptancePlan.Commit,
            input: AccentUiInput,
            dispatcher: CoroutineDispatcher,
            observeProcess: () -> StudioProcess,
        ): StudioCodeGlanceCapture? {
            val preferences = StudioPluginsEditing.settings(plan.document.shared.plugins)
            val claim = StudioCodeGlanceOwnership.read(plan.document.runtime)
            if (!preferences.isEnabled(StudioPluginsToggle.CODE_GLANCE_INTEGRATION) &&
                claim.ownership in setOf(IntegrationOwnership.UNOWNED, IntegrationOwnership.SUSPENDED)
            ) {
                return null
            }
            val available =
                plan.document.runtime.codeGlanceLicenseAllowsSync() &&
                    plan.limitations.none { it.blocksEffect && it.owner in effectOwners }
            val observation =
                withContext(dispatcher) {
                    val access = currentCodeGlanceViewport()?.let(::CgpAccess) ?: return@withContext null
                    val current = access.readViewport()
                    val requested =
                        if (available) {
                            preferences.codeGlanceViewport(input.accent.studioAccentHex(), AyuVariant.detect() == null)
                        } else {
                            null
                        }
                    val change = claim.planCodeGlance(current, requested, plan.route.integrations.enablesCodeGlance)
                    change?.let { ViewportObservation(access, current, it) }
                } ?: return null
            val (access, current, change) = observation
            val target = change.target ?: current
            val operation =
                if (target == current) {
                    null
                } else {
                    journal.capture(
                        nativeTarget(access, dispatcher),
                        current,
                        target,
                        observeProcess(),
                        plan.document.header.transactionId,
                    )
                }
            return StudioCodeGlanceCapture(operation, change.claim, access, target, dispatcher)
        }

        fun reattach(
            receipts: List<PortableReceipt>,
            transaction: String,
            dispatcher: CoroutineDispatcher,
            observeProcess: () -> StudioProcess?,
        ): StudioOwnerOperation? {
            if (receipts.isEmpty()) return null
            return journal.reattach(receipts, transaction, observeProcess(), dispatcher) resolve@{ retained ->
                val access = currentCodeGlanceViewport()?.let(::CgpAccess) ?: return@resolve null
                val current = access.readViewport()
                val before = reconstruct(current, retained, PortableReceipt::before)
                val target = reconstruct(current, retained, PortableReceipt::lastWritten)
                journal.recovering(nativeTarget(access, dispatcher), before, target, retained)
            }
        }

        private fun nativeTarget(
            access: CgpAccess,
            dispatcher: CoroutineDispatcher,
        ): StudioIntegrationTarget<CgpPart, CgpViewport> =
            StudioIntegrationTarget(
                dispatcher = dispatcher,
                isCurrent = { access.isTarget(currentCodeGlanceViewport()) },
                read = access::readViewport,
                write = access::writePart,
                value = ::value,
                refresh = {},
            )

        private fun reconstruct(
            current: CgpViewport,
            receipts: List<PortableReceipt>,
            valueFrom: (PortableReceipt) -> NativeValue,
        ): CgpViewport =
            receipts.fold(current) { viewport, receipt ->
                val raw = StudioNativeEvidence.readValue(valueFrom(receipt))
                when (CgpPart.valueOf(receipt.identity.field)) {
                    CgpPart.COLOR -> viewport.copy(color = (raw as RawValue.Text).value)
                    CgpPart.BORDER -> viewport.copy(border = (raw as RawValue.Text).value)
                    CgpPart.THICKNESS -> viewport.copy(thickness = (raw as RawValue.Integer).value)
                }
            }

        private fun value(
            viewport: CgpViewport,
            part: CgpPart,
        ): RawValue =
            when (part) {
                CgpPart.COLOR -> RawValue.Text(viewport.color)
                CgpPart.BORDER -> RawValue.Text(viewport.border)
                CgpPart.THICKNESS -> RawValue.Integer(viewport.thickness)
            }
    }

    private data class ViewportObservation(
        val access: CgpAccess,
        val current: CgpViewport,
        val change: StudioIntegrationPlan<CgpViewport>,
    )
}
