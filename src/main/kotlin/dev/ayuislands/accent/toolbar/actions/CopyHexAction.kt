package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentResolver
import java.awt.datatransfer.StringSelection

/**
 * Copy the focused project's currently-resolved accent hex to the system
 * clipboard. Reads the hex AT INVOCATION TIME (no cached field) so a
 * programmatic burst across two windows never leaks a stale prior-window hex
 * (information-disclosure mitigation locked by `CopyHexActionTest`).
 */
class CopyHexAction internal constructor(
    private val capturedAccent: QuickSwitcherAccentAccess?,
) : DumbAwareAction("Copy Hex", "Copy the current accent hex to the clipboard", null) {
    constructor() : this(null)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = capturedAccent.hasQuickSwitcherContext()
    }

    override fun actionPerformed(event: AnActionEvent) {
        val hex = (if (capturedAccent != null) capturedAccent.read()?.value else focusedAccent()) ?: return
        (CopyPasteManager.getInstance()::setContents)(StringSelection(hex))
    }

    private fun focusedAccent(): String? {
        val context = AccentContext.detectQuickSwitcher() ?: return null
        val project = AccentApplicator.resolveFocusedProject()
        return try {
            AccentResolver.resolve(project, context)
        } catch (exception: RuntimeException) {
            LOG.warn("CopyHex: resolve failed", exception)
            null
        }
    }

    private companion object {
        val LOG = logger<CopyHexAction>()
    }
}
