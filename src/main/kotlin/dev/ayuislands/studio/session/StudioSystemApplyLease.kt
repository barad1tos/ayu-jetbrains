package dev.ayuislands.studio.session

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.SystemAppearanceProvider.Appearance
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal fun StudioApplyLeases.withSystemAppearance(
    nativeDispatcher: CoroutineDispatcher,
    observeAppearance: suspend () -> Appearance?,
    host: StudioThemeHost = StudioIdeThemeHost(),
    observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() },
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.SYSTEM,
        acquireOwner = { plan, acquireDelegate ->
            StudioSystemApplyLease(acquireDelegate(), plan, nativeDispatcher, host, observeAppearance, observeProcess)
        },
        reattach = { journal, receipts ->
            StudioSystemThemeRecovery.reattach(
                journal.token,
                receipts,
                nativeDispatcher,
                host,
                observeProcess().getOrNull(),
            )
        },
    )

private class StudioSystemApplyLease(
    private val delegate: StudioApplyLease,
    private val plan: AcceptancePlan.Commit,
    private val nativeDispatcher: CoroutineDispatcher,
    private val host: StudioThemeHost,
    private val observeAppearance: suspend () -> Appearance?,
    private val observeProcess: () -> Result<StudioProcess>,
) : StudioApplyLease by delegate {
    private var themeOperation: StudioSystemThemeOperation? = null

    override suspend fun qualifies(): Boolean = delegate.qualifies() && themeOperation?.qualifies() != false

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.SYSTEM) return delegate.capture(owner)
        if (!plan.route.syncAppearance) return null
        val settings = checkNotNull(StudioLegacyProjection.project(plan.document, plan.target)).settings
        val requestedName =
            when (observeAppearance()) {
                Appearance.DARK -> settings.lastDarkAppearanceTheme
                Appearance.LIGHT -> settings.lastLightAppearanceTheme
                null -> null
            } ?: return null
        return withContext(nativeDispatcher) {
            val before = host.observe()
            val selected = before.theme ?: return@withContext null
            if (AyuVariant.fromThemeName(selected.name) == null ||
                selected.name == requestedName
            ) {
                return@withContext null
            }
            val requested = host.installed().singleOrNull { it.name == requestedName } ?: return@withContext null
            val process = observeProcess().getOrThrow()
            val receipt =
                StudioSystemThemeReceipt.capture(
                    plan.document.header.transactionId,
                    process,
                    selected.id,
                    requested.id,
                )
            StudioSystemThemeOperation(nativeDispatcher, host, before, requested, receipt).also { themeOperation = it }
        }
    }
}
