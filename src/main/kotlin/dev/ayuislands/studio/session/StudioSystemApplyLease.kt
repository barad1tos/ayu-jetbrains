package dev.ayuislands.studio.session

import dev.ayuislands.AyuTheme
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.SystemAppearanceProvider.Appearance
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

internal fun StudioApplyLeases.withSystemAppearance(
    nativeContext: () -> CoroutineContext,
    observeAppearance: suspend () -> Appearance?,
    host: StudioThemeHost = StudioIdeThemeHost(),
    schemeHost: StudioSchemeHost = StudioIdeSchemeHost(),
    observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() },
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.SYSTEM,
        acquireOwner = { plan, acquireDelegate ->
            val context = nativeContext()
            StudioSystemApplyLease(
                acquireDelegate(),
                plan,
                context,
                host,
                StudioSchemeSelection(context, schemeHost),
                observeAppearance,
                observeProcess,
            )
        },
        reattach = { journal, receipts ->
            val context = nativeContext()
            val schemes = StudioSchemeSelection(context, schemeHost)
            val process = observeProcess().getOrNull()
            val operations =
                receipts.map { receipt ->
                    val reattached =
                        if (StudioSchemeSelectionReceipt.owns(receipt)) {
                            schemes.reattach(journal.token.transactionId, receipt, process)
                        } else {
                            StudioSystemThemeRecovery.reattach(journal.token, receipt, context, host, process)
                        }
                    reattached ?: return@bindNativeOwner null
                }
            StudioOwnerOperations(operations, restoreIndependently = true)
        },
    ).withRotationVariant { plan, current ->
        val change = observeThemeChange(plan, nativeContext(), host, observeAppearance)
        if (change == null) current else AyuVariant.fromThemeName(change.requested.name)
    }

private class StudioSystemApplyLease(
    private val delegate: StudioApplyLease,
    private val plan: AcceptancePlan.Commit,
    private val nativeContext: CoroutineContext,
    private val host: StudioThemeHost,
    private val schemes: StudioSchemeSelection,
    private val observeAppearance: suspend () -> Appearance?,
    private val observeProcess: () -> Result<StudioProcess>,
) : StudioApplyLease by delegate {
    private var themeOperation: StudioSystemThemeOperation? = null

    override suspend fun qualifies(): Boolean = delegate.qualifies() && themeOperation?.qualifies() != false

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.SYSTEM) return delegate.capture(owner)
        val change = observeThemeChange(plan, nativeContext, host, observeAppearance) ?: return null
        return withContext(nativeContext) {
            val (before, requested, syncEditorScheme) = change
            val process = observeProcess().getOrThrow()
            val transaction = plan.document.header.transactionId
            val receipt =
                StudioSystemThemeReceipt.capture(
                    transaction,
                    process,
                    checkNotNull(before.theme).id,
                    requested.id,
                )
            val theme = StudioSystemThemeOperation(nativeContext, host, before, requested, receipt)
            val scheme =
                plan.route.themeChoice?.let {
                    val variant = checkNotNull(AyuVariant.fromThemeName(requested.name))
                    schemes.capture(transaction, process, variant, syncEditorScheme)
                }
            themeOperation = theme
            if (scheme == null) theme else StudioOwnerOperations(listOf(theme, scheme), restoreIndependently = true)
        }
    }
}

private data class StudioSystemThemeChange(
    val before: StudioThemeState,
    val requested: AyuTheme,
    val syncEditorScheme: Boolean,
)

private suspend fun observeThemeChange(
    plan: AcceptancePlan.Commit,
    nativeContext: CoroutineContext,
    host: StudioThemeHost,
    observeAppearance: suspend () -> Appearance?,
): StudioSystemThemeChange? {
    val choice = plan.route.themeChoice
    if (choice == null && !plan.route.syncAppearance) return null
    val settings = checkNotNull(StudioLegacyProjection.project(plan.document, plan.target)).settings
    val requestedName = choice?.selected ?: rememberedTheme(settings, observeAppearance()) ?: return null
    return withContext(nativeContext) {
        val before = host.observe()
        val requested = host.installed().singleOrNull { it.name == requestedName }
        if (choice != null) {
            val current = checkNotNull(before.theme) { "The active native theme is unavailable" }
            check(choice.source == null || current.name == choice.source) { "Active theme changed before Apply" }
            checkNotNull(requested) { "Requested native theme is no longer installed" }
        }
        val selected = before.theme ?: return@withContext null
        if (choice == null && (AyuVariant.fromThemeName(selected.name) == null || selected.name == requestedName)) {
            return@withContext null
        }
        requested?.let { StudioSystemThemeChange(before, it, settings.syncEditorScheme) }
    }
}

private fun rememberedTheme(
    settings: AyuSettingsView,
    appearance: Appearance?,
): String? =
    when (appearance) {
        Appearance.DARK -> settings.lastDarkAppearanceTheme
        Appearance.LIGHT -> settings.lastLightAppearanceTheme
        null -> null
    }
