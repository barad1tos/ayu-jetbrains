package dev.ayuislands.projectview

import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.util.registry.RegistryValue
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspaceSettings
import dev.ayuislands.settings.WorkspaceWidth
import dev.ayuislands.toolwindow.AutoFitCalculator
import dev.ayuislands.toolwindow.DockedWidthOwner
import dev.ayuislands.toolwindow.ToolWindowAutoFitter
import dev.ayuislands.toolwindow.shouldTriggerAutoFitFor
import dev.ayuislands.ui.ComponentTreeRefreshedListener
import dev.ayuislands.ui.ComponentTreeRefreshedTopic
import java.awt.Component
import java.util.MissingResourceException
import javax.swing.JScrollPane
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.tree.TreeCellRenderer

/** Per-project service that manages Project tool window tweaks (scrollbar, root path). */
@Service(Service.Level.PROJECT)
class ProjectViewScrollbarManager private constructor(
    private val project: Project,
    // Constructor parameters, not reassigned fields: init queues the first apply() before any secondary body runs.
    private val rootPathLeaseProvider: () -> RootPathLease,
    private val registryValueProvider: () -> RegistryValue,
) : Disposable {
    constructor(project: Project) : this(project, RootPathLease::getInstance, ::showUrlRegistryValue)

    internal constructor(
        project: Project,
        rootPathLease: RootPathLease,
        registryValueProvider: () -> RegistryValue = ::showUrlRegistryValue,
    ) : this(project, { rootPathLease }, registryValueProvider)

    private var disposed = false
    private val scrollbar =
        ProjectScrollbarOwner(
            currentPane = {
                if (project.isDisposed) null else findProjectScrollPane(onlyExisting = true)
            },
            canAcquire = { !disposed && !project.isDisposed },
            replay = ::postScrollbarRefresh,
        )
    private val rootRenderer =
        ProjectRootRendererOwner(project) {
            if (disposed || project.isDisposed) null else findProjectTree(onlyExisting = true)
        }
    private var hasRegistryLease = false
    private var lastAppliedHidePath: Boolean? = null
    private var acceptedVisibility: ProjectVisibility? = null
    private val rootPathLease: RootPathLease
        get() = rootPathLeaseProvider()
    private val autoFitter =
        ToolWindowAutoFitter(
            project = project,
            toolWindowId = TOOL_WINDOW_ID,
            minWidth = AutoFitCalculator.MIN_PROJECT_AUTOFIT_WIDTH,
            canApply = { LicenseChecker.isLicensedOrGrace() },
        ).apply {
            maxWidthProvider = { AyuIslandsSettings.getInstance().state.autoFitMaxWidth }
            minWidthProvider = { AyuIslandsSettings.getInstance().state.projectPanelAutoFitMinWidth }
        }

    init {
        project.messageBus.connect(this).subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun stateChanged(
                    toolWindowManager: ToolWindowManager,
                    changeType: ToolWindowManagerListener.ToolWindowManagerEventType,
                ) {
                    if (!changeType.shouldTriggerAutoFitFor(toolWindowManager, TOOL_WINDOW_ID)) return
                    applyIfAnyProjectFeatureManaged()
                }
            },
        )

        // Initial apply: a tool window may already be open when this service is created.
        SwingUtilities.invokeLater {
            if (!project.isDisposed) apply()
        }

        // Self-heal after IJSwingUtilities.updateComponentTreeUI (startup, focus swap,
        // LAF change) — the walk resets the ScrollPane's horizontal scrollbar policy
        // and any rendering overrides we patch from apply().
        project.messageBus
            .connect(this)
            .subscribe(
                ComponentTreeRefreshedTopic.TOPIC,
                ComponentTreeRefreshedListener { apply() },
            )
    }

    private fun applyIfAnyProjectFeatureManaged() {
        val state = AyuIslandsSettings.getInstance().state
        val widthMode = autoFitter.acceptedMode() ?: PanelWidthMode.fromString(state.projectPanelWidthMode)
        val allFeaturesDisabled = !hideRootPath() && !hideHorizontalScrollbar()
        if (allFeaturesDisabled && widthMode == PanelWidthMode.DEFAULT) return
        apply()
    }

    fun apply() {
        if (disposed) return
        rootRenderer.eligible = isVisibilityLicensed()
        if (!rootRenderer.eligible) {
            val widthHandled = autoFitter.applyAcceptedWidth()
            cleanupRuntime(clearWidth = !widthHandled)
            return
        }
        applyScrollbar(hideHorizontalScrollbar())
        applyRootDisplay()
        manageAutoFit()
    }

    private fun applyScrollbar(hideHorizontal: Boolean) {
        if (scrollbar.deferRefresh()) return
        if (hideHorizontal) findProjectScrollPane()?.let(scrollbar::hideLegacy) else scrollbar.restoreLegacy()
    }

    private fun postScrollbarRefresh() {
        SwingUtilities.invokeLater {
            if (!project.isDisposed) {
                val hideHorizontal = !disposed && isVisibilityLicensed() && hideHorizontalScrollbar()
                applyScrollbar(hideHorizontal)
            }
        }
    }

    internal fun prepareScrollbar(hideHorizontal: Boolean): ProjectScrollbarOwner.Checkpoint? =
        scrollbar.prepare(hideHorizontal)

    internal fun prepareRootRenderer(
        hidePath: Boolean,
        confirmedLicense: Boolean? = null,
    ): ProjectRootRendererOwner.Checkpoint? = rootRenderer.prepare(hidePath, confirmedLicense)

    internal fun prepareDockedWidth(
        settings: WorkspaceWidth,
        confirmedLicense: Boolean? = null,
    ): DockedWidthOwner.Checkpoint? = if (disposed) null else autoFitter.prepareDockedWidth(settings, confirmedLicense)

    internal fun acceptWidth(
        settings: WorkspaceWidth,
        confirmedLicense: Boolean? = null,
    ) {
        if (!disposed && !project.isDisposed) autoFitter.acceptWidth(settings, confirmedLicense)
    }

    internal fun acceptVisibility(
        settings: WorkspaceSettings,
        confirmedLicense: Boolean?,
    ) {
        if (!disposed && !project.isDisposed) {
            acceptedVisibility =
                ProjectVisibility(settings.hideProjectRootPath, settings.hideProjectHorizontal, confirmedLicense)
            if (settings.hideProjectRootPath) rootRenderer.refreshAcceptedGuard(confirmedLicense)
        }
    }

    internal fun applyLegacySettings(widthChanged: Boolean) {
        if (widthChanged) autoFitter.clearAcceptedWidth()
        acceptedVisibility = null
        apply()
    }

    private fun isVisibilityLicensed(): Boolean =
        acceptedVisibility?.confirmedLicense ?: LicenseChecker.isLicensedOrGrace()

    private fun hideRootPath(): Boolean =
        acceptedVisibility?.hidePath ?: AyuIslandsSettings.getInstance().state.hideProjectRootPath

    private fun hideHorizontalScrollbar(): Boolean =
        acceptedVisibility?.hideHorizontal ?: AyuIslandsSettings.getInstance().state.hideProjectViewHScrollbar

    private fun manageAutoFit() {
        if (autoFitter.applyAcceptedWidth()) return
        val state = AyuIslandsSettings.getInstance().state
        when (PanelWidthMode.fromString(state.projectPanelWidthMode)) {
            PanelWidthMode.DEFAULT -> autoFitter.removeExpansionListener()
            PanelWidthMode.AUTO_FIT -> {
                autoFitter.installExpansionListener()
                autoFitter.applyAutoFitWidth(state.autoFitMaxWidth)
            }
            PanelWidthMode.FIXED -> {
                autoFitter.removeExpansionListener()
                autoFitter.applyFixedWidth(state.projectPanelFixedWidth)
            }
        }
    }

    private fun applyRootDisplay() {
        if (rootRenderer.isRetained) return
        val hidePath = hideRootPath()
        if (hidePath == lastAppliedHidePath) return
        lastAppliedHidePath = hidePath

        // ProjectViewImpl.isShowURL() reads directly from this Registry key.
        // Only resetToDefault when WE changed it — don't override the user's choice.
        val registryKey =
            try {
                registryValueProvider()
            } catch (_: MissingResourceException) {
                LOG.warn(
                    "Registry key '$SHOW_URL_KEY' not " +
                        "found — the IDE may have removed it",
                )
                return
            }
        if (hidePath) {
            if (!hasRegistryLease) {
                rootPathLease.acquire(project, registryKey)
                hasRegistryLease = true
            }
        } else if (hasRegistryLease) {
            rootPathLease.release(project, registryKey)
            hasRegistryLease = false
        }

        val tree = findProjectTree() ?: return
        val visibility = acceptedVisibility
        rootRenderer.apply(
            tree,
            hidePath,
            accepted = visibility != null,
            confirmedLicense = visibility?.confirmedLicense,
        )

        // Force full tree rebuild to pick up Registry change
        ProjectView.getInstance(project).currentProjectViewPane?.updateFromRoot(true)
    }

    private fun findProjectScrollPane(onlyExisting: Boolean = false): JScrollPane? {
        val content = findProjectContent(onlyExisting) ?: return null
        return AutoFitCalculator.findFirstOfType(
            content,
            JScrollPane::class.java,
        ) as? JScrollPane
    }

    private fun findProjectTree(onlyExisting: Boolean = false): JTree? {
        val content = findProjectContent(onlyExisting) ?: return null
        return AutoFitCalculator.findFirstOfType(
            content,
            JTree::class.java,
        ) as? JTree
    }

    private fun findProjectContent(onlyExisting: Boolean = false): Component? {
        val toolWindow =
            ToolWindowManager
                .getInstance(project)
                .getToolWindow(TOOL_WINDOW_ID)
                ?: return null
        val content = if (onlyExisting) toolWindow.contentManagerIfCreated else toolWindow.contentManager
        return content?.contents?.firstOrNull()?.component
    }

    override fun dispose() {
        try {
            try {
                scrollbar.close()
            } finally {
                rootRenderer.close()
            }
        } finally {
            disposed = true
            cleanupRuntime()
        }
    }

    private fun cleanupRuntime(clearWidth: Boolean = true) {
        rootRenderer.eligible = false
        rootRenderer.stopGuard()
        if (clearWidth) autoFitter.removeExpansionListener()
        applyScrollbar(hideHorizontal = false)
        try {
            rootPathLease.release(project, registryValueProvider())
            hasRegistryLease = false
        } catch (_: MissingResourceException) {
            LOG.warn(
                "Registry key '$SHOW_URL_KEY' not " +
                    "found during dispose",
            )
        }
        rootRenderer.clear(findProjectTree())
        lastAppliedHidePath = null
    }

    private data class ProjectVisibility(
        val hidePath: Boolean,
        val hideHorizontal: Boolean,
        val confirmedLicense: Boolean?,
    )

    companion object {
        private val LOG = logger<ProjectViewScrollbarManager>()
        private const val TOOL_WINDOW_ID = "Project"
        internal const val SHOW_URL_KEY = "project.tree.structure.show.url"

        private fun showUrlRegistryValue(): RegistryValue = Registry.get(SHOW_URL_KEY)

        internal fun restoreRootPath(plan: RootPathRecoveryPlan): Boolean =
            RootPathLease.getInstance().restoreAfterRestart(showUrlRegistryValue(), plan)

        internal fun prepareRootPath(
            managers: List<ProjectViewScrollbarManager>,
            hidePath: Boolean,
        ): RootPathLease.Checkpoint? {
            val live = managers.filterNot { it.disposed || it.project.isDisposed }
            val manager = live.firstOrNull() ?: return null
            val projects = live.map { it.project }.toSet()
            return manager.rootPathLease.prepare(projects, hidePath, manager.registryValueProvider())
        }

        fun getInstance(project: Project): ProjectViewScrollbarManager =
            project.getService(
                ProjectViewScrollbarManager::class.java,
            )
    }
}

/**
 * Filters root node path fragments using the owning service's visibility and entitlement.
 */
internal class RootFilteringRenderer(
    val delegate: TreeCellRenderer,
    private val project: Project,
    private val hidePath: () -> Boolean = { AyuIslandsSettings.getInstance().state.hideProjectRootPath },
    private val canApply: () -> Boolean = { LicenseChecker.isLicensedOrGrace() },
) : TreeCellRenderer {
    override fun getTreeCellRendererComponent(
        tree: JTree,
        value: Any?,
        selected: Boolean,
        expanded: Boolean,
        leaf: Boolean,
        row: Int,
        hasFocus: Boolean,
    ): Component {
        val component =
            delegate.getTreeCellRendererComponent(
                tree,
                value,
                selected,
                expanded,
                leaf,
                row,
                hasFocus,
            )
        if (row == 0 && component is SimpleColoredComponent && shouldFilterPath()) {
            filterRootFragments(component)
        }
        return component
    }

    private fun shouldFilterPath(): Boolean = canApply() && hidePath()

    private fun filterRootFragments(component: SimpleColoredComponent) {
        val basePath = project.basePath
        val tildeBasePath =
            basePath?.replace(System.getProperty("user.home"), "~")
        val context =
            RootNodeContext(
                projectName = project.name,
                basePath = basePath,
                tildeBasePath = tildeBasePath,
            )
        val kept =
            mutableListOf<Pair<String, SimpleTextAttributes>>()
        val iter = component.iterator()
        while (iter.hasNext()) {
            iter.next()
            val text = iter.fragment
            val trimmed = text.trim()
            if (!RootFragmentFilter.isPathFragment(trimmed, context)) {
                kept.add(text to iter.textAttributes)
            }
        }

        val savedIcon = component.icon
        component.clear()
        component.icon = savedIcon
        for ((text, attrs) in kept) {
            component.append(text, attrs)
        }
    }
}
