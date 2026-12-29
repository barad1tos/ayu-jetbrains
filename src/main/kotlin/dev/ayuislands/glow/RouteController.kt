package dev.ayuislands.glow

import com.intellij.ide.PowerSaveMode
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.util.ui.JBUI
import dev.ayuislands.glow.waveform.CrossWindowBridge
import dev.ayuislands.glow.waveform.RouteClock
import dev.ayuislands.glow.waveform.RouteConnector
import dev.ayuislands.glow.waveform.RouteConnectorId
import dev.ayuislands.glow.waveform.RouteCoordinator
import dev.ayuislands.glow.waveform.RouteEvent
import dev.ayuislands.glow.waveform.RouteFrame
import dev.ayuislands.glow.waveform.RouteGraph
import dev.ayuislands.glow.waveform.RouteGraphBuilder
import dev.ayuislands.glow.waveform.RouteLayerStyle
import dev.ayuislands.glow.waveform.RoutePaintTarget
import dev.ayuislands.glow.waveform.RoutePoint
import dev.ayuislands.glow.waveform.RouteRootId
import dev.ayuislands.glow.waveform.RouteSlice
import dev.ayuislands.glow.waveform.RouteSurface
import dev.ayuislands.glow.waveform.RouteUpdate
import dev.ayuislands.glow.waveform.RouteWindowKind
import dev.ayuislands.glow.waveform.TimerDirective
import dev.ayuislands.glow.waveform.WaveformBaseline
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.glow.waveform.WaveformMovement
import dev.ayuislands.glow.waveform.WaveformRouteLayer
import dev.ayuislands.glow.waveform.WaveformSample
import dev.ayuislands.glow.waveform.WindowBridgeCapability
import dev.ayuislands.glow.waveform.forPlayback
import dev.ayuislands.settings.AyuIslandsState
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window
import java.util.IdentityHashMap
import javax.swing.JComponent
import javax.swing.JLayeredPane
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.UIManager

private data class RouteRoot(
    val layeredPane: JLayeredPane,
    val window: Window,
    val screenOrigin: Point,
)

private data class BridgeTarget(
    val connector: RouteConnector,
    val owner: Window,
)

internal data class RouteOverlay(
    val id: String,
    val pane: GlowGlassPane,
    val host: JComponent,
    val layeredPane: JLayeredPane,
)

internal class RouteController(
    private val project: Project,
    private val overlays: () -> List<RouteOverlay>,
    private val focusedSurfaceId: () -> String?,
    private val enabledIslands: () -> (String) -> Boolean,
    private val waveform: () -> WaveformConfig,
    private val onFailure: (RuntimeException) -> Unit,
    private val allowGraphRefresh: () -> Boolean = { true },
) {
    private val routeClock = RouteClock()
    private var coordinator: RouteCoordinator? = null
    private var timer: Timer? = null
    private var layoutTimer: Timer? = null
    private val bridges = mutableMapOf<RouteConnector, CrossWindowBridge>()
    private val layers = mutableMapOf<RouteRootId, WaveformRouteLayer>()
    private val rootIds = IdentityHashMap<JLayeredPane, RouteRootId>()
    private val roots = mutableMapOf<RouteRootId, RouteRoot>()
    private val bridgeTargets = mutableMapOf<RouteConnectorId, MutableList<BridgeTarget>>()
    private var currentBridgeTargets = emptyMap<RouteConnectorId, List<BridgeTarget>>()
    private var routeOverlays = emptyList<RouteOverlay>()
    private val failedConnectorIds = mutableSetOf<RouteConnectorId>()
    private var nextRootId = 1
    private var graph: RouteGraph? = null
    private var lastFrame: RouteFrame? = null
    private var isFailureLogged = false
    private var bridgeRenderVersion = 0L

    val isActive: Boolean
        get() = coordinator != null

    fun configure(config: WaveformConfig) {
        if (coordinator == null) {
            coordinator = RouteCoordinator(config, clock = routeClock)
            isFailureLogged = false
        } else {
            dispatch(RouteEvent.Configure(config))
        }
        rebuildGraph()
    }

    fun handle(event: RouteEvent): Boolean = dispatch(event)

    private fun dispatch(event: RouteEvent): Boolean {
        val current = coordinator ?: return false
        val handledEvent =
            if (event is RouteEvent.Tick) {
                event.copy(isWindowActive = roots.values.any { root -> root.window.isActive })
            } else {
                event
            }
        try {
            val update = current.handle(handledEvent)
            if (handledEvent !is RouteEvent.Tick || handledEvent.isWindowActive) applyUpdate(update)
        } catch (exception: RuntimeException) {
            fail(exception)
        }
        return true
    }

    fun scheduleGraphRefresh() {
        if (!isActive) return
        val current =
            layoutTimer
                ?: Timer(LAYOUT_DEBOUNCE_MS) {
                    if (allowGraphRefresh()) rebuildGraph()
                }.also {
                    it.isRepeats = false
                    layoutTimer = it
                }
        current.restart()
    }

    fun capturePlaybackTimers(): List<GlowPlaybackTimer> =
        listOfNotNull(
            GlowPlaybackTimer.capture(resumeClock = routeClock::resetWallTick) { timer },
            GlowPlaybackTimer.capture { layoutTimer },
        )

    fun dispose() {
        layoutTimer?.stop()
        timer?.stop()
        resetRouteResources()
        overlays().forEach { overlay -> overlay.pane.configureRouteMode(enabled = false) }
        routeOverlays = emptyList()
        layoutTimer = null
        timer = null
        coordinator = null
        graph = null
        lastFrame = null
        isFailureLogged = false
    }

    private fun rebuildGraph() {
        if (!isActive) return
        layoutTimer?.stop()
        val previousGraph = graph
        val newGraph =
            try {
                buildGraph()
            } catch (exception: RuntimeException) {
                fail(exception)
                return
            }
        val event =
            if (previousGraph == null) {
                RouteEvent.Activate(
                    graph = newGraph,
                    focusedSurfaceId = focusedSurfaceId(),
                    powerSaveEnabled = PowerSaveMode.isEnabled(),
                )
            } else {
                RouteEvent.GraphChanged(newGraph)
            }
        graph = newGraph
        routeOverlays.forEach { overlay -> overlay.fade(overlay.id in newGraph.surfaces) }
        dispatch(event)
    }

    private fun RouteOverlay.surface(isIslandEnabled: (String) -> Boolean): RouteSurface? {
        if (!isIslandEnabled(id)) return null
        if (!host.isShowing || !host.isDisplayable) return null
        if (pane.width <= 0 || pane.height <= 0) return null
        val window = SwingUtilities.getWindowAncestor(host) ?: return null
        val surfaceOrigin = Point(0, 0)
        SwingUtilities.convertPointToScreen(surfaceOrigin, pane)
        val rootOrigin = Point(0, 0)
        SwingUtilities.convertPointToScreen(rootOrigin, layeredPane)
        val rootId =
            rootIds[layeredPane]
                ?: RouteRootId(nextRootId++).also { created ->
                    rootIds[layeredPane] = created
                }
        roots[rootId] = RouteRoot(layeredPane, window, Point(rootOrigin))
        return RouteSurface(
            id = id,
            rootId = rootId,
            track =
                pane
                    .routeTrackSnapshot()
                    .translated(surfaceOrigin.x.toFloat(), surfaceOrigin.y.toFloat()),
            isEditor = id == EDITOR_ID,
            windowKind = windowKind(id),
            inwardEdges = pane.waveformInwardEdges.toSet(),
        )
    }

    private fun buildGraph(): RouteGraph {
        val isIslandEnabled = enabledIslands()
        val currentOverlays = overlays()
        routeOverlays = currentOverlays
        val surfaces = currentOverlays.mapNotNull { overlay -> overlay.surface(isIslandEnabled) }
        val builtGraph =
            RouteGraphBuilder(
                maximumGap = JBUI.scale(MAXIMUM_GAP).toFloat(),
                canBridge = { source, target ->
                    if (source == target) {
                        true
                    } else {
                        val sourceWindow = roots[source]?.window
                        val targetWindow = roots[target]?.window
                        sourceWindow != null &&
                            targetWindow != null &&
                            WindowBridgeCapability.isSupported(sourceWindow, targetWindow)
                    }
                },
            ).build(surfaces)
        val availableGraph =
            failedConnectorIds.fold(builtGraph) { current, connectorId ->
                current.without(connectorId)
            }
        cacheBridgeTargets(availableGraph)
        return availableGraph
    }

    private fun windowKind(surfaceId: String): RouteWindowKind {
        if (surfaceId == EDITOR_ID) return RouteWindowKind.MAIN
        val toolWindow =
            ToolWindowManager
                .getInstance(project)
                .getToolWindow(surfaceId)
                ?: return RouteWindowKind.OTHER
        return when (toolWindow.type) {
            ToolWindowType.FLOATING -> RouteWindowKind.FLOATING_TOOL_WINDOW
            ToolWindowType.WINDOWED -> RouteWindowKind.WINDOWED_TOOL_WINDOW
            ToolWindowType.DOCKED,
            ToolWindowType.SLIDING,
            -> RouteWindowKind.DOCKED_TOOL_WINDOW
        }
    }

    private fun applyUpdate(update: RouteUpdate) {
        val currentOverlays = routeOverlays
        when (update.timerDirective) {
            TimerDirective.KEEP -> Unit
            TimerDirective.START -> {
                if (timer == null) {
                    val next =
                        Timer(FRAME_INTERVAL_MS) { event ->
                            if (event.source === timer) dispatch(RouteEvent.Tick(System.currentTimeMillis()))
                        }
                    timer = next
                    next.isCoalesce = true
                    next.start()
                }
            }

            TimerDirective.STOP -> {
                timer?.stop()
                timer = null
            }
        }
        val frame = update.frame ?: lastFrame?.takeIf { update.timerDirective == TimerDirective.KEEP }
        if (frame != null) {
            lastFrame = frame
            val style = currentStyle(currentOverlays)
            if (style == null) {
                clearRendering()
            } else {
                renderFrame(frame, style)
            }
        } else if (update.timerDirective == TimerDirective.STOP) {
            clearRendering()
        }
    }

    private fun renderFrame(
        frame: RouteFrame,
        style: RouteLayerStyle,
    ) {
        val rootSlices = mutableMapOf<RouteRootId, MutableList<RouteSlice>>()
        frame.slices.forEach { slice ->
            val rootId = (slice.target as? RoutePaintTarget.Root)?.rootId ?: return@forEach
            rootSlices.getOrPut(rootId) { mutableListOf() } += slice
        }
        rootSlices.forEach { entry ->
            val rootId = entry.key
            val root = roots[rootId] ?: return@forEach
            val pane = root.layeredPane
            val layer =
                layers[rootId]
                    ?: WaveformRouteLayer(rootId, ::fail).also { created ->
                        pane.add(created)
                        pane.setLayer(created, JLayeredPane.PALETTE_LAYER + 1)
                        layers[rootId] = created
                    }
            layer.setBounds(0, 0, pane.width, pane.height)
            layer.updateStyle(style)
            val surfaceBounds =
                routeOverlays
                    .asSequence()
                    .filter { overlay -> overlay.layeredPane === pane }
                    .associateBy(RouteOverlay::id) { Rectangle(it.pane.bounds) }
            layer.showFrame(
                frame = frame,
                slices = entry.value.map { slice -> slice.relativeTo(root) },
                surfaceBounds = surfaceBounds,
            )
            if (!isActive) return
        }
        layers
            .filterKeys { rootId -> rootId !in rootSlices }
            .values
            .forEach(WaveformRouteLayer::clearFrame)
        renderBridge(frame, style)
        if (!isActive) return
        pruneRendering(frame)
    }

    private fun renderBridge(
        frame: RouteFrame,
        style: RouteLayerStyle,
    ) {
        val renderVersion = ++bridgeRenderVersion
        val batches = linkedMapOf<BridgeTarget, MutableList<RouteSlice>>()
        frame.slices.forEach { slice ->
            val id = (slice.target as? RoutePaintTarget.WindowBridge)?.connectorId ?: return@forEach
            val target = bridgeTargets[id]?.minByOrNull { candidate -> candidate.distanceTo(slice) } ?: return@forEach
            batches.getOrPut(target) { mutableListOf() } += slice
        }
        batches.keys
            .groupBy { target -> target.connector.id }
            .forEach { entry ->
                bridgeTargets[entry.key] =
                    (currentBridgeTargets[entry.key].orEmpty() + entry.value)
                        .distinct()
                        .toMutableList()
            }
        val visibleConnectors = batches.keys.map { target -> target.connector }.toSet()
        batches.forEach { entry ->
            val connector = entry.key.connector
            val bridge = bridgeFor(connector, renderVersion)
            if (renderVersion != bridgeRenderVersion) return
            bridge?.show(entry.key.owner, connector, frame, entry.value, style)
            if (renderVersion != bridgeRenderVersion) return
        }
        val cachedConnectors =
            bridgeTargets.values
                .flatten()
                .map { target -> target.connector }
                .toSet()
        bridges
            .filterKeys { connector -> connector !in visibleConnectors }
            .forEach { entry ->
                if (entry.value.hasPendingCleanup && visibleConnectors.any { it.id == entry.key.id }) return@forEach
                if (entry.key in cachedConnectors && !entry.value.hasPendingCleanup) {
                    entry.value.hide()
                } else {
                    disposeBridge(entry.key, entry.value)
                }
                if (renderVersion != bridgeRenderVersion) return
            }
    }

    private fun bridgeFor(
        connector: RouteConnector,
        renderVersion: Long,
    ): CrossWindowBridge? {
        if (bridges.values.any { it.hasPendingCleanup }) {
            bridges
                .filter { it.key.id == connector.id && it.value.hasPendingCleanup }
                .forEach { pending ->
                    disposeBridge(pending.key, pending.value)
                    if (renderVersion != bridgeRenderVersion || pending.value.hasPendingCleanup) return null
                }
        }
        if (bridges[connector]?.isClosed == true) bridges.remove(connector)
        return bridges.getOrPut(connector) {
            val owner = coordinator
            lateinit var bridge: CrossWindowBridge
            bridge =
                CrossWindowBridge(onFailure = { failedConnectorId ->
                    if (coordinator === owner && bridges[connector] === bridge) recordBridgeFailure(failedConnectorId)
                })
            bridge
        }
    }

    private fun disposeBridge(
        connector: RouteConnector,
        bridge: CrossWindowBridge,
        force: Boolean = false,
    ) {
        if (bridges[connector] !== bridge || (!force && bridge.awaitingRetry)) return
        bridge.dispose()
        if (!bridge.hasPendingCleanup && bridges[connector] === bridge) bridges.remove(connector)
    }

    private fun currentStyle(currentOverlays: List<RouteOverlay>): RouteLayerStyle? {
        val pane = currentOverlays.firstOrNull()?.pane ?: return null
        return RouteLayerStyle(
            accent = pane.glowColor,
            glowStyle = pane.glowStyle,
            intensity = pane.glowIntensity,
            width = pane.glowWidth,
            arcWidth =
                UIManager
                    .getInt(ISLAND_ARC_KEY)
                    .let { if (it > 0) it else DEFAULT_ARC_FALLBACK },
            config = waveform(),
        )
    }

    private fun fail(exception: RuntimeException) {
        layoutTimer?.stop()
        timer?.stop()
        coordinator = null
        layoutTimer = null
        timer = null
        graph = null
        lastFrame = null
        resetRouteResources()
        val focusedId = focusedSurfaceId()
        overlays().forEach { overlay ->
            overlay.pane.reportWaveformFailure(exception)
            overlay.pane.configureRouteMode(enabled = false)
            overlay.fade(overlay.id == focusedId)
        }
        routeOverlays = emptyList()
        if (!isFailureLogged) {
            isFailureLogged = true
            onFailure(exception)
        }
    }

    private fun cacheBridgeTargets(routeGraph: RouteGraph) {
        val preservedTargets =
            lastFrame
                ?.slices
                .orEmpty()
                .mapNotNull { slice ->
                    val connectorId =
                        (slice.target as? RoutePaintTarget.WindowBridge)?.connectorId
                            ?: return@mapNotNull null
                    bridgeTargets[connectorId]
                        ?.minByOrNull { candidate -> candidate.distanceTo(slice) }
                }.distinct()
        val targets =
            routeGraph.connectors.values
                .asSequence()
                .flatten()
                .filter(RouteConnector::requiresWindowBridge)
                .mapNotNull { connector ->
                    val rootId = routeGraph.surfaces[connector.sourceId]?.rootId ?: return@mapNotNull null
                    val owner = roots[rootId]?.window ?: return@mapNotNull null
                    connector.id to BridgeTarget(connector, owner)
                }.groupBy(
                    keySelector = Pair<RouteConnectorId, BridgeTarget>::first,
                    valueTransform = Pair<RouteConnectorId, BridgeTarget>::second,
                ).mapValues { it.value.distinct() }
        currentBridgeTargets = targets
        bridgeTargets.clear()
        targets.forEach { entry ->
            bridgeTargets[entry.key] = entry.value.toMutableList()
        }
        preservedTargets.forEach { target ->
            val retainedTargets = bridgeTargets.getOrPut(target.connector.id) { mutableListOf() }
            if (target !in retainedTargets) retainedTargets += target
        }
    }

    private fun recordBridgeFailure(connectorId: RouteConnectorId) {
        val owner = coordinator
        failedConnectorIds += connectorId
        graph = graph?.without(connectorId)
        bridgeTargets.remove(connectorId)
        currentBridgeTargets = currentBridgeTargets - connectorId
        bridges
            .filterKeys { connector -> connector.id == connectorId }
            .forEach { disposeBridge(it.key, it.value) }
        if (coordinator === owner) handle(RouteEvent.BridgeFailed(connectorId))
    }

    private fun resetRouteResources() {
        bridgeRenderVersion++
        layers.values.forEach { layer ->
            layer.clearFrame()
            (layer.parent as? JLayeredPane)?.remove(layer)
        }
        layers.clear()
        bridges.toMap().forEach { disposeBridge(it.key, it.value, force = true) }
        roots.clear()
        rootIds.clear()
        bridgeTargets.clear()
        currentBridgeTargets = emptyMap()
        failedConnectorIds.clear()
        nextRootId = 1
    }

    private fun clearRendering() {
        lastFrame = null
        layers.values.forEach { layer ->
            layer.clearFrame()
            (layer.parent as? JLayeredPane)?.remove(layer)
        }
        layers.clear()
        bridges.values.toList().forEach(CrossWindowBridge::hide)
        pruneRendering(frame = null)
    }

    private fun pruneRendering(frame: RouteFrame?) {
        val retainedRoots =
            graph
                ?.surfaces
                ?.values
                ?.mapTo(mutableSetOf(), RouteSurface::rootId)
                ?: mutableSetOf()
        frame
            ?.slices
            ?.mapNotNullTo(retainedRoots) { slice ->
                (slice.target as? RoutePaintTarget.Root)?.rootId
            }
        layers.keys
            .filter { rootId -> rootId !in retainedRoots }
            .forEach { rootId ->
                layers.remove(rootId)?.let { layer ->
                    layer.clearFrame()
                    (layer.parent as? JLayeredPane)?.remove(layer)
                }
            }
        roots.keys.retainAll(retainedRoots)
        rootIds.entries.removeIf { entry -> entry.value !in retainedRoots }

        val retainedConnectors =
            graph
                ?.connectors
                ?.values
                ?.asSequence()
                ?.flatten()
                ?.mapTo(mutableSetOf(), RouteConnector::id)
                ?: mutableSetOf()
        frame
            ?.slices
            ?.mapNotNullTo(retainedConnectors) { slice ->
                (slice.target as? RoutePaintTarget.WindowBridge)?.connectorId
            }
        bridgeTargets.keys.retainAll(retainedConnectors)
        currentBridgeTargets = currentBridgeTargets.filterKeys(retainedConnectors::contains)
        bridges
            .filterKeys { connector -> connector.id !in retainedConnectors }
            .forEach { disposeBridge(it.key, it.value) }
    }

    private companion object {
        private const val EDITOR_ID = "Editor"
        private const val FRAME_INTERVAL_MS = 16
        private const val LAYOUT_DEBOUNCE_MS = 80
        private const val MAXIMUM_GAP = 24
    }
}

internal fun resolveWaveformConfig(state: AyuIslandsState): WaveformConfig =
    WaveformConfig(
        movement = WaveformMovement.fromName(state.waveformDirection),
        baseline = WaveformBaseline.fromName(state.waveformBaseline),
        traceDensity = state.waveformTraceDensity,
        traceLength = state.waveformTraceLength,
        amplitude = state.waveformAmplitude,
        intensity = state.waveformIntensity,
        loopSeconds = state.waveformLoopSeconds,
    ).forPlayback()

private fun RouteOverlay.fade(visible: Boolean) {
    if (visible) pane.startFadeIn() else pane.startFadeOut()
}

private fun RouteSlice.relativeTo(root: RouteRoot): RouteSlice =
    copy(
        samples =
            samples.map { sample ->
                sample.copy(
                    x = sample.x - root.screenOrigin.x,
                    y = sample.y - root.screenOrigin.y,
                )
            },
    )

private fun BridgeTarget.distanceTo(slice: RouteSlice): Float {
    val sample = slice.samples.firstOrNull() ?: return Float.MAX_VALUE
    return minOf(sample.squaredDistanceTo(connector.sourcePoint), sample.squaredDistanceTo(connector.targetPoint))
}

private fun WaveformSample.squaredDistanceTo(point: RoutePoint): Float {
    val dx = x - point.x
    val dy = y - point.y
    return dx * dx + dy * dy
}

private const val ISLAND_ARC_KEY = "Island.arc"
private const val DEFAULT_ARC_FALLBACK = 8
