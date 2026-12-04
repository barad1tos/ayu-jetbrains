package dev.ayuislands.gitpanel

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Splitter
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AcceptedWorkspaceWidth
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspaceWidth
import dev.ayuislands.toolwindow.AutoFitCalculator
import dev.ayuislands.toolwindow.shouldTriggerAutoFitFor
import org.jetbrains.annotations.TestOnly
import java.awt.Component
import javax.swing.JTable
import javax.swing.JTree
import javax.swing.Timer
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener

/** Per-project service that manages Git panel internal splitter proportions (auto-fit or fixed). */
@Service(Service.Level.PROJECT)
class GitPanelAutoFitManager(
    private val project: Project,
) : Disposable {
    private val debounceTimer =
        Timer(DEBOUNCE_DELAY_MS) { resizeAfterRefresh() }
            .apply { isRepeats = false }

    private val expansionListeners =
        mutableListOf<Pair<JTree, TreeExpansionListener>>()
    private val retainedWidths = mutableSetOf<Splitter>()
    private var disposed = false
    private var acceptedWidth: AcceptedWorkspaceWidth? = null

    init {
        project.messageBus.connect(this).subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun stateChanged(
                    toolWindowManager: ToolWindowManager,
                    changeType: ToolWindowManagerListener.ToolWindowManagerEventType,
                ) {
                    if (!changeType.shouldTriggerAutoFitFor(toolWindowManager, TOOL_WINDOW_ID)) return
                    scheduleFitIfWidthManaged()
                }
            },
        )
    }

    private fun scheduleFitIfWidthManaged() {
        if (!isWidthLicensed()) return
        val mode = PanelWidthMode.fromString(widthSettings().mode)
        if (mode == PanelWidthMode.DEFAULT) return
        debounceTimer.restart()
    }

    @TestOnly
    internal fun flushDebounceForTesting() {
        val hadPending = debounceTimer.isRunning
        debounceTimer.stop()
        if (hadPending) {
            resizeAfterRefresh()
        }
    }

    fun apply() {
        if (!isWidthLicensed()) {
            removeExpansionListeners()
            return
        }
        val settings = widthSettings()
        when (PanelWidthMode.fromString(settings.mode)) {
            PanelWidthMode.DEFAULT -> {
                removeExpansionListeners()
            }

            PanelWidthMode.AUTO_FIT -> {
                installExpansionListeners()
                fitSplitters(settings)
            }

            PanelWidthMode.FIXED -> {
                removeExpansionListeners()
                setFixedProportions(settings.fixed)
            }
        }
    }

    internal fun acceptWidth(
        settings: WorkspaceWidth,
        confirmedLicense: Boolean? = null,
    ) {
        if (isClosed()) return
        acceptedWidth = AcceptedWorkspaceWidth(settings, confirmedLicense ?: acceptedWidth?.confirmedLicense)
        debounceTimer.stop()
        if (PanelWidthMode.fromString(settings.mode) == PanelWidthMode.AUTO_FIT && isWidthLicensed()) {
            installExpansionListeners(onlyExisting = true)
        } else {
            removeExpansionListeners()
        }
    }

    internal fun applyLegacySettings() {
        acceptedWidth = null
        apply()
    }

    private fun resizeAfterRefresh() {
        if (acceptedWidth == null) {
            fitSplitters(widthSettings())
        } else {
            apply()
        }
    }

    private fun isWidthLicensed(): Boolean = acceptedWidth?.confirmedLicense ?: LicenseChecker.isLicensedOrGrace()

    private fun widthSettings(): WorkspaceWidth =
        acceptedWidth?.settings ?: AyuIslandsSettings.getInstance().state.let { state ->
            WorkspaceWidth(
                state.gitPanelWidthMode,
                state.gitPanelAutoFitMinWidth,
                state.gitPanelAutoFitMaxWidth,
                state.gitPanelFixedWidth,
            )
        }

    private fun fitSplitters(settings: WorkspaceWidth) {
        if (!isWidthLicensed()) return
        val logContent = findLogTabContent() ?: return
        for (splitter in widthSplitters(logContent)) {
            val proportion = fitProportion(splitter, settings.maximum, settings.minimum)
            if (proportion != null && isWidthLicensed()) splitter.proportion = proportion
        }
    }

    private fun fitProportion(
        splitter: Splitter,
        maxWidth: Int,
        minWidth: Int,
    ): Float? {
        val changesOnRight = hasLogTable(splitter)
        val measuredPane = if (changesOnRight) splitter.secondComponent else splitter.firstComponent
        val tree = AutoFitCalculator.findFirstOfType(measuredPane, JTree::class.java) as? JTree ?: return null
        val desiredWidth =
            AutoFitCalculator.calculateDesiredWidth(
                AutoFitCalculator.measureTreeMaxRowWidth(tree),
                maxWidth,
                minWidth,
            )
        val currentShare = if (changesOnRight) 1.0f - splitter.proportion else splitter.proportion
        if (AutoFitCalculator.isJitterOnly((currentShare * splitter.width).toInt(), desiredWidth)) return null
        return proportionForWidth(splitter, desiredWidth, changesOnRight)
    }

    private fun setFixedProportions(fixedWidth: Int) {
        if (!isWidthLicensed()) return
        val logContent = findLogTabContent() ?: return
        for (splitter in widthSplitters(logContent)) {
            val proportion = proportionForWidth(splitter, fixedWidth, hasLogTable(splitter))
            if (!isWidthLicensed()) return
            splitter.proportion = proportion
        }
    }

    internal fun prepareWidths(
        settings: WorkspaceWidth,
        confirmedLicense: Boolean? = null,
    ): List<GitSplitterWidth.Geometry> {
        val canPrepare = { !isClosed() && (confirmedLicense ?: isWidthLicensed()) }
        if (!canPrepare()) return emptyList()
        val mode = PanelWidthMode.fromString(settings.mode)
        if (mode == PanelWidthMode.DEFAULT) return emptyList()
        val currentRoot = { if (isClosed()) null else findLogTabContent(onlyExisting = true) }
        val root = currentRoot() ?: return emptyList()
        return widthSplitters(root).mapNotNull { splitter ->
            if (splitter.isVertical) return@mapNotNull null
            val proportion =
                if (mode == PanelWidthMode.FIXED) {
                    proportionForWidth(splitter, settings.fixed, hasLogTable(splitter))
                } else {
                    fitProportion(splitter, settings.maximum, settings.minimum) ?: return@mapNotNull null
                }
            GitSplitterWidth.prepare(splitter, proportion, canPrepare, currentRoot, retainedWidths)
        }
    }

    private fun isClosed(): Boolean = disposed || project.isDisposed

    private fun widthSplitters(root: Component): List<Splitter> =
        AutoFitCalculator
            .findAllOfType(root, Splitter::class.java)
            .filterIsInstance<Splitter>()
            .filter { it.width > 0 && it.firstComponent != null && it.secondComponent != null && it !in retainedWidths }

    private fun hasLogTable(splitter: Splitter): Boolean =
        AutoFitCalculator.findFirstOfType(splitter.firstComponent, JTable::class.java) != null

    private fun proportionForWidth(
        splitter: Splitter,
        width: Int,
        changesOnRight: Boolean,
    ): Float {
        val fraction = width.toFloat() / splitter.width.toFloat()
        return if (changesOnRight) {
            (1.0f - fraction).coerceIn(MIN_INNER_PROPORTION, MAX_INNER_PROPORTION)
        } else {
            fraction.coerceIn(MIN_OUTER_PROPORTION, MAX_OUTER_PROPORTION)
        }
    }

    private fun installExpansionListeners(onlyExisting: Boolean = false) {
        val logContent = findLogTabContent(onlyExisting) ?: return
        val trees =
            AutoFitCalculator
                .findAllOfType(logContent, JTree::class.java)
                .filterIsInstance<JTree>()

        val tracked = expansionListeners.map { it.first }.toSet()
        for (tree in trees) {
            if (tree in tracked) continue
            val listener =
                object : TreeExpansionListener {
                    override fun treeExpanded(event: TreeExpansionEvent) {
                        scheduleFitIfWidthManaged()
                    }

                    override fun treeCollapsed(event: TreeExpansionEvent) {
                        scheduleFitIfWidthManaged()
                    }
                }
            tree.addTreeExpansionListener(listener)
            expansionListeners.add(tree to listener)
        }
    }

    private fun removeExpansionListeners() {
        for ((tree, listener) in expansionListeners) {
            tree.removeTreeExpansionListener(listener)
        }
        expansionListeners.clear()
        debounceTimer.stop()
    }

    private fun findLogTabContent(onlyExisting: Boolean = false): Component? {
        val toolWindow =
            ToolWindowManager
                .getInstance(project)
                .getToolWindow(TOOL_WINDOW_ID)
                ?: return null
        val manager = if (onlyExisting) toolWindow.contentManagerIfCreated ?: return null else toolWindow.contentManager
        return manager
            .contents
            .firstOrNull { it.tabName == "Log" }
            ?.component
    }

    override fun dispose() {
        disposed = true
        removeExpansionListeners()
    }

    companion object {
        private const val TOOL_WINDOW_ID = "Version Control"
        private const val DEBOUNCE_DELAY_MS = 150
        private const val MIN_OUTER_PROPORTION = 0.05f
        private const val MAX_OUTER_PROPORTION = 0.5f
        private const val MIN_INNER_PROPORTION = 0.5f
        private const val MAX_INNER_PROPORTION = 0.95f

        fun getInstance(project: Project): GitPanelAutoFitManager =
            project.getService(
                GitPanelAutoFitManager::class.java,
            )
    }
}
