package dev.ayuislands.glow

import com.intellij.ide.PowerSaveMode
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import dev.ayuislands.accent.AccentChangeListener
import dev.ayuislands.accent.AccentChangedTopic
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.ProjectLanguageDetectionListener
import dev.ayuislands.accent.ScanOutcome
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.glow.waveform.RouteEvent
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.glow.waveform.WaveformEdge
import dev.ayuislands.glow.waveform.WaveformMovement
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.GlowSettings
import java.awt.Color
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent
import java.beans.PropertyChangeListener
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JComponent
import javax.swing.JLayeredPane
import javax.swing.SwingUtilities

/** Manages glow overlays for tool windows, editor, tabs, and focus rings. */
@Service(Service.Level.PROJECT)
class GlowOverlayManager(
    private val project: Project,
) : Disposable {
    private val log = logger<GlowOverlayManager>()
    private val overlays = mutableMapOf<String, OverlayEntry>()
    private var activeGlowId: String? = null

    @Volatile
    private var disposed = false

    internal val isDisposed: Boolean
        get() = disposed

    private val focusRingManager = FocusRingManager()
    private val updates = GlowUpdateGate({ disposed }, focusRingManager::holdCallbacks)
    private val runtime = GlowRuntimeSource { AyuIslandsSettings.getInstance().state }
    private val routeController =
        RouteController(
            project = project,
            overlays = {
                overlays.map { (id, entry) ->
                    RouteOverlay(id, entry.glassPane, entry.host, entry.layeredPane)
                }
            },
            focusedSurfaceId = { activeGlowId },
            enabledIslands = runtime::enabledIslands,
            waveform = runtime::waveform,
            onFailure = { exception -> log.warn("Chaotic waveform route render failed", exception) },
            allowGraphRefresh = { updates.admit() },
        )

    // Global focus listener
    private var focusChangeListener: PropertyChangeListener? = null

    private val activationListener =
        object : ApplicationActivationListener {
            override fun applicationActivated(ideFrame: IdeFrame) {
                syncWaveform(isActive = true)
            }

            override fun applicationDeactivated(ideFrame: IdeFrame) {
                syncWaveform(isActive = false)
            }

            private fun syncWaveform(isActive: Boolean) {
                updates.dispatch {
                    if (routeController.handle(RouteEvent.ApplicationActiveChanged(isActive))) {
                        return@dispatch
                    }
                    val glassPane = activeGlowId?.let { overlays[it]?.glassPane } ?: return@dispatch
                    if (!glassPane.isWaveform) return@dispatch

                    if (isActive) {
                        glassPane.activateWaveform(PowerSaveMode.isEnabled())
                    } else {
                        glassPane.deactivateWaveform()
                    }
                }
            }
        }

    // Continuous glow animation (Pulse/Breathe/Reactive)
    private var animator: GlowAnimator? = null

    companion object {
        private const val DEFAULT_ACCENT_HEX = "#FFCC66"
        private val hubFailureLogged = AtomicBoolean(false)

        fun getInstance(project: Project): GlowOverlayManager = project.getService(GlowOverlayManager::class.java)

        fun syncGlowForAllProjects() {
            try {
                KeystrokeHub.getInstance().invalidateLicenseGate()
            } catch (exception: RuntimeException) {
                logger<GlowOverlayManager>().warn("Failed to refresh glow keystroke license gate", exception)
            }
            for (project in ProjectManager.getInstance().openProjects) {
                try {
                    getInstance(project).updateGlow()
                } catch (exception: RuntimeException) {
                    logger<GlowOverlayManager>().warn(
                        "Failed to sync glow for project ${project.name}",
                        exception,
                    )
                }
            }
        }

        fun broadcastPowerSave(enabled: Boolean) {
            for (project in ProjectManager.getInstance().openProjects) {
                val manager =
                    try {
                        getInstance(project)
                    } catch (exception: RuntimeException) {
                        logPowerSaveFailure(project, exception)
                        continue
                    }
                manager.updates.dispatch {
                    try {
                        manager.input.onPowerSaveChanged(enabled)
                    } catch (exception: RuntimeException) {
                        logPowerSaveFailure(project, exception)
                    }
                }
            }
        }

        private fun logPowerSaveFailure(
            project: Project,
            exception: RuntimeException,
        ) = logger<GlowOverlayManager>().warn("Failed to sync Power Save glow for project ${project.name}", exception)

        fun safeDecodeColor(hex: String): Color =
            try {
                Color.decode(hex)
            } catch (_: NumberFormatException) {
                Color.decode(DEFAULT_ACCENT_HEX)
            }
    }

    internal data class OverlayEntry(
        val glassPane: GlowGlassPane,
        val host: JComponent,
        val layeredPane: JLayeredPane,
        val componentListener: ComponentAdapter? = null,
        val hierarchyBoundsListener: HierarchyBoundsAdapter? = null,
    )

    internal data class OverlayObservation(
        val mounted: List<String>,
        val hosts: Map<String, JComponent>,
    )

    private var messageBusConnected = false

    internal val paneTargets: List<GlowPaneTarget>
        get() {
            check(SwingUtilities.isEventDispatchThread()) { "Glow pane capture must run on EDT" }
            return overlays.mapNotNull { (id, entry) ->
                val target =
                    GlowPaneTarget(entry.glassPane) {
                        !disposed && overlays[id] === entry && entry.glassPane.parent === entry.layeredPane
                    }
                target.takeIf { it.isCurrent() }
            }
        }

    internal fun holdUpdates(): UpdateHold = UpdateHold()

    internal var acceptedGlowSource: () -> GlowRuntimeInput?
        get() = runtime.readAccepted
        set(value) {
            runtime.readAccepted = value
        }

    internal var acceptedFocusSource: () -> GlowFocusAppearance? = { null }

    internal inner class UpdateHold {
        private val hold = updates.hold()
        private var pausedTimers: List<GlowPlaybackTimer>? = null
        private val acceptedAttachments = linkedMapOf<String, OverlayEntry>()
        private var removedOverlay = false

        val focusCallbacks: FocusRingManager.CallbackHold get() = hold.focusCallbacks

        fun observeMembership(enabled: Set<GlowIsland>): OverlayObservation {
            check(SwingUtilities.isEventDispatchThread()) { "Glow membership must be observed on EDT" }
            check(hold.isActive) { "Glow manager hold is unavailable" }
            val mounted =
                overlays
                    .filterValues { entry ->
                        entry.glassPane.parent === entry.layeredPane
                    }.keys
                    .toList()
            // Native settlement owns the registration even when its pane has been detached.
            return OverlayObservation(mounted, availableGlowHosts(project, enabled, overlays.keys))
        }

        fun prepareAttachment(addition: GlowOverlayAddition): GlowOverlayAttachment {
            check(SwingUtilities.isEventDispatchThread()) { "Glow preparation must run on EDT" }
            check(hold.isActive) { "Glow manager hold is unavailable" }
            check(addition.id !in overlays) { "Glow target is already occupied" }
            val host = addition.host
            val root = checkNotNull(SwingUtilities.getRootPane(host)) { "Glow host has no root" }
            check(host.width > 0 && host.height > 0) { "Glow host has no bounds" }
            val layer: JLayeredPane = root.layeredPane
            val entry = prepareOverlay(addition, layer)
            return GlowOverlayAttachment(
                addition.id,
                entry,
                overlays,
                isHeld = { hold.isActive },
                layout = {
                    updateOverlayBounds(
                        entry.glassPane,
                        host,
                        layer,
                        shouldReportFallback = false,
                        refreshRoute = false,
                    )
                },
                requestRefresh = {
                    check(!updates.admit()) { "Glow hold ended before accepting its attachment" }
                    acceptedAttachments[addition.id] = entry
                },
            )
        }

        fun prepareRetirement(id: String): GlowOverlayRetirement {
            check(SwingUtilities.isEventDispatchThread()) { "Glow preparation must run on EDT" }
            check(hold.isActive) { "Glow manager hold is unavailable" }
            val entry = checkNotNull(overlays[id]) { "Glow retirement target is unavailable" }
            return GlowOverlayRetirement(
                id,
                entry,
                overlays,
                isHeld = { hold.isActive },
                isDisposed = { disposed },
                requestRefresh = {
                    check(!updates.admit()) { "Glow hold ended before settling overlay retirement" }
                    if (activeGlowId == id) {
                        animator?.let(Disposer::dispose)
                        animator = null
                        activeGlowId = null
                    }
                    removedOverlay = true
                },
            )
        }

        /** Pause the current playback only after the owning operation is ready to write. */
        fun pausePlayback() {
            check(SwingUtilities.isEventDispatchThread()) { "Glow playback must run on EDT" }
            check(hold.isActive) { "Glow playback hold is unavailable" }
            if (pausedTimers != null) return
            val captured =
                buildList {
                    addAll(routeController.capturePlaybackTimers())
                    animator?.let { owner ->
                        owner.capturePlaybackTimer { animator === owner }?.let(::add)
                    }
                    for ((id, entry) in overlays) {
                        addAll(entry.glassPane.capturePlaybackTimers { overlays[id] === entry })
                    }
                }
            pausedTimers = captured.filter(GlowPlaybackTimer::pause)
        }

        fun release(): Boolean {
            check(SwingUtilities.isEventDispatchThread()) { "Glow playback must run on EDT" }
            if (hold.isActive) pausedTimers?.forEach(GlowPlaybackTimer::resume)
            pausedTimers = null
            val refreshRequested = hold.release()
            val refreshFocus = acceptedAttachments.isNotEmpty() || removedOverlay
            if (acceptedAttachments.isNotEmpty()) {
                acceptedAttachments.forEach { (id, entry) ->
                    scheduleBoundsSettling(entry.glassPane, entry.host, entry.layeredPane) {
                        overlays[id] === entry && entry.glassPane.parent === entry.layeredPane
                    }
                }
                acceptedAttachments.clear()
            }
            if (refreshFocus) {
                removedOverlay = false
                updates.queue(::refreshActiveGlow)
            }
            return refreshRequested
        }
    }

    internal val input =
        GlowInputSink(
            keystroke = keystroke@{
                if (!updates.admit(invalidates = false)) return@keystroke
                val animation = runtime.keystrokeAnimation() ?: return@keystroke
                if (routeController.handle(RouteEvent.Keystroke(System.currentTimeMillis()))) {
                    return@keystroke
                }
                val glassPane = activeGlowId?.let { overlays[it]?.glassPane } ?: return@keystroke
                if (glassPane.isWaveform) {
                    glassPane.onWaveformKeystroke()
                } else {
                    if (animator == null && animation == GlowAnimation.REACTIVE) {
                        startAnimationIfConfigured(glassPane, animation)
                    }
                    animator?.onKeystroke()
                }
            },
            powerSaveChange = powerSave@{ enabled ->
                if (!updates.admit()) return@powerSave
                if (!routeController.handle(RouteEvent.PowerSaveChanged(enabled))) {
                    activeGlowId?.let { overlays[it]?.glassPane }?.changeWaveformPowerSave(enabled)
                }
            },
        )

    fun initialize() {
        if (!updates.admit()) return
        val accepted = runtime.readAccepted()
        if (!runtime.isLicensed(accepted)) return

        val render = runtime.render(accepted)
        if (!render.settings.enabled) {
            log.info("Glow disabled, skipping overlay initialization")
            return
        }

        val context = runtime.context(accepted)
        if (context == null) {
            log.info("No accent context detected, skipping glow initialization")
            return
        }
        if (context == AccentContext.External && !render.externalAllowed) {
            log.info("External glow disabled, skipping overlay initialization")
            return
        }

        if (messageBusConnected) {
            updates.queue {
                attachVisibleToolWindowOverlays()
                attachEditorOverlayIfNeeded()
                refreshActiveGlow()
            }
            log.info("GlowOverlayManager re-initialized for project: ${project.name}")
            return
        }
        connect()
    }

    private fun connect() {
        messageBusConnected = true

        subscribeToMessageBus()
        try {
            KeystrokeHub.getInstance().initialize()
        } catch (exception: RuntimeException) {
            if (hubFailureLogged.compareAndSet(false, true)) {
                log.warn("Glow keystroke hub initialization failed", exception)
            }
        }

        if (!disposed) {
            focusChangeListener = PropertyChangeListener { updates.queue { refreshActiveGlow() } }
            KeyboardFocusManager
                .getCurrentKeyboardFocusManager()
                .addPropertyChangeListener("permanentFocusOwner", focusChangeListener)
        }
        updates.queue {
            attachVisibleToolWindowOverlays()
            attachEditorOverlayIfNeeded()
            refreshActiveGlow()
            initializeFocusRingGlow()
        }

        log.info("GlowOverlayManager initialized for project: ${project.name}")
    }

    private fun attachVisibleToolWindowOverlays() {
        val manager = ToolWindowManager.getInstance(project)
        for (id in manager.toolWindowIdSet) {
            val toolWindow = manager.getToolWindow(id) ?: continue
            if (toolWindow.isVisible) {
                attachToolWindowOverlay(toolWindow)
            }
        }
    }

    private fun subscribeToMessageBus() {
        val connection = project.messageBus.connect(this)
        connection.subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun stateChanged(
                    toolWindowManager: ToolWindowManager,
                    changeType: ToolWindowManagerListener.ToolWindowManagerEventType,
                ) {
                    updates.queue {
                        val activeId = toolWindowManager.activeToolWindowId
                        val toolWindow = activeId?.let(toolWindowManager::getToolWindow)
                        if (toolWindow?.isVisible == true) {
                            reattachToolWindowOverlayIfNeeded(toolWindow)
                            attachToolWindowOverlay(toolWindow)
                        }
                        routeController.scheduleGraphRefresh()
                    }
                }
            },
        )

        connection.subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    updates.queue {
                        attachEditorOverlayIfNeeded()
                        routeController.scheduleGraphRefresh()
                    }
                }
            },
        )

        connection.subscribe(
            AccentChangedTopic.TOPIC,
            AccentChangeListener { project, hex, _ ->
                if (disposed) return@AccentChangeListener
                if (project === this@GlowOverlayManager.project) {
                    updates.dispatch { updateGlow(hex) }
                } else if (runtime.readAccepted()?.accent != null) {
                    updates.dispatch {
                        if (project === resolveActiveProject()) {
                            acceptedFocusSource()?.let { focusRingManager.updateFocusRingGlow(it) }
                        }
                    }
                }
            },
        )

        connection.subscribe(
            ProjectLanguageDetectionListener.TOPIC,
            ProjectLanguageDetectionListener { outcome ->
                if (outcome != ScanOutcome.Unavailable && runtime.readAccepted()?.accent != null) {
                    updates.dispatch { updateGlow() }
                }
            },
        )

        ApplicationManager
            .getApplication()
            .messageBus
            .connect(this)
            .subscribe(
                ApplicationActivationListener.TOPIC,
                activationListener,
            )
    }

    private fun refreshActiveGlow() {
        val focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().permanentFocusOwner
        val newActiveId =
            if (focusOwner == null) {
                null
            } else {
                findOverlayId(
                    focusOwner,
                    overlays.asSequence().map { (id, entry) -> id to entry.host },
                )
            }

        if (newActiveId != activeGlowId) {
            if (!routeController.isActive) {
                moveGlowFocus(from = activeGlowId, to = newActiveId)
            }
            activeGlowId = newActiveId
        }
    }

    private fun initializeFocusRingGlow() {
        val accepted = runtime.readAccepted()
        if (!runtime.isLicensed(accepted)) return
        acceptedFocusSource()?.let { focus ->
            if (focus.enabled) focusRingManager.initializeFocusRingGlow(focus.color, focus.style, focus.intensity)
            return
        }
        val render = runtime.render(accepted)
        val settings = render.settings
        if (!settings.focusRing) return

        // Pattern A — log-once gate. AccentContext.detect() returns null only when
        // no Ayu Islands accent context is active; without the diagnostic, a user reporting
        // "focus ring glow stopped working after theme tweak" hands us logs
        // with no breadcrumb of which guard fired.
        val context =
            runtime.context(accepted) ?: run {
                log.debug("AccentContext.detect() returned null in initializeFocusRingGlow, skipping focus-ring glow")
                return
            }
        if (isExternalGlowBlocked(context, render, "initializeFocusRingGlow")) return
        val accentHex = render.accentHex(context, null) { AccentResolver.resolve(project, context) }
        val accent = safeDecodeColor(accentHex)
        val focus = settings.focusAppearance(accent)

        focusRingManager.initializeFocusRingGlow(focus.color, focus.style, focus.intensity)
    }

    private fun updateOverlayBounds(
        glassPane: GlowGlassPane,
        host: JComponent,
        layeredPane: JLayeredPane,
        shouldReportFallback: Boolean = true,
        refreshRoute: Boolean = true,
    ) {
        if (!host.isShowing) return
        try {
            val point = SwingUtilities.convertPoint(host, 0, 0, layeredPane)
            val canReportFallback =
                !glassPane.isEditorOverlay || FileEditorManager.getInstance(project).selectedEditor != null
            if (glassPane.usesWaveformBounds) {
                val geometry =
                    if (glassPane.isEditorOverlay) {
                        EditorTabGeometry.editorOverlayGeometry(host, shouldReportFallback && canReportFallback)
                    } else {
                        EditorOverlayGeometry(
                            contentBounds = Rectangle(0, 0, host.width, host.height),
                            occupiedTopSpans = emptyList(),
                        )
                    }
                val contentBounds = geometry.contentBounds
                glassPane.waveformTopSpans = geometry.occupiedTopSpans
                val margin = glassPane.waveformMargin
                val overlayBounds =
                    Rectangle(
                        point.x + contentBounds.x - margin,
                        point.y + contentBounds.y - margin,
                        contentBounds.width + margin * 2,
                        contentBounds.height + margin * 2,
                    )
                glassPane.bounds = overlayBounds
                glassPane.waveformInwardEdges = clippedWaveformEdges(overlayBounds, layeredPane.visibleRect)
            } else if (glassPane.isEditorOverlay) {
                glassPane.waveformInwardEdges = emptySet()
                val bounds =
                    EditorTabGeometry
                        .editorOverlayGeometry(host, shouldReportFallback && canReportFallback)
                        .contentBounds
                glassPane.bounds = Rectangle(point.x + bounds.x, point.y + bounds.y, bounds.width, bounds.height)
            } else {
                glassPane.waveformInwardEdges = emptySet()
                glassPane.setBounds(point.x, point.y, host.width, host.height)
            }
        } catch (exception: RuntimeException) {
            log.debug("Component hierarchy changed during overlay bounds update", exception)
        }
        if (refreshRoute) routeController.scheduleGraphRefresh()
    }

    private fun scheduleBoundsSettling(
        glassPane: GlowGlassPane,
        host: JComponent,
        layeredPane: JLayeredPane,
        isCurrent: () -> Boolean = { true },
    ) {
        updates.queue {
            if (!isCurrent() || !host.isShowing) return@queue
            updateOverlayBounds(glassPane, host, layeredPane, shouldReportFallback = false)
            if (!glassPane.isEditorOverlay) return@queue

            updates.queue {
                if (isCurrent() && host.isShowing) {
                    updateOverlayBounds(glassPane, host, layeredPane, shouldReportFallback = true)
                }
            }
        }
    }

    private fun attachOverlay(
        id: String,
        host: JComponent,
        isEditorOverlay: Boolean = false,
    ) {
        if (disposed) return
        val accepted = runtime.readAccepted()
        if (!runtime.isLicensed(accepted)) return
        if (overlays.containsKey(id)) return
        if (host.width == 0 || host.height == 0) return
        val render = runtime.render(accepted)
        val settings = render.settings
        if (!settings.enabled) return

        val rootPane = SwingUtilities.getRootPane(host) ?: return
        val layeredPane = rootPane.layeredPane

        // Pattern A — log-once gate. attachOverlay fires from message-bus callbacks
        // (tool-window state change, editor selection); a silent skip when no accent
        // context is active leaves the overlay un-attached without any trace in idea.log.
        val context =
            runtime.context(accepted) ?: run {
                log.debug("AccentContext.detect() returned null in attachOverlay($id), skipping overlay attach")
                return
            }
        if (isExternalGlowBlocked(context, render, "attachOverlay($id)")) return
        val accentHex = render.accentHex(context, null) { AccentResolver.resolve(project, context) }
        val style = settings.style
        val appearance =
            GlowPaneAppearance(
                color = safeDecodeColor(accentHex),
                style = style,
                intensity = settings.intensity.getValue(style),
                width = settings.width.getValue(style),
                placement = resolveGlowPlacement(isEditorOverlay, settings),
                shape = settings.shape,
                waveform = settings.waveformConfig(),
                isVisible = true,
            )
        val entry = prepareOverlay(GlowOverlayAddition(id, host, appearance, isEditorOverlay), layeredPane)
        mountGlowOverlay(
            entry,
            layout = { updateOverlayBounds(entry.glassPane, host, layeredPane, shouldReportFallback = false) },
        )
        scheduleBoundsSettling(entry.glassPane, host, layeredPane)
        overlays[id] = entry
        routeController.scheduleGraphRefresh()
        log.info(
            "Glow overlay attached: $id (host: ${host.javaClass.simpleName}, " +
                "chain: ${ComponentHierarchyUtils.describeAncestry(host)})",
        )
    }

    private fun prepareOverlay(
        addition: GlowOverlayAddition,
        layeredPane: JLayeredPane,
    ): OverlayEntry {
        val host = addition.host
        val appearance = addition.appearance
        val glassPane =
            GlowGlassPane(
                glowColor = appearance.color,
                glowStyle = appearance.style,
                glowIntensity = appearance.intensity,
                glowWidth = appearance.width,
                isEditorOverlay = addition.isEditor,
                glowPlacement = appearance.placement,
            )
        if (addition.isEditor) {
            glassPane.topSpansProvider = {
                EditorTabGeometry.editorOverlayGeometry(host, shouldReportFallback = false).occupiedTopSpans
            }
        }
        glassPane.configureWaveform(appearance.shape, appearance.waveform)
        glassPane.isVisible = appearance.isVisible
        if (routeController.isActive) {
            glassPane.configureRouteMode(enabled = true)
        }

        val refreshBounds = {
            updates.dispatch { updateOverlayBounds(glassPane, host, layeredPane) }
        }
        val compListener =
            object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent) = refreshBounds()

                override fun componentMoved(e: ComponentEvent) = refreshBounds()

                override fun componentShown(e: ComponentEvent) = refreshBounds()
            }
        val boundsListener =
            object : HierarchyBoundsAdapter() {
                override fun ancestorMoved(e: HierarchyEvent) = refreshBounds()

                override fun ancestorResized(e: HierarchyEvent) = refreshBounds()
            }
        return OverlayEntry(glassPane, host, layeredPane, compListener, boundsListener)
    }

    private fun detachOverlayEntry(entry: OverlayEntry) {
        entry.glassPane.stopAnimation()
        entry.componentListener?.let { entry.host.removeComponentListener(it) }
        entry.hierarchyBoundsListener?.let { entry.host.removeHierarchyBoundsListener(it) }
        entry.layeredPane.remove(entry.glassPane)
        entry.layeredPane.repaint(
            entry.glassPane.x,
            entry.glassPane.y,
            entry.glassPane.width,
            entry.glassPane.height,
        )
        routeController.scheduleGraphRefresh()
    }

    private fun removeOverlay(id: String) {
        val entry = overlays.remove(id) ?: return
        detachOverlayEntry(entry)
        if (activeGlowId == id) activeGlowId = null
        log.info("Glow overlay removed: $id")
    }

    private fun reattachToolWindowOverlayIfNeeded(toolWindow: ToolWindow) {
        val id = toolWindow.id
        val existing = overlays[id] ?: return

        val rootPane = SwingUtilities.getRootPane(existing.host)
        if (rootPane == null || rootPane.layeredPane !== existing.layeredPane) {
            removeOverlay(id)
            attachToolWindowOverlay(toolWindow)
        }
    }

    private fun attachToolWindowOverlay(toolWindow: ToolWindow) {
        val id = toolWindow.id
        if (overlays.containsKey(id)) return

        if (!runtime.isIslandEnabled(id)) return

        val host = toolWindowGlowHost(toolWindow) ?: return
        attachOverlay(id, host)
    }

    private fun attachEditorOverlayIfNeeded() {
        val editorId = GlowIsland.EDITOR.id
        overlays[editorId]?.let { entry ->
            updateOverlayBounds(entry.glassPane, entry.host, entry.layeredPane)
            entry.glassPane.repaint()
            return
        }

        if (!runtime.isIslandEnabled(editorId)) return

        val host = editorGlowHost(project) ?: return
        attachOverlay(editorId, host, isEditorOverlay = true)
    }

    private fun moveGlowFocus(
        from: String?,
        to: String?,
    ) {
        if (routeController.isActive) return
        from?.let { overlays[it] }?.let { entry ->
            stopGlowAnimation(entry.glassPane, animator)
            animator = null
            entry.glassPane.startFadeOut()
        }
        to?.let { overlays[it] }?.let { entry ->
            entry.glassPane.startFadeIn()
            startAnimationIfConfigured(entry.glassPane)
            log.info("Glow activated: $to")
        }
    }

    private fun startAnimationIfConfigured(
        glassPane: GlowGlassPane,
        requested: GlowAnimation? = null,
    ) {
        animator?.let { Disposer.dispose(it) }
        animator = null
        if (glassPane.isWaveform) {
            glassPane.animationAlpha = 1.0f
            glassPane.activateWaveform(PowerSaveMode.isEnabled())
            return
        }
        glassPane.deactivateWaveform()
        val animation = requested ?: runtime.animation()
        if (animation == GlowAnimation.NONE) {
            glassPane.animationAlpha = 1.0f
            return
        }

        animator =
            GlowAnimator().also { anim ->
                Disposer.register(this, anim)
                anim.start(
                    animation,
                    isVisible = { glassPane.isShowing },
                ) { alpha ->
                    glassPane.animationAlpha = alpha
                }
            }
    }

    fun updateGlow(appliedAccent: AccentHex? = null) {
        if (!updates.admit()) return
        val accepted = runtime.readAccepted()
        if (!runtime.isLicensed(accepted)) {
            removeOverlays()
            return
        }
        val acceptedFocus = acceptedFocusSource()
        val context = runtime.context(accepted)
        if (context == null) {
            removeOverlays(acceptedFocus)
            return
        }

        val render = runtime.render(accepted)
        val settings = render.settings
        if (!settings.enabled || (context == AccentContext.External && !render.externalAllowed)) {
            removeOverlays(acceptedFocus)
            return
        }
        if (!messageBusConnected) {
            connect()
        }
        if (overlays.isEmpty()) {
            updates.queue {
                attachVisibleToolWindowOverlays()
                attachEditorOverlayIfNeeded()
                refreshActiveGlow()
            }
        }

        val accentHex = render.accentHex(context, appliedAccent) { AccentResolver.resolve(project, context) }
        val accent = safeDecodeColor(accentHex)
        val style = settings.style
        val config = settings.waveformConfig()

        updateOverlayStyles(settings, accent, config)
        repaintProjectTabs(project)

        focusRingManager.updateFocusRingGlow(acceptedFocus ?: settings.focusAppearance(accent))

        updateRouteLifecycle(settings, config)

        log.info("Glow overlays updated: style=$style, accent=$accentHex")
    }

    private fun updateRouteLifecycle(
        settings: GlowSettings,
        config: WaveformConfig,
    ) {
        if (settings.shape == GlowShape.WAVEFORM &&
            config.movement == WaveformMovement.CHAOTIC
        ) {
            attachVisibleToolWindowOverlays()
            attachEditorOverlayIfNeeded()
            if (!routeController.isActive && activeGlowId == null) {
                refreshActiveGlow()
            }
            overlays.values.forEach { entry ->
                entry.glassPane.animationAlpha = 1.0f
                entry.glassPane.configureRouteMode(enabled = true)
            }
            animator?.let { Disposer.dispose(it) }
            animator = null
            routeController.configure(config)
            routeController.handle(
                RouteEvent.ApplicationActiveChanged(ApplicationManager.getApplication().isActive),
            )
        } else {
            routeController.dispose()
            overlays.forEach { (id, entry) ->
                entry.glassPane.configureRouteMode(enabled = false)
                if (id == activeGlowId) {
                    entry.glassPane.startFadeIn()
                } else {
                    entry.glassPane.startFadeOut()
                }
            }
            activeGlowId?.let { overlays[it] }?.let { entry ->
                startAnimationIfConfigured(entry.glassPane)
            }
        }
    }

    /**
     * Settings-dialog preview: pushes placements onto live overlays without
     * touching persisted state, exactly like the theme preview in Appearance.
     * Null placements re-read the stored state — the Cancel/reset revert path.
     */
    fun previewPlacements(
        editorPlacement: GlowPlacement?,
        toolWindowPlacement: GlowPlacement?,
    ) {
        if (!updates.admit(invalidates = false)) return
        val settings = runtime.render().settings
        for ((glassPane) in overlays.values) {
            val isEditor = glassPane.isEditorOverlay
            glassPane.glowPlacement =
                (if (isEditor) editorPlacement else toolWindowPlacement)
                    ?: resolveGlowPlacement(isEditorOverlay = isEditor, settings = settings)
            glassPane.repaint()
        }
    }

    private fun updateOverlayStyles(
        settings: GlowSettings,
        accent: Color,
        config: WaveformConfig,
    ) {
        val style = settings.style
        for ((glassPane, host, layeredPane) in overlays.values) {
            glassPane.glowColor = accent
            glassPane.glowStyle = style
            glassPane.glowIntensity = settings.intensity.getValue(style)
            glassPane.glowWidth = settings.width.getValue(style)
            glassPane.glowPlacement =
                resolveGlowPlacement(isEditorOverlay = glassPane.isEditorOverlay, settings = settings)
            glassPane.configureWaveform(settings.shape, config)
            updateOverlayBounds(glassPane, host, layeredPane)
            glassPane.repaint()
        }
    }

    private fun removeOverlays(retainedFocus: GlowFocusAppearance? = null) {
        routeController.dispose()
        animator?.let { Disposer.dispose(it) }
        animator = null
        for ((_, entry) in overlays) {
            detachOverlayEntry(entry)
        }
        overlays.clear()
        activeGlowId = null
        if (retainedFocus == null) {
            focusRingManager.removeFocusListeners()
            log.info("All glow overlays removed")
        } else {
            focusRingManager.updateFocusRingGlow(retainedFocus)
        }
    }

    override fun dispose() {
        disposed = true
        if (SwingUtilities.isEventDispatchThread()) {
            routeController.dispose()
        } else {
            SwingUtilities.invokeAndWait { routeController.dispose() }
        }

        animator?.let { Disposer.dispose(it) }
        animator = null

        focusChangeListener?.let {
            KeyboardFocusManager
                .getCurrentKeyboardFocusManager()
                .removePropertyChangeListener("permanentFocusOwner", it)
        }
        focusChangeListener = null

        SwingUtilities.invokeLater {
            removeOverlays()
            focusRingManager.dispose()
        }
    }
}

private fun FocusRingManager.updateFocusRingGlow(focus: GlowFocusAppearance) =
    updateFocusRingGlow(focus.color, focus.style, focus.intensity, focus.enabled)

private fun findOverlayId(
    component: Component,
    overlayHosts: Sequence<Pair<String, JComponent>>,
): String? {
    val hosts = overlayHosts.toList()
    var current: Component? = component
    while (current != null) {
        hosts.firstOrNull { (_, host) -> current === host }?.let { (id) -> return id }
        current = current.parent
    }
    return null
}

private fun stopGlowAnimation(
    glassPane: GlowGlassPane,
    animator: GlowAnimator?,
) {
    animator?.let(Disposer::dispose)
    glassPane.deactivateWaveform()
    glassPane.animationAlpha = 1.0f
}

private fun repaintProjectTabs(project: Project) {
    EditorTabGeometry.repaintEditorTabs(project)
}

private fun clippedWaveformEdges(
    overlayBounds: Rectangle,
    visibleBounds: Rectangle,
): Set<WaveformEdge> =
    buildSet {
        // Redirect before the phosphor halo leaves the Swing root so the complete trace stays visible.
        if (overlayBounds.y < visibleBounds.y) add(WaveformEdge.TOP)
        if (overlayBounds.maxX > visibleBounds.maxX) add(WaveformEdge.RIGHT)
        if (overlayBounds.maxY > visibleBounds.maxY) add(WaveformEdge.BOTTOM)
        if (overlayBounds.x < visibleBounds.x) add(WaveformEdge.LEFT)
    }

private fun isExternalGlowBlocked(
    context: AccentContext,
    render: GlowRenderInput,
    callSite: String,
): Boolean {
    if (context != AccentContext.External || render.externalAllowed) return false
    logger<GlowOverlayManager>().debug("External glow disabled, skipping $callSite")
    return true
}

private fun resolveGlowPlacement(
    isEditorOverlay: Boolean,
    settings: GlowSettings,
): GlowPlacement =
    if (isEditorOverlay) {
        settings.editorPlacement
    } else {
        settings.toolWindowPlacement
    }
