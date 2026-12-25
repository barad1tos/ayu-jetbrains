package dev.ayuislands.commitpanel

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState.Companion.DEFAULT_AUTO_FIT_MAX_WIDTH
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspaceWidth
import dev.ayuislands.toolwindow.AutoFitCalculator
import dev.ayuislands.toolwindow.DockedWidthOwner
import dev.ayuislands.toolwindow.ToolWindowAutoFitter
import dev.ayuislands.toolwindow.shouldTriggerAutoFitFor

/** Per-project service that auto-fits the Commit tool window width to its tree content. */
@Service(Service.Level.PROJECT)
class CommitPanelAutoFitManager(
    private val project: Project,
) : Disposable {
    private val autoFitter =
        ToolWindowAutoFitter(
            project = project,
            toolWindowId = TOOL_WINDOW_ID,
            minWidth = AutoFitCalculator.MIN_COMMIT_AUTOFIT_WIDTH,
            canApply = { LicenseChecker.isLicensedOrGrace() },
        ).apply {
            maxWidthProvider =
                { AyuIslandsSettings.getInstance().state?.autoFitCommitMaxWidth ?: DEFAULT_AUTO_FIT_MAX_WIDTH }
            minWidthProvider = {
                AyuIslandsSettings.getInstance().state?.commitPanelAutoFitMinWidth
                    ?: AutoFitCalculator.MIN_COMMIT_AUTOFIT_WIDTH
            }
        }
    private val pathRenderer = CommitPathRendererOwner(autoFitter::findTree, autoFitter::acceptedMode)

    init {
        project.messageBus.connect(this).subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun stateChanged(
                    toolWindowManager: ToolWindowManager,
                    changeType: ToolWindowManagerListener.ToolWindowManagerEventType,
                ) {
                    if (!changeType.shouldTriggerAutoFitFor(toolWindowManager, TOOL_WINDOW_ID)) return
                    applyIfWidthManaged()
                }
            },
        )
    }

    private fun applyIfWidthManaged() {
        if (autoFitter.applyAcceptedWidth()) return
        val mode =
            PanelWidthMode.fromString(
                AyuIslandsSettings.getInstance().state?.commitPanelWidthMode,
            )
        if (mode == PanelWidthMode.DEFAULT) return
        apply()
    }

    fun apply() {
        if (!autoFitter.isWidthLicensed()) {
            pathRenderer.applyLegacy(PanelWidthMode.DEFAULT, licensed = false)
            autoFitter.removeExpansionListener()
            return
        }
        if (autoFitter.applyAcceptedWidth()) return
        val state = AyuIslandsSettings.getInstance().state ?: return
        val mode = PanelWidthMode.fromString(state.commitPanelWidthMode)
        pathRenderer.applyLegacy(mode, licensed = true)
        autoFitter.applyWidthMode(
            mode,
            state.autoFitCommitMaxWidth,
            state.commitPanelFixedWidth,
        )
    }

    override fun dispose() {
        try {
            pathRenderer.close()
        } finally {
            autoFitter.removeExpansionListener()
        }
    }

    internal fun prepareDockedWidth(
        settings: WorkspaceWidth,
        renderer: CommitPathRendererOwner.Checkpoint?,
        confirmedLicense: Boolean? = null,
    ): DockedWidthOwner.Checkpoint? =
        autoFitter.prepareDockedWidth(settings, confirmedLicense) { tree ->
            val planned = renderer?.planned as? CommitPathShorteningRenderer
            if (planned != null && renderer.tree === tree) {
                AutoFitCalculator.measureTreeMaxRowWidth(tree, planned.forMeasurement())
            } else {
                AutoFitCalculator.measureTreeMaxRowWidth(tree)
            }
        }

    internal fun preparePathRenderer(presentation: CommitPathPresentation): CommitPathRendererOwner.Checkpoint? =
        pathRenderer.prepare(presentation)

    internal fun acceptWidth(
        settings: WorkspaceWidth,
        confirmedLicense: Boolean? = null,
    ) = autoFitter.acceptWidth(settings, confirmedLicense)

    internal fun applyLegacySettings(widthChanged: Boolean) {
        if (widthChanged) autoFitter.clearAcceptedWidth()
        val acceptedMode = autoFitter.acceptedMode()
        if (acceptedMode != null && autoFitter.isWidthLicensed()) {
            pathRenderer.applyLegacy(acceptedMode, licensed = true)
        }
        apply()
    }

    companion object {
        private const val TOOL_WINDOW_ID = "Commit"

        fun getInstance(project: Project): CommitPanelAutoFitManager =
            project.getService(
                CommitPanelAutoFitManager::class.java,
            )
    }
}
