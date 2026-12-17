package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.options.SchemeState
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.syntax.SyntaxIntensityService
import dev.ayuislands.syntax.SyntaxPreparedChanges
import dev.ayuislands.syntax.SyntaxPresetConfig
import dev.ayuislands.syntax.SyntaxSchemeChange
import dev.ayuislands.theme.EditorSchemeOverrides
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap
import kotlin.coroutines.CoroutineContext

internal fun StudioApplyLeases.withSyntax(
    nativeContext: CoroutineContext,
    editor: StudioEditorSchemes,
    observeEntitlement: () -> LicenseEntitlement,
    publishStyles: (SyntaxPresetConfig, Boolean) -> Unit = { config, licensed ->
        SyntaxIntensityService.getInstance().publishAcceptedFontStyles(config, licensed)
    },
    prepare: (SyntaxPresetConfig, Boolean, Boolean) -> SyntaxPreparedChanges = { config, licensed, ignoreColors ->
        SyntaxIntensityService.getInstance().prepare(config, licensed, ignoreColors)
    },
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.SYNTAX,
        acquireOwner = { plan, acquireDelegate ->
            val delegate = acquireDelegate()
            val entitlement = withContext(nativeContext) { observeEntitlement() }
            StudioSyntaxApplyLease(delegate, plan, nativeContext, editor, entitlement, observeEntitlement, prepare)
        },
        reattach = { journal, receipts ->
            StudioEditorSchemeOperation.reattachRegistered(
                StudioEditorSchemeDomain.SYNTAX,
                journal.token.transactionId,
                receipts,
                nativeContext,
                editor,
            )
        },
        publishAccepted = { document, target, _ ->
            withContext(nativeContext) {
                val entitlement = observeEntitlement()
                if (entitlement == LicenseEntitlement.UNKNOWN) return@withContext
                val accepted = checkNotNull(StudioTargets.current(document, target))
                publishStyles(
                    StudioSyntaxProjection.config(accepted.appearance),
                    entitlement == LicenseEntitlement.LICENSED,
                )
            }
        },
    )

private class StudioSyntaxApplyLease(
    private val delegate: StudioApplyLease,
    private val plan: AcceptancePlan.Commit,
    private val nativeContext: CoroutineContext,
    private val editor: StudioEditorSchemes,
    private val entitlement: LicenseEntitlement,
    private val observeEntitlement: () -> LicenseEntitlement,
    private val prepare: (SyntaxPresetConfig, Boolean, Boolean) -> SyntaxPreparedChanges,
) : StudioApplyLease by delegate {
    private var operations = emptyList<StudioEditorSchemeOperation>()

    override suspend fun qualifies(): Boolean =
        entitlement != LicenseEntitlement.UNKNOWN &&
            delegate.qualifies() &&
            withContext(nativeContext) { observeEntitlement() == entitlement } &&
            operations.all { it.qualifies() }

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.SYNTAX) return delegate.capture(owner)
        if (entitlement == LicenseEntitlement.UNKNOWN) return null
        return withContext(nativeContext) {
            val document = plan.document
            val accepted = checkNotNull(StudioTargets.current(document, plan.target))
            val config = StudioSyntaxProjection.config(accepted.appearance)
            val plugins = StudioPluginsEditing.settings(document.shared.plugins)
            val ignoreColors = plugins.isEnabled(StudioPluginsToggle.IGNORE_SYNTAX_COLORS)
            val changes = prepare(config, entitlement == LicenseEntitlement.LICENSED, ignoreColors).changes
            val byScheme: IdentityHashMap<EditorColorsScheme, SyntaxSchemeChange> =
                changes.associateByTo(
                    IdentityHashMap(),
                    SyntaxSchemeChange::scheme,
                )
            operations =
                StudioEditorSchemeOperation.captureRegistered(
                    StudioEditorSchemeDomain.SYNTAX,
                    document.header.transactionId,
                    nativeContext,
                    editor,
                    RegisteredSchemePreparation(
                        registered = { scheme ->
                            val change = byScheme[scheme]
                            if (change == null || scheme.schemeState == SchemeState.NON_PERSISTENT) {
                                emptyList()
                            } else {
                                EditorSchemeOverrides.Recovery.prepareSyntaxAttributes(
                                    scheme,
                                    change.attributes,
                                    change.materializedKeys,
                                )
                            }
                        },
                    ),
                )
            StudioEditorSchemeOperation.compose(operations)
        }
    }
}
