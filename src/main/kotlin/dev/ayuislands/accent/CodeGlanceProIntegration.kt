package dev.ayuislands.accent

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import dev.ayuislands.integration.IntegrationOutcome
import dev.ayuislands.integration.IntegrationOwnership
import dev.ayuislands.integration.captureFailure
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState

private val log = logger<CodeGlanceProIntegration>()

/** Owns and restores the viewport changes applied by Ayu. */
internal object CodeGlanceProIntegration {
    private const val CGP_RESOLUTION_FAILED = "viewport access failed"
    private const val CGP_SYNC_FAILED = "sync failed"
    private const val CGP_RESTORE_FAILED = "restore failed"

    /**
     * CodeGlance Pro viewport defaults extracted via javap from
     * `com.nasller.codeglance.config.CodeGlanceConfig.<init>` in `CodeGlancePro-2.0.2.jar`.
     *
     * Re-verification command (run on any dev machine with CGP installed; the bash
     * backslash continuations keep the shell command runnable when copy-pasted):
     * ```
     * CGP_PLUGIN_DIR=~/Library/Application\ Support/JetBrains/IntelliJIdea2025.3/plugins
     * CGP_JAR="$CGP_PLUGIN_DIR/CodeGlancePro/lib/CodeGlancePro-2.0.2.jar"
     * unzip -p "$CGP_JAR" com/nasller/codeglance/config/CodeGlanceConfig.class \
     *   > /tmp/CodeGlanceConfig.class && \
     *   javap -c -p /tmp/CodeGlanceConfig.class \
     *     | grep -A 2 -E "ldc.*(00FF00|A0A0A0)|iconst_0"
     * ```
     *
     * No `#` prefix — CGP stores hex as plain uppercase 6-char strings.
     * `setViewportColor("")` is NOT a reset sentinel — the setter stores the empty
     * string as-is. When bumping CGP version, re-run the javap command and update
     * these constants ONLY if upstream changed them.
     *
     * Owned by this object — the constants are exclusively read here. The compiled
     * values are locked in `AccentApplicatorCodeGlanceProDefaultsDocTest` (test
     * source set); the javap recipe above stays the re-verification path when
     * bumping CGP.
     */
    internal const val CGP_DEFAULT_VIEWPORT_COLOR = "00FF00"
    internal const val CGP_DEFAULT_VIEWPORT_BORDER_COLOR = "A0A0A0"
    internal const val CGP_DEFAULT_VIEWPORT_BORDER_THICKNESS = 0

    private val receipts = IntegrationReceipts<CgpCheckpoint>()

    /**
     * Push [accentHex] into CGP's app-scoped `CodeGlanceConfigService` cache so
     * the minimap viewport repaints with the active Ayu accent. Called from
     * [AccentApplicator.apply] (full theme apply path) and from
     * [AccentApplicator.syncCodeGlanceProViewportForSwap] (per-project focus
     * swap, same-hex fast path).
     */
    fun syncCodeGlanceProViewport(accentHex: String): IntegrationOutcome = syncCodeGlanceProViewport(accentHex, null)

    fun syncCodeGlanceProViewport(
        accentHex: String,
        context: AccentContext?,
    ): IntegrationOutcome = checkpointed(CGP_SYNC_FAILED) { syncViewportNow(accentHex, context) }

    private fun syncViewportNow(
        accentHex: String,
        context: AccentContext?,
    ): IntegrationOutcome {
        val state = AyuIslandsSettings.getInstance().state
        if (state.migrateCgpOwnership()) {
            log.warn(
                "CodeGlance Pro ownership snapshot is absent for an existing enabled integration; " +
                    "preserving the current viewport until the user explicitly re-enables sync",
            )
        }
        resolveSyncGate(state, context)?.let { return it }

        return withViewport { access -> syncResolvedViewport(state, access, accentHex.removePrefix("#")) }
    }

    private fun resolveSyncGate(
        state: AyuIslandsState,
        context: AccentContext?,
    ): IntegrationOutcome? {
        if (!state.cgpIntegrationEnabled) {
            return restoreOwnedState()
        }
        if (context == AccentContext.External && !state.isExternalCodeGlanceProAllowed()) {
            return restoreOwnedState()
        }
        if (!LicenseChecker.isLicensedOrGrace()) {
            return restoreOwnedState()
        }
        if (IntegrationOwnership.fromName(state.cgpOwnership) == IntegrationOwnership.SUSPENDED) {
            return IntegrationOutcome.Skipped
        }
        return null
    }

    private fun syncResolvedViewport(
        state: AyuIslandsState,
        access: CgpAccess,
        color: String,
    ): IntegrationOutcome {
        try {
            recoverPendingViewport(state, access)?.let { return it }
            val current = access.readViewport()
            val ownership = IntegrationOwnership.fromName(state.cgpOwnership)
            when (ownership) {
                IntegrationOwnership.UNOWNED -> Unit
                IntegrationOwnership.OWNED -> {
                    val applied = state.cgpAppliedViewport()
                    if (applied == null || current != applied) {
                        suspendOwnership(state)
                        return IntegrationOutcome.Skipped
                    }
                }
                IntegrationOwnership.RECOVERY_PENDING ->
                    error("CodeGlance Pro recovery remained pending after a successful restore")
                IntegrationOwnership.SUSPENDED -> return IntegrationOutcome.Skipped
            }

            val target = CgpViewport.fromAccent(color)
            if (ownership == IntegrationOwnership.UNOWNED) {
                state.storeCgpBase(current)
            }
            val writeError = access.writeViewportOrError(target)
            if (writeError != null) {
                val failure = handleSyncRollback(state, access, current, ownership, writeError)
                return failedOutcome(CGP_SYNC_FAILED, failure)
            }

            state.storeCgpApplied(target)
            state.cgpOwnership = IntegrationOwnership.OWNED.name
            log.info("CodeGlance Pro viewport color synced to $color")
            return IntegrationOutcome.Applied
        } catch (exception: RuntimeException) {
            return failedOutcome(CGP_SYNC_FAILED, exception)
        }
    }

    /**
     * Restores the exact pre-Ayu viewport only while all current values still
     * match the last successful Ayu write.
     */
    fun restoreOwnedState(): IntegrationOutcome = checkpointed(CGP_RESTORE_FAILED, ::restoreOwnedStateNow)

    private fun restoreOwnedStateNow(): IntegrationOutcome {
        val state = AyuIslandsSettings.getInstance().state
        val ownership = IntegrationOwnership.fromName(state.cgpOwnership)
        if (ownership == IntegrationOwnership.RECOVERY_PENDING) {
            return restorePendingViewport(state)
        }
        if (ownership != IntegrationOwnership.OWNED) {
            return IntegrationOutcome.Skipped
        }
        val base = state.cgpBaseViewport()
        val applied = state.cgpAppliedViewport()
        if (base == null || applied == null) {
            suspendOwnership(state)
            return IntegrationOutcome.Skipped
        }

        restoreWithHook(state, base)?.let { return it }

        return withViewport { access -> restoreViewport(state, access, base, applied) }
    }

    private fun restoreViewport(
        state: AyuIslandsState,
        access: CgpAccess,
        base: CgpViewport,
        applied: CgpViewport,
    ): IntegrationOutcome {
        return try {
            val current = access.readViewport()
            if (current != applied) {
                suspendOwnership(state)
                return IntegrationOutcome.Skipped
            }
            access
                .restoreViewport(current, base)
                ?.let { return handleRestoreFailure(state, access, it) }
            clearOwnership(state)
            log.info("CodeGlance Pro viewport restored to its pre-Ayu values")
            IntegrationOutcome.Restored
        } catch (exception: RuntimeException) {
            failedOutcome(CGP_RESTORE_FAILED, exception)
        }
    }

    private fun handleRestoreFailure(
        state: AyuIslandsState,
        access: CgpAccess,
        failure: ViewportWriteFailure,
    ): IntegrationOutcome.Failed {
        val error =
            if (failure.isRolledBack) failure.error else captureRecoveryViewport(state, access, failure.error)
        return failedOutcome(CGP_RESTORE_FAILED, error)
    }

    fun revertCodeGlanceProViewport(): IntegrationOutcome = restoreOwnedState()

    fun prepareExplicitEnable() {
        val state = AyuIslandsSettings.getInstance().state
        state.isCgpOwnershipMigrated = true
        if (IntegrationOwnership.fromName(state.cgpOwnership) == IntegrationOwnership.SUSPENDED) {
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
                CgpCheckpoint(
                    state = state,
                    isCurrent = { AyuIslandsSettings.getInstance().state === state },
                    isTarget = { access -> access.isTarget(currentCodeGlanceViewport()) },
                    retainReceipt = receipts::retain,
                )
            },
            onFailure = { failedOutcome(operation, it) },
            action = action,
        )

    private fun withViewport(action: (CgpAccess) -> IntegrationOutcome): IntegrationOutcome {
        val native =
            try {
                currentCodeGlanceViewport()
            } catch (failure: RuntimeException) {
                return failedOutcome(CGP_RESOLUTION_FAILED, failure)
            } ?: return IntegrationOutcome.Skipped
        val access = CgpAccess(native).also { it.checkpoint = receipts.current }
        return action(access)
    }

    private fun handleSyncRollback(
        state: AyuIslandsState,
        access: CgpAccess,
        current: CgpViewport,
        ownership: IntegrationOwnership,
        error: Throwable,
    ): Throwable {
        val rollbackError = access.rollbackViewport(current)
        if (rollbackError != null) {
            return captureRecoveryViewport(state, access, combineUiFailures(error, rollbackError))
        }
        if (ownership == IntegrationOwnership.UNOWNED) {
            clearOwnership(state)
        }
        return error
    }

    private fun recoverPendingViewport(
        state: AyuIslandsState,
        access: CgpAccess,
    ): IntegrationOutcome? {
        if (IntegrationOwnership.fromName(state.cgpOwnership) != IntegrationOwnership.RECOVERY_PENDING) {
            return null
        }
        val base =
            state.cgpBaseViewport() ?: run {
                suspendOwnership(state)
                return IntegrationOutcome.Skipped
            }
        val pending =
            state.cgpAppliedViewport() ?: run {
                suspendOwnership(state)
                return IntegrationOutcome.Skipped
            }
        var outcome: IntegrationOutcome? = null
        val failure =
            captureFailure {
                if (access.readViewport() != pending) {
                    suspendOwnership(state)
                    outcome = IntegrationOutcome.Skipped
                } else {
                    access.writeViewport(base)
                    clearOwnership(state)
                }
            }
        return failure?.let { failedOutcome(CGP_RESTORE_FAILED, captureRecoveryViewport(state, access, it)) } ?: outcome
    }

    private fun restorePendingViewport(state: AyuIslandsState): IntegrationOutcome {
        if (state.cgpBaseViewport() == null) {
            suspendOwnership(state)
            return IntegrationOutcome.Skipped
        }

        return withViewport { access -> recoverPendingViewport(state, access) ?: IntegrationOutcome.Restored }
    }

    private fun restoreWithHook(
        state: AyuIslandsState,
        base: CgpViewport,
    ): IntegrationOutcome? {
        val hook = AccentApplicator.codeGlanceProRevertHook.get() ?: return null
        return try {
            hook.invoke(base.color, base.border, base.thickness)
            clearOwnership(state)
            IntegrationOutcome.Restored
        } catch (exception: RuntimeException) {
            failedOutcome(CGP_RESTORE_FAILED, exception)
        }
    }
}

internal fun currentCodeGlanceViewport(): CgpViewportAccess? =
    ApplicationManager.getApplication()?.getService(CgpViewportProvider::class.java)?.current()

private fun failedOutcome(
    operation: String,
    error: Throwable,
): IntegrationOutcome.Failed {
    if (error is RuntimeException) error.rethrowIfCancelled()
    log.warn(
        "CodeGlance Pro $operation: ${error.javaClass.simpleName}: ${error.message}",
        error,
    )
    return IntegrationOutcome.Failed(operation, error)
}

private fun captureRecoveryViewport(
    state: AyuIslandsState,
    access: CgpAccess,
    error: Throwable,
): Throwable {
    val captureError =
        captureFailure {
            state.storeCgpApplied(access.readViewport())
            state.cgpOwnership = IntegrationOwnership.RECOVERY_PENDING.name
        }
    if (captureError != null) suspendOwnership(state)
    return captureError?.let { combineUiFailures(error, it) } ?: error
}

private fun suspendOwnership(state: AyuIslandsState) {
    state.cgpOwnership = IntegrationOwnership.SUSPENDED.name
}

private fun clearOwnership(state: AyuIslandsState) {
    state.cgpOwnership = IntegrationOwnership.UNOWNED.name
    state.cgpBaseColor = null
    state.cgpBaseBorder = null
    state.cgpBaseThickness = 0
    state.cgpAppliedColor = null
    state.cgpAppliedBorder = null
    state.cgpAppliedThickness = 0
}

private fun AyuIslandsState.storeCgpBase(viewport: CgpViewport) {
    cgpBaseColor = viewport.color
    cgpBaseBorder = viewport.border
    cgpBaseThickness = viewport.thickness
}

private fun AyuIslandsState.storeCgpApplied(viewport: CgpViewport) {
    cgpAppliedColor = viewport.color
    cgpAppliedBorder = viewport.border
    cgpAppliedThickness = viewport.thickness
}

internal fun AyuIslandsState.cgpBaseViewport(): CgpViewport? =
    CgpViewport(
        color = cgpBaseColor ?: return null,
        border = cgpBaseBorder ?: return null,
        thickness = cgpBaseThickness,
    )

private fun AyuIslandsState.cgpAppliedViewport(): CgpViewport? =
    CgpViewport(
        color = cgpAppliedColor ?: return null,
        border = cgpAppliedBorder ?: return null,
        thickness = cgpAppliedThickness,
    )

private fun AyuIslandsState.migrateCgpOwnership(): Boolean {
    if (isCgpOwnershipMigrated) return false
    isCgpOwnershipMigrated = true
    if (!cgpIntegrationEnabled ||
        IntegrationOwnership.fromName(cgpOwnership) != IntegrationOwnership.UNOWNED
    ) {
        return false
    }
    cgpOwnership = IntegrationOwnership.SUSPENDED.name
    return true
}

internal data class CgpViewport(
    val color: String,
    val border: String,
    val thickness: Int,
) {
    companion object {
        private const val AYU_BORDER_THICKNESS = 1

        fun fromAccent(color: String): CgpViewport = CgpViewport(color, color, AYU_BORDER_THICKNESS)
    }
}

internal data class ViewportWriteFailure(
    val error: Throwable,
    val isRolledBack: Boolean,
)

internal fun interface CgpViewportProvider {
    fun current(): CgpViewportAccess?
}

internal interface CgpViewportAccess {
    val service: Any
    val config: Any

    fun readViewport(): CgpViewport

    fun writePart(
        part: CgpPart,
        target: CgpViewport,
    )
}

internal class CgpAccess(
    private val native: CgpViewportAccess,
) {
    var checkpoint: CgpCheckpoint? = null

    fun readViewport(): CgpViewport = native.readViewport()

    fun writeViewport(viewport: CgpViewport) {
        val receipt = checkpoint
        for (part in CgpPart.entries) {
            if (receipt == null) writePart(part, viewport) else receipt.write(this, part, viewport)
        }
    }

    fun isTarget(current: CgpViewportAccess?): Boolean =
        current != null && native.service === current.service && native.config === current.config

    fun writePart(
        part: CgpPart,
        target: CgpViewport,
    ) = native.writePart(part, target)

    fun writeViewportOrError(viewport: CgpViewport): Throwable? = captureFailure { writeViewport(viewport) }

    fun restoreViewport(
        current: CgpViewport,
        base: CgpViewport,
    ): ViewportWriteFailure? {
        val failure = writeViewportOrError(base) ?: return null
        val rollbackError = rollbackViewport(current)
        return ViewportWriteFailure(
            error = rollbackError?.let { combineUiFailures(failure, it) } ?: failure,
            isRolledBack = rollbackError == null,
        )
    }

    fun rollbackViewport(current: CgpViewport): Throwable? = captureFailure { writeViewport(current) }
}

internal enum class CgpPart { COLOR, BORDER, THICKNESS }
