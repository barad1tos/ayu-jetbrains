package dev.ayuislands.accent.toolbar.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import dev.ayuislands.studio.StudioService
import java.awt.datatransfer.StringSelection

/** Copies the confirmed accent of the current project or the visible popup. */
class CopyHexAction internal constructor(
    private val capturedAccent: QuickSwitcherAccentAccess?,
) : DumbAwareAction("Copy Hex", "Copy the current accent hex to the clipboard", null) {
    constructor() : this(null)

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = capturedAccent.hasQuickSwitcherContext()
    }

    override fun actionPerformed(event: AnActionEvent) {
        val hex =
            if (capturedAccent == null) {
                service<StudioService>().application.quickSwitcherAccent()?.hex
            } else {
                capturedAccent.read()?.value
            } ?: return
        (CopyPasteManager.getInstance()::setContents)(StringSelection(hex))
    }
}
