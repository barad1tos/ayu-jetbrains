package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.indent.CurrentIrPalette
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.indent.IrPaletteAccess
import dev.ayuislands.indent.currentIndentRainbowPaletteAccess
import dev.ayuislands.integration.IntegrationOwnership
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioProcess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** The accepted ownership projection and the native palette it is based on. */
internal class StudioIndentRainbowCapture private constructor(
    val operation: StudioOwnerOperation?,
    val ownership: StudioIndentRainbowOwnership,
    private val access: IrPaletteAccess,
    private val expected: IrPalette,
    private val dispatcher: CoroutineDispatcher,
) {
    suspend fun qualifies(): Boolean =
        withContext(dispatcher) { currentIndentRainbowPaletteAccess()?.identity === access.identity }

    suspend fun confirmsPalette(): Boolean =
        withContext(dispatcher) {
            val current = currentIndentRainbowPaletteAccess()
            current?.identity === access.identity && access.readPalette().palette == expected
        }

    companion object {
        suspend fun capture(
            plan: AcceptancePlan.Commit,
            input: AccentUiInput,
            dispatcher: CoroutineDispatcher,
            observeProcess: () -> StudioProcess,
        ): StudioIndentRainbowCapture? {
            val preferences = StudioPluginsEditing.settings(plan.document.shared.plugins)
            val ownership = StudioIndentRainbowOwnership.read(plan.document.runtime)
            if (!preferences.isEnabled(StudioPluginsToggle.INDENT_RAINBOW_INTEGRATION) &&
                ownership.ownership in setOf(IntegrationOwnership.UNOWNED, IntegrationOwnership.SUSPENDED)
            ) {
                return null
            }
            val available = plan.limitations.none { it.blocksEffect && it.owner in paletteOwners }
            val observed =
                withContext(dispatcher) {
                    val access = currentIndentRainbowPaletteAccess() ?: return@withContext null
                    val before = access.readPalette()
                    val requested =
                        if (available) {
                            preferences.indentRainbowPalette(input.accent.studioAccentHex(), AyuVariant.detect())
                        } else {
                            null
                        }
                    val change = ownership.plan(before.palette, requested, plan.route.integrations.enablesIndentRainbow)
                    change?.let { Observation(IndentPaletteSnapshot(access, before), it) }
                } ?: return null
            val desired = observed.change.palette
            val snapshot = observed.snapshot
            val operation =
                if (desired == null || desired == snapshot.current.palette) {
                    null
                } else {
                    val origin = observeProcess()
                    withContext(dispatcher) {
                        StudioIndentRainbowOperation.capture(
                            snapshot,
                            origin,
                            plan.document.header.transactionId,
                            dispatcher,
                            desired,
                        )
                    }
                }
            return StudioIndentRainbowCapture(
                operation,
                observed.change.ownership,
                snapshot.access,
                desired ?: snapshot.current.palette,
                dispatcher,
            )
        }

        private val paletteOwners = setOf(EffectOwner.ACCENT, EffectOwner.PLUGINS)
    }

    private data class Observation(
        val snapshot: IndentPaletteSnapshot,
        val change: StudioIndentRainbowPlan,
    )
}

internal data class IndentPaletteSnapshot(
    val access: IrPaletteAccess,
    val current: CurrentIrPalette,
)
