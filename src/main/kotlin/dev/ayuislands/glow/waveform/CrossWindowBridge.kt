package dev.ayuislands.glow.waveform

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.JBColor
import com.intellij.ui.mac.foundation.Foundation
import com.intellij.ui.mac.foundation.MacUtil
import com.intellij.util.concurrency.annotations.RequiresEdt
import java.awt.AWTError
import java.awt.Color
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Window
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JWindow
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal object WindowBridgeCapability {
    @RequiresEdt
    fun isSupported(
        source: Window,
        target: Window,
    ): Boolean {
        if (!SystemInfo.isMac) return false
        val devices =
            listOfNotNull(
                source.graphicsConfiguration?.device,
                target.graphicsConfiguration?.device,
            ).distinct()
        return isSupported(
            headless = GraphicsEnvironment.isHeadless(),
            deviceSupport =
                devices.map { device ->
                    device.isWindowTranslucencySupported(
                        GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT,
                    )
                },
        )
    }

    internal fun isSupported(
        headless: Boolean,
        deviceSupport: List<Boolean>,
    ): Boolean = !headless && deviceSupport.isNotEmpty() && deviceSupport.all { it }

    @RequiresEdt
    fun makeClickThrough(window: JWindow): Boolean {
        if (!SystemInfo.isMac) return false
        window.addNotify()
        val nativeWindow = MacUtil.getWindowFromJavaWindow(window)
        if (Foundation.isNil(nativeWindow)) return false

        val ignoresMouse = AtomicBoolean()
        Foundation.executeOnMainThread(true, true) {
            Foundation.invoke(nativeWindow, "setIgnoresMouseEvents:", true)
            ignoresMouse.set(Foundation.invoke(nativeWindow, "ignoresMouseEvents").booleanValue())
        }
        return ignoresMouse.get()
    }
}

internal class CrossWindowBridge(
    private val onFailure: (RouteConnectorId) -> Unit,
    private val createWindow: (Window) -> JWindow = ::JWindow,
    private val nanoTime: () -> Long = System::nanoTime,
    private val makeClickThrough: (JWindow) -> Boolean = WindowBridgeCapability::makeClickThrough,
) : Disposable {
    private var nativeWindow: JWindow? = null
    private var routeLayer: WaveformRouteLayer? = null
    private var windowOwner: Window? = null
    private var connectorId: RouteConnectorId? = null
    private var state: State = State.Hidden
    private val failedConnectors = mutableSetOf<RouteConnectorId>()

    val isVisible: Boolean
        get() = state == State.Visible

    val hasPendingCleanup: Boolean
        get() = state is State.Pending || state == State.Closing || state == State.Replacing

    val isClosed: Boolean
        get() = state == State.Closed

    val awaitingRetry: Boolean
        get() = (state as? State.Pending)?.waitingAt(nanoTime()) == true

    private val acceptsFrames: Boolean
        get() = state == State.Hidden || state == State.Visible

    @RequiresEdt
    fun show(
        owner: Window,
        connector: RouteConnector,
        frame: RouteFrame,
        slice: RouteSlice,
        style: RouteLayerStyle,
    ) = show(owner, connector, frame, listOf(slice), style)

    @RequiresEdt
    fun show(
        owner: Window,
        connector: RouteConnector,
        frame: RouteFrame,
        slices: List<RouteSlice>,
        style: RouteLayerStyle,
    ) {
        if (!acceptsFrames) return
        if (connector.id in failedConnectors) {
            hide()
            return
        }
        if (!owner.isDisplayable) {
            hide()
            return
        }
        if (!connector.requiresWindowBridge) {
            hide()
            return
        }
        if (slices.any { slice -> (slice.target as? RoutePaintTarget.WindowBridge)?.connectorId != connector.id }) {
            hide()
            return
        }
        val visibleSlices = slices.filter { slice -> slice.samples.isNotEmpty() }
        if (visibleSlices.isEmpty()) {
            hide()
            return
        }

        connectorId = connector.id
        try {
            val window = windowFor(owner) ?: return
            val bounds = bridgeBounds(connector, style)
            val layer = requireNotNull(routeLayer)
            window.bounds = bounds
            layer.setBounds(0, 0, bounds.width, bounds.height)
            layer.updateStyle(style)
            layer.showFrame(
                frame = frame,
                slices = visibleSlices.map { slice -> localSlice(slice, bounds) },
                surfaceBounds = emptyMap(),
            )
            revealWindow(window, connector.id)
        } catch (exception: RuntimeException) {
            fail(connector.id, exception)
        } catch (error: AWTError) {
            fail(connector.id, error)
        } catch (error: LinkageError) {
            fail(connector.id, error)
        }
    }

    private fun revealWindow(
        window: JWindow,
        targetId: RouteConnectorId,
    ) {
        if (!acceptsFrames || nativeWindow !== window) return
        if (!isVisible) {
            window.isVisible = true
            if (!acceptsFrames || nativeWindow !== window) return
            if (!makeClickThrough(window)) {
                fail(targetId, IllegalStateException("Native bridge input transparency is unavailable"))
                return
            }
        }
        if (acceptsFrames && nativeWindow === window) state = State.Visible
    }

    @RequiresEdt
    fun hide() {
        if (!isVisible) return
        try {
            routeLayer?.clearFrame()
            nativeWindow?.isVisible = false
            if (acceptsFrames) state = State.Hidden
        } catch (exception: RuntimeException) {
            fail(connectorId, exception)
        } catch (error: AWTError) {
            fail(connectorId, error)
        } catch (error: LinkageError) {
            fail(connectorId, error)
        }
    }

    @RequiresEdt
    override fun dispose() {
        when (state) {
            State.Closed, State.Closing -> return
            State.Replacing -> state = State.Closing
            State.Hidden, State.Visible, is State.Pending ->
                closeWindow(State.Closing)?.let { failure ->
                    LOG.warn(DISPOSE_FAILURE, failure)
                }
        }
    }

    private fun windowFor(owner: Window): JWindow? {
        if (windowOwner === owner) return requireNotNull(nativeWindow)
        if (nativeWindow != null) {
            closeWindow(State.Replacing)?.let { failure ->
                fail(connectorId, failure)
                return null
            }
        }
        if (!acceptsFrames) return null
        lateinit var layer: WaveformRouteLayer
        layer =
            WaveformRouteLayer(BRIDGE_ROOT_ID) { exception ->
                if (routeLayer === layer && acceptsFrames) {
                    fail(connectorId, exception)
                } else {
                    LOG.warn("Retired cross-window waveform layer failed", exception)
                }
            }
        val window = createWindow(owner)
        nativeWindow = window
        if (!acceptsFrames) {
            closeWindow(State.Closing)?.let { failure ->
                LOG.warn(DISPOSE_FAILURE, failure)
            }
            return null
        }
        routeLayer = layer
        windowOwner = owner
        window.apply {
            background = TRANSPARENT
            focusableWindowState = false
            isAutoRequestFocus = false
            type = Window.Type.POPUP
            contentPane = layer
        }
        if (!acceptsFrames || nativeWindow !== window) return null
        if (!makeClickThrough(window)) {
            fail(connectorId, IllegalStateException("Native bridge input transparency is unavailable"))
            return null
        }
        return window.takeIf { acceptsFrames && nativeWindow === it }
    }

    /**
     * Hidden or visible -> replacing -> hidden, or closing -> closed.
     * A nested dispose turns replacing into closing without entering native cleanup twice.
     * Failed disposal -> cleanup pending -> closing on retry. Only live states accept frames.
     */
    internal sealed interface State {
        data object Hidden : State

        data object Visible : State

        data object Replacing : State

        data object Closing : State

        data object Closed : State

        data class Pending(
            val failedAt: Long,
        ) : State {
            fun waitingAt(now: Long): Boolean = now - failedAt < RETRY_DELAY_NANOS
        }

        fun afterCleanup(failedAt: Long?): State =
            when (this) {
                Replacing -> failedAt?.let(::Pending) ?: Hidden
                Closing -> failedAt?.let(::Pending) ?: Closed
                Hidden, Visible, Closed, is Pending -> error("Unexpected window cleanup completion in $this")
            }
    }

    private fun closeWindow(operation: State): Throwable? {
        state = operation
        val window = nativeWindow
        val layerFailure = cleanupFailure { routeLayer?.clearFrame() }
        val hideFailure = cleanupFailure { window?.isVisible = false }
        val disposeFailure = cleanupFailure { window?.dispose() }
        if (disposeFailure == null) {
            nativeWindow = null
            routeLayer = null
            windowOwner = null
        }
        state = state.afterCleanup(disposeFailure?.let { nanoTime() })
        val failures = listOfNotNull(layerFailure, hideFailure, disposeFailure)
        val first = failures.firstOrNull() ?: return null
        failures.drop(1).filterNot { it === first }.forEach(first::addSuppressed)
        return first
    }

    private inline fun cleanupFailure(cleanup: () -> Unit): Throwable? =
        try {
            cleanup()
            null
        } catch (exception: RuntimeException) {
            exception
        } catch (error: AWTError) {
            error
        } catch (error: LinkageError) {
            error
        }

    private fun fail(
        failedConnectorId: RouteConnectorId?,
        failure: Throwable,
    ) {
        if (acceptsFrames) {
            val cleanup = closeWindow(State.Closing)
            if (cleanup != null && cleanup !== failure) failure.addSuppressed(cleanup)
        }
        if (failedConnectorId == null) {
            LOG.warn("Cross-window waveform bridge failed before connector binding", failure)
            return
        }
        if (!failedConnectors.add(failedConnectorId)) return
        LOG.warn("Cross-window waveform bridge failed for connector=$failedConnectorId", failure)
        onFailure(failedConnectorId)
    }

    private fun bridgeBounds(
        connector: RouteConnector,
        style: RouteLayerStyle,
    ): Rectangle {
        val left = floor(min(connector.sourcePoint.x, connector.targetPoint.x)).toInt()
        val top = floor(min(connector.sourcePoint.y, connector.targetPoint.y)).toInt()
        val right = ceil(max(connector.sourcePoint.x, connector.targetPoint.x)).toInt()
        val bottom = ceil(max(connector.sourcePoint.y, connector.targetPoint.y)).toInt()
        val margin = ceil(WaveformPainter.marginFor(style.config.amplitude, style.width)).toInt()
        return Rectangle(
            left,
            top,
            (right - left + 1).coerceAtLeast(1),
            (bottom - top + 1).coerceAtLeast(1),
        ).apply {
            grow(margin, margin)
        }
    }

    private fun localSlice(
        slice: RouteSlice,
        bounds: Rectangle,
    ): RouteSlice =
        slice.copy(
            target = RoutePaintTarget.Root(BRIDGE_ROOT_ID),
            samples =
                slice.samples.map { sample ->
                    sample.copy(
                        x = sample.x - bounds.x,
                        y = sample.y - bounds.y,
                    )
                },
        )

    private companion object {
        const val RETRY_DELAY_NANOS = 1_000_000_000L
        const val DISPOSE_FAILURE = "Failed to dispose cross-window waveform bridge"
        val TRANSPARENT = JBColor(Color(0, 0, 0, 0), Color(0, 0, 0, 0))
        val BRIDGE_ROOT_ID = RouteRootId(0)
        val LOG = logger<CrossWindowBridge>()
    }
}
