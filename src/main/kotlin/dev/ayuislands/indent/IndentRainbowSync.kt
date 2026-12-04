package dev.ayuislands.indent

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.IntegrationReceipts
import dev.ayuislands.accent.combineUiFailures
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.integration.IntegrationOutcome
import dev.ayuislands.integration.IntegrationOwnership
import dev.ayuislands.integration.captureFailure
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState

private val log = logger<IndentRainbowSync>()

object IndentRainbowSync {
    private const val SYNC_FAILED = "IR sync failed"
    private const val RESTORE_FAILED = "IR restore failed"

    private val receipts = IntegrationReceipts<IrCheckpoint>()

    /**
     * Syncs Indent Rainbow's custom palette to [accentHex] for the given [variant].
     *
     * Production callers:
     *   - [dev.ayuislands.accent.AccentApplicator.apply] — full theme apply path,
     *     fires once per accent change with the resolved hex.
     *   - [dev.ayuislands.settings.mappings.ProjectAccentSwapService.handleWindowActivated]
     *     — same-hex focus-swap fast path, pushes the per-project hex into IR's
     *     app-scoped IrConfig so the newly-focused project's indent palette matches
     *     the visible chrome without re-running the full apply.
     *
     * Both callers pass the resolved accent — the one that went through per-project /
     * per-language override resolution — so IR reflects the SAME color the rest of
     * the plugin just applied, not the global accent stored in settings (which
     * rotation mutates to a different value from what the focused project shows).
     */
    internal fun apply(
        variant: AyuVariant,
        accentHex: String,
    ): IntegrationOutcome =
        applyPalette(
            palette = IndentPalette.forAccent(accentHex, variant),
            logContext = "for ${variant.name}",
        )

    internal fun apply(
        context: AccentContext,
        accentHex: String,
    ): IntegrationOutcome =
        when (context) {
            is AccentContext.Ayu -> apply(context.ayuVariant, accentHex)
            AccentContext.External ->
                if (AyuIslandsSettings.getInstance().state.isExternalIndentRainbowAllowed()) {
                    applyPalette(
                        palette = IndentPalette.forExternalAccent(accentHex),
                        logContext = "for external theme",
                    )
                } else {
                    restoreOwnedState()
                }
        }

    private fun applyPalette(
        palette: IndentPalette,
        logContext: String,
    ): IntegrationOutcome = checkpointed(SYNC_FAILED) { applyPaletteNow(palette, logContext) }

    private fun applyPaletteNow(
        palette: IndentPalette,
        logContext: String,
    ): IntegrationOutcome {
        val state = AyuIslandsSettings.getInstance().state
        if (state.migrateIrOwnership()) {
            log.warn(
                "Indent Rainbow ownership snapshot is absent for an existing enabled integration; " +
                    "preserving the current palette until the user explicitly re-enables sync",
            )
        }
        resolveApplyGate(state)?.let { return it }

        val resolved = resolvePalette() ?: return IntegrationOutcome.Skipped
        val enumValue =
            resolved.typeValue("CUSTOM")
                ?: return schemaFailure(state, SYNC_FAILED, "CUSTOM palette enum is unavailable")

        val alpha = IndentPreset.effectiveAlpha(state.indentPresetName, state.indentCustomAlpha)
        val colorStrings =
            palette.toColorStrings(
                alpha,
                highlightErrors = state.irErrorHighlightEnabled,
            )
        val target =
            IrPalette(
                type = enumValue.name,
                palette = colorStrings.joinToString(", "),
                colorCount = colorStrings.size,
            )
        return applyResolvedPalette(
            state = state,
            resolved = resolved,
            enumValue = enumValue,
            target = target,
            logContext = logContext,
        )
    }

    private fun resolveApplyGate(state: AyuIslandsState): IntegrationOutcome? {
        if (!state.irIntegrationEnabled) {
            return restoreOwnedState()
        }
        if (!LicenseChecker.isLicensedOrGrace()) {
            return restoreOwnedState()
        }
        if (IntegrationOwnership.fromName(state.irOwnership) == IntegrationOwnership.SUSPENDED) {
            return IntegrationOutcome.Skipped
        }
        return null
    }

    private fun applyResolvedPalette(
        state: AyuIslandsState,
        resolved: ResolvedIrState,
        enumValue: Enum<*>,
        target: IrPalette,
        logContext: String,
    ): IntegrationOutcome {
        try {
            recoverPendingPalette(state, resolved)?.let { return it }
            val current = resolved.readPalette()
            val ownership = IntegrationOwnership.fromName(state.irOwnership)
            when (ownership) {
                IntegrationOwnership.UNOWNED -> Unit
                IntegrationOwnership.OWNED -> {
                    val applied = state.irAppliedPalette()
                    if (applied == null || current.palette != applied) {
                        suspendOwnership(state)
                        return IntegrationOutcome.Skipped
                    }
                }
                IntegrationOwnership.RECOVERY_PENDING ->
                    error("Indent Rainbow recovery remained pending after a successful restore")
                IntegrationOwnership.SUSPENDED -> return IntegrationOutcome.Skipped
            }

            if (ownership == IntegrationOwnership.UNOWNED) {
                state.storeIrBase(current.palette)
            }
            val writeError = resolved.writePaletteOrError(target, enumValue)
            if (writeError != null) {
                val failure = handleApplyRollback(state, resolved, current, ownership, writeError)
                return failedOutcome(SYNC_FAILED, failure)
            }

            state.storeIrApplied(target)
            state.irOwnership = IntegrationOwnership.OWNED.name
            log.info("Indent Rainbow colors synced $logContext")
            return IntegrationOutcome.Applied
        } catch (exception: RuntimeException) {
            return failedOutcome(SYNC_FAILED, exception)
        }
    }

    /**
     * Restores the exact pre-Ayu palette only while all current values still
     * match the most recent successful Ayu write.
     */
    internal fun restoreOwnedState(): IntegrationOutcome = checkpointed(RESTORE_FAILED, ::restoreOwnedStateNow)

    private fun restoreOwnedStateNow(): IntegrationOutcome {
        val state = AyuIslandsSettings.getInstance().state
        val ownership = IntegrationOwnership.fromName(state.irOwnership)
        if (ownership != IntegrationOwnership.OWNED) {
            return if (ownership == IntegrationOwnership.RECOVERY_PENDING) {
                restorePendingPalette(state)
            } else {
                IntegrationOutcome.Skipped
            }
        }
        val base = state.irBasePalette()
        val applied = state.irAppliedPalette()
        if (base == null || applied == null) {
            suspendOwnership(state)
            return IntegrationOutcome.Skipped
        }

        val resolved = resolvePalette() ?: return IntegrationOutcome.Skipped
        val baseEnum =
            resolved.typeValue(base.type)
                ?: return schemaFailure(state, RESTORE_FAILED, "palette enum ${base.type} is unavailable")

        try {
            val current = resolved.readPalette()
            if (current.palette != applied) {
                suspendOwnership(state)
                return IntegrationOutcome.Skipped
            }
            writeRestoredPalette(state, resolved, current, base, baseEnum)?.let { return it }
            clearOwnership(state)
            log.info("Indent Rainbow palette restored to its pre-Ayu values")
            return IntegrationOutcome.Restored
        } catch (exception: RuntimeException) {
            return failedOutcome(RESTORE_FAILED, exception)
        }
    }

    internal fun revert(): IntegrationOutcome = restoreOwnedState()

    internal fun prepareExplicitEnable() {
        val state = AyuIslandsSettings.getInstance().state
        state.isIrOwnershipMigrated = true
        if (IntegrationOwnership.fromName(state.irOwnership) == IntegrationOwnership.SUSPENDED) {
            clearOwnership(state)
        }
    }

    private fun checkpointed(
        operation: String,
        action: () -> IntegrationOutcome,
    ): IntegrationOutcome =
        receipts.run(
            create = {
                val state = AyuIslandsSettings.getInstance().state
                IrCheckpoint(
                    state = state,
                    isCurrent = { AyuIslandsSettings.getInstance().state === state },
                    isTarget = { resolved -> resolved.isTarget(currentPaletteAccess()?.identity) },
                    retainReceipt = receipts::retain,
                )
            },
            onFailure = { failedOutcome(operation, it) },
            action = {
                try {
                    action()
                } catch (failure: RuntimeException) {
                    failedOutcome(operation, failure)
                }
            },
        )

    private fun resolvePalette(): ResolvedIrState? =
        currentPaletteAccess()?.let { access -> ResolvedIrState(access).also { it.checkpoint = receipts.current } }

    private fun handleApplyRollback(
        state: AyuIslandsState,
        resolved: ResolvedIrState,
        current: CurrentIrPalette,
        ownership: IntegrationOwnership,
        error: Throwable,
    ): Throwable {
        val rollbackError = rollbackPalette(resolved, current)
        if (rollbackError != null) {
            return captureRecoveryPalette(state, resolved, combineUiFailures(error, rollbackError))
        }
        if (ownership == IntegrationOwnership.UNOWNED) {
            clearOwnership(state)
        }
        return error
    }

    private fun recoverPendingPalette(
        state: AyuIslandsState,
        resolved: ResolvedIrState,
    ): IntegrationOutcome? {
        if (IntegrationOwnership.fromName(state.irOwnership) != IntegrationOwnership.RECOVERY_PENDING) {
            return null
        }
        val base =
            state.irBasePalette() ?: run {
                suspendOwnership(state)
                return IntegrationOutcome.Skipped
            }
        val pending =
            state.irPendingPalette() ?: run {
                suspendOwnership(state)
                return IntegrationOutcome.Skipped
            }
        val baseEnum =
            resolved.typeValue(base.type) ?: run {
                return failedOutcome(
                    RESTORE_FAILED,
                    IllegalStateException("palette enum ${base.type} is unavailable"),
                )
            }
        var outcome: IntegrationOutcome? = null
        val failure =
            captureFailure {
                if (resolved.readPalette().palette != pending) {
                    suspendOwnership(state)
                    outcome = IntegrationOutcome.Skipped
                } else {
                    resolved.writePalette(base, baseEnum)
                    clearOwnership(state)
                }
            }
        return failure?.let { failedOutcome(RESTORE_FAILED, captureRecoveryPalette(state, resolved, it)) } ?: outcome
    }

    private fun restorePendingPalette(state: AyuIslandsState): IntegrationOutcome {
        val resolved = resolvePalette() ?: return IntegrationOutcome.Skipped
        return recoverPendingPalette(state, resolved) ?: IntegrationOutcome.Restored
    }

    private fun writeRestoredPalette(
        state: AyuIslandsState,
        resolved: ResolvedIrState,
        current: CurrentIrPalette,
        base: IrPalette,
        baseEnum: Enum<*>,
    ): IntegrationOutcome.Failed? {
        val error = resolved.writePaletteOrError(base, baseEnum) ?: return null
        val failure =
            handleApplyRollback(
                state = state,
                resolved = resolved,
                current = current,
                ownership = IntegrationOwnership.OWNED,
                error = error,
            )
        return failedOutcome(RESTORE_FAILED, failure)
    }
}

private fun rollbackPalette(
    resolved: ResolvedIrState,
    current: CurrentIrPalette,
): Throwable? = captureFailure { resolved.writePalette(current.palette, current.typeValue) }

private fun schemaFailure(
    state: AyuIslandsState,
    operation: String,
    message: String,
): IntegrationOutcome.Failed {
    suspendOwnership(state)
    return failedOutcome(operation, IllegalStateException(message))
}

private fun failedOutcome(
    operation: String,
    error: Throwable,
): IntegrationOutcome.Failed {
    if (error is RuntimeException) error.rethrowIfCancelled()
    log.warn(
        "Indent Rainbow $operation: ${error.javaClass.simpleName}: ${error.message}",
        error,
    )
    return IntegrationOutcome.Failed(operation, error)
}

private fun currentPaletteAccess(): IrPaletteAccess? =
    ApplicationManager.getApplication().getService(IrPaletteProvider::class.java)?.current()

private fun suspendOwnership(state: AyuIslandsState) {
    state.irOwnership = IntegrationOwnership.SUSPENDED.name
}

private fun clearOwnership(state: AyuIslandsState) {
    state.irOwnership = IntegrationOwnership.UNOWNED.name
    state.irBaseType = null
    state.irBasePalette = null
    state.irBaseColorCount = 0
    state.irAppliedType = null
    state.irAppliedPalette = null
    state.irAppliedColorCount = 0
}

private fun captureRecoveryPalette(
    state: AyuIslandsState,
    resolved: ResolvedIrState,
    error: Throwable,
): Throwable {
    val captureError =
        captureFailure {
            state.storeIrApplied(resolved.readPalette().palette)
            state.irOwnership = IntegrationOwnership.RECOVERY_PENDING.name
        }
    if (captureError != null) suspendOwnership(state)
    return captureError?.let { combineUiFailures(error, it) } ?: error
}

private fun ResolvedIrState.writePaletteOrError(
    palette: IrPalette,
    typeValue: Enum<*>,
): Throwable? = captureFailure { writePalette(palette, typeValue) }

private fun AyuIslandsState.migrateIrOwnership(): Boolean {
    if (isIrOwnershipMigrated) return false
    isIrOwnershipMigrated = true
    if (!irIntegrationEnabled ||
        IntegrationOwnership.fromName(irOwnership) != IntegrationOwnership.UNOWNED
    ) {
        return false
    }
    irOwnership = IntegrationOwnership.SUSPENDED.name
    return true
}
