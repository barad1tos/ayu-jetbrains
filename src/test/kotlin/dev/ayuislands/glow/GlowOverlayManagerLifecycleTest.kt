package dev.ayuislands.glow

import com.intellij.ide.PowerSaveMode
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.testFramework.LoggedErrorProcessor
import com.intellij.util.messages.MessageBus
import com.intellij.util.messages.MessageBusConnection
import dev.ayuislands.accent.AccentChangeListener
import dev.ayuislands.accent.AccentChangedTopic
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.glow.waveform.CrossWindowBridge
import dev.ayuislands.glow.waveform.MAX_TRACE_LENGTH
import dev.ayuislands.glow.waveform.RouteConnectorId
import dev.ayuislands.glow.waveform.RouteCoordinator
import dev.ayuislands.glow.waveform.RouteEvent
import dev.ayuislands.glow.waveform.RouteGraph
import dev.ayuislands.glow.waveform.RouteRootId
import dev.ayuislands.glow.waveform.RouteSnapshot
import dev.ayuislands.glow.waveform.WaveformBaseline
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.glow.waveform.WaveformEdge
import dev.ayuislands.glow.waveform.WaveformFrame
import dev.ayuislands.glow.waveform.WaveformMovement
import dev.ayuislands.glow.waveform.WaveformPainter
import dev.ayuislands.glow.waveform.WaveformRouteLayer
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.settings.acceptedTestView
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.parallel.Isolated
import java.awt.Color
import java.awt.EventQueue
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.ActionEvent
import java.awt.event.ComponentEvent
import java.awt.event.ComponentListener
import javax.swing.JLayeredPane
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Lifecycle integration coverage for [GlowOverlayManager].
 *
 * Historically `updateGlow()` painted overlays even when no Ayu variant was
 * active, relying on three `else DEFAULT_ACCENT_HEX` fallbacks. The current
 * shape pulls that into a single [dev.ayuislands.accent.AccentContext.detect] guard at the head of
 * `updateGlow()` — overlays get disposed when no accent context is active, and
 * the three fallbacks are gone (regression-locked by [GlowFallbackBannedApiGuardTest]).
 */
@Isolated
@MockKExtension.KeepMocks
class GlowOverlayManagerLifecycleTest {
    private val mockApplication = mockk<com.intellij.openapi.application.Application>(relaxed = true)
    private val state = AyuIslandsState()
    private var accent = AccentHex.require("#5CCFE6")
    private val mockProjectManager = mockk<ProjectManager>(relaxed = true)

    @BeforeTest
    fun setUp() {
        every { SwingUtilities.isEventDispatchThread() } returns true

        every { ApplicationManager.getApplication() } returns mockApplication
        every { mockApplication.isActive } returns true

        state.glowEnabled = true
        state.externalThemeEnhancementsEnabled = false
        state.lastAppliedAccentHex = null
        state.lastApplyOk = false

        every { LicenseChecker.isLicensedOrGrace() } returns true

        every { PowerSaveMode.isEnabled() } returns false

        every { ProjectManager.getInstance() } returns mockProjectManager
        every { mockProjectManager.openProjects } returns emptyArray()
    }

    private fun createManager(project: Project): GlowOverlayManager =
        GlowOverlayManager(project).also { manager ->
            manager.acceptedGlowSource = {
                val view = state.acceptedTestView()
                GlowRuntimeInput(
                    view.glowSettings(),
                    view.allowsExternalGlow(),
                    { accent },
                    LicenseChecker::isLicensedOrGrace,
                )
            }
        }

    @AfterTest
    fun tearDown() {
        unmockkStatic(KeyboardFocusManager::class, FileEditorManager::class, FileEditorManagerEx::class)
        unmockkObject(EditorTabGeometry, ComponentHierarchyUtils)
        clearAllMocks()
    }

    @Test
    fun `updateGlow disposes overlays when AyuVariant isAyuActive is false`() {
        // User switches from Ayu to Darcula. Historically `updateGlow` walked
        // the `else DEFAULT_ACCENT_HEX` fallback and kept the orange glow
        // painting on top of Darcula's blue chrome. The guard at the head
        // disposes every overlay so the screen is left in the LAF's natural
        // state.
        //
        // Seed the overlay map with explicit glassPane/host/layeredPane mocks
        // so we can assert `detachOverlayEntry`'s expected side effects fire —
        // `stopAnimation` on the glassPane, `remove` + `repaint` on the
        // layeredPane. Map-empty stays as the sanity net but is no longer the
        // only signal.
        every { AyuVariant.isAyuActive() } returns false
        every { AyuVariant.detect() } returns null

        val project = stubProject("test-project")
        val manager = createManager(project)

        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        seedOverlaysMapWithMocks(manager, glassPane, host, layeredPane)

        manager.updateGlow()

        val overlaysAfter = readOverlaysMap(manager)
        assertTrue(
            overlaysAfter.isEmpty(),
            "updateGlow with isAyuActive=false MUST leave overlays map empty (disposal contract)",
        )
        // `detachOverlayEntry` side effects must fire on each entry — proves
        // the disposal path actually walked the map rather than just clearing
        // it.
        verify { glassPane.stopAnimation() }
        verify { layeredPane.remove(glassPane) }
        verify { layeredPane.repaint(any<Int>(), any<Int>(), any<Int>(), any<Int>()) }
    }

    @Test
    fun `updateGlow removes overlays before accent resolution when license is unavailable`() {
        every { LicenseChecker.isLicensedOrGrace() } returns false
        val project = stubProject("unlicensed-project")
        val manager = createManager(project)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(manager, glassPane, mockk(relaxed = true), mockk(relaxed = true))

        manager.updateGlow()

        assertTrue(readOverlaysMap(manager).isEmpty())
        verify(exactly = 0) { glassPane.glowColor = any() }
    }

    @Test
    fun `removing overlays disposes the manager animator`() {
        every { LicenseChecker.isLicensedOrGrace() } returns false
        val manager = createManager(stubProject("animator-disposal-project"))
        val animator = mockk<GlowAnimator>(relaxed = true)
        setAnimator(manager, animator)

        manager.updateGlow()

        verify(exactly = 1) { animator.dispose() }
        assertNull(readAnimator(manager))
    }

    @Test
    fun `cold license restoration initializes subscriptions and schedules overlays`() {
        val project = stubProject("license-restore-project")
        val messageBus = mockk<MessageBus>()
        val connection = mockk<MessageBusConnection>(relaxed = true)
        val hub = mockk<KeystrokeHub>(relaxed = true)
        every { project.messageBus } returns messageBus
        every { messageBus.connect(any<Disposable>()) } returns connection
        every { mockApplication.getService(KeystrokeHub::class.java) } returns hub
        every { SwingUtilities.invokeLater(any()) } just Runs
        val manager = createManager(project)

        every { LicenseChecker.isLicensedOrGrace() } returns false
        manager.initialize()

        verify(exactly = 0) { messageBus.connect(any<Disposable>()) }

        every { LicenseChecker.isLicensedOrGrace() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        manager.updateGlow()

        verify(exactly = 1) { messageBus.connect(manager) }
        verify(atLeast = 1) { SwingUtilities.invokeLater(any()) }
        verify(exactly = 1) { hub.initialize() }
    }

    @Test
    fun `cold chaotic update starts central routing`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("cold-chaotic-project")
        val messageBus = mockk<MessageBus>()
        val connection = mockk<MessageBusConnection>(relaxed = true)
        val hub = mockk<KeystrokeHub>(relaxed = true)
        every { project.messageBus } returns messageBus
        every { messageBus.connect(any<Disposable>()) } returns connection
        every { mockApplication.getService(KeystrokeHub::class.java) } returns hub
        every { SwingUtilities.invokeLater(any()) } just Runs
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val focusManager = mockk<KeyboardFocusManager>(relaxed = true)
        mockkStatic(KeyboardFocusManager::class)
        every { KeyboardFocusManager.getCurrentKeyboardFocusManager() } returns focusManager
        val manager = createManager(project)
        val commitHost = seedRouteOverlays(manager, project)
        every { focusManager.permanentFocusOwner } returns commitHost

        try {
            manager.updateGlow()

            assertNotNull(readRouteCoordinator(manager))
            assertEquals("Commit", readRouteState(manager).currentSurfaceId)
            assertEquals(1, routeTimerCount(manager))
            assertTrue(readGlassPane(manager, "Editor").hasRouteMode())
            assertTrue(readGlassPane(manager, "Commit").hasRouteMode())
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `license downgrade blocks editor and tool window reattach without changing surface preferences`() {
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val manager = createManager(stubProject("downgraded-overlay-project"))
        seedOverlaysMapWithMocks(
            manager,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            key = "Project",
        )
        every { LicenseChecker.isLicensedOrGrace() } returns false

        manager.updateGlow()
        val host = attachableHost()
        invokeAttachOverlay(manager, "Project", host)
        invokeAttachOverlay(manager, "Editor", host, isEditorOverlay = true)

        assertTrue(readOverlaysMap(manager).isEmpty())
        assertTrue(state.glowProject)
        assertTrue(state.glowEditor)
    }

    @Test
    fun `disabled glow blocks editor and tool window reattach without changing surface preferences`() {
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val manager = createManager(stubProject("disabled-overlay-project"))
        seedOverlaysMapWithMocks(
            manager,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            key = "Editor",
        )
        state.glowEnabled = false

        manager.updateGlow()
        val host = attachableHost()
        invokeAttachOverlay(manager, "Project", host)
        invokeAttachOverlay(manager, "Editor", host, isEditorOverlay = true)

        assertTrue(readOverlaysMap(manager).isEmpty())
        assertFalse(state.glowEnabled)
        assertTrue(state.glowProject)
        assertTrue(state.glowEditor)
    }

    @Test
    fun `failed waveform keeps expanded bounds for aligned solid fallback`() {
        val project = stubProject("waveform-fallback-project")
        val manager = createManager(project)
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        val pane =
            GlowGlassPane(
                glowColor = Color(0xFF8F40),
                glowStyle = GlowStyle.SOFT,
                glowIntensity = 80,
                glowWidth = 12,
                isEditorOverlay = false,
            )
        pane.configureWaveform(GlowShape.WAVEFORM, WaveformConfig(amplitude = 16))
        setWaveformFailed(pane)
        every { host.isShowing } returns true
        every { host.width } returns 120
        every { host.height } returns 80
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(10, 20)

        invokeUpdateOverlayBounds(manager, pane, host, layeredPane)

        val margin = pane.waveformMargin
        assertEquals(
            Rectangle(10 - margin, 20 - margin, 120 + margin * 2, 80 + margin * 2),
            pane.bounds,
        )
    }

    @Test
    fun `updateGlow pushes waveform shape and effective config to overlays`() {
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.COUNTER_CLOCKWISE.name
        state.waveformBaseline = WaveformBaseline.CENTERED.name
        state.waveformTraceDensity = 99
        state.waveformTraceLength = Int.MAX_VALUE
        state.waveformAmplitude = 99
        state.waveformIntensity = -1
        state.waveformLoopSeconds = 99f
        val project = stubProject("waveform-config-project")
        val manager = createManager(project)
        markManagerWarm(manager)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(manager, glassPane, mockk(relaxed = true), mockk(relaxed = true))

        manager.updateGlow()

        verify(exactly = 1) {
            glassPane.configureWaveform(
                GlowShape.WAVEFORM,
                WaveformConfig(
                    movement = WaveformMovement.COUNTER_CLOCKWISE,
                    baseline = WaveformBaseline.CENTERED,
                    traceDensity = 4,
                    traceLength = MAX_TRACE_LENGTH,
                    amplitude = 40,
                    intensity = 0,
                    loopSeconds = 40f,
                ),
            )
        }
    }

    @Test
    fun `keystroke reaches only the active waveform overlay`() {
        state.glowShape = GlowShape.WAVEFORM.name
        val project = stubProject("typing-project")
        val manager = createManager(project)
        val active = mockk<GlowGlassPane>(relaxed = true)
        val inactive = mockk<GlowGlassPane>(relaxed = true)
        every { active.isWaveform } returns true
        seedOverlaysMapWithMocks(manager, active, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        seedOverlaysMapWithMocks(manager, inactive, mockk(relaxed = true), mockk(relaxed = true), key = "inactive")
        setActiveGlow(manager)

        manager.input.onKeystroke()

        verify(exactly = 1) { active.onWaveformKeystroke(any()) }
        verify(exactly = 0) { inactive.onWaveformKeystroke(any()) }
    }

    @Test
    fun `removing overlays stops the reactive animator after scheduling fails`() {
        state.glowAnimation = GlowAnimation.REACTIVE.name
        val manager = createManager(stubProject("failed-animator-start"))
        val pane = mockk<GlowGlassPane>(relaxed = true)
        every { pane.isWaveform } returns false
        seedOverlaysMapWithMocks(manager, pane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setActiveGlow(manager)
        val failure = IllegalStateException("After scheduling")
        mockkConstructor(Timer::class)
        try {
            every { anyConstructed<Timer>().start() } throws failure
            every { anyConstructed<Timer>().stop() } just Runs
            assertSame(failure, assertFailsWith<IllegalStateException> { manager.input.onKeystroke() })

            every { LicenseChecker.isLicensedOrGrace() } returns false
            manager.updateGlow()
            verify(exactly = 1) { anyConstructed<Timer>().stop() }
            assertNull(readAnimator(manager))
        } finally {
            unmockkConstructor(Timer::class)
        }
    }

    @Test
    fun `failed waveform routes keystrokes to the reactive fallback animator`() {
        state.glowShape = GlowShape.WAVEFORM.name
        state.glowAnimation = GlowAnimation.REACTIVE.name
        val manager = createManager(stubProject("waveform-fallback-input-project"))
        val active = mockk<GlowGlassPane>(relaxed = true)
        every { active.isWaveform } returns false
        seedOverlaysMapWithMocks(manager, active, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setActiveGlow(manager)

        manager.input.onKeystroke()

        val fallbackAnimator = readAnimator(manager) ?: error("Reactive fallback animator was not started")
        verify(exactly = 0) { active.onWaveformKeystroke(any()) }
        assertTrue(fallbackAnimator.reactiveBoost > 0.0f)

        every { LicenseChecker.isLicensedOrGrace() } returns false
        manager.updateGlow()
    }

    @Test
    fun `Power Save fanout reaches every open project`() {
        val project1 = stubProject("power-save-1")
        val project2 = stubProject("power-save-2")
        val manager1 = createManager(project1)
        val manager2 = createManager(project2)
        val pane1 = seedPowerSaveTarget(manager1)
        val pane2 = seedPowerSaveTarget(manager2)
        every { mockProjectManager.openProjects } returns arrayOf(project1, project2)
        every { project1.getService(GlowOverlayManager::class.java) } returns manager1
        every { project2.getService(GlowOverlayManager::class.java) } returns manager2

        GlowOverlayManager.broadcastPowerSave(enabled = true)

        verify(exactly = 1) { pane1.changeWaveformPowerSave(true) }
        verify(exactly = 1) { pane2.changeWaveformPowerSave(true) }
    }

    @Test
    fun `Power Save reaches the active waveform through the real input sink`() {
        val manager = createManager(stubProject("power-save-input-project"))
        val active = seedPowerSaveTarget(manager)

        manager.input.onPowerSaveChanged(enabled = true)

        verify(exactly = 1) { active.changeWaveformPowerSave(true) }
    }

    @Test
    fun `Power Save fanout isolates a project failure without hiding it from the direct sink`() {
        val firstProject = stubProject("failing-power-save")
        val secondProject = stubProject("following-power-save")
        val firstManager = createManager(firstProject)
        val secondManager = createManager(secondProject)
        val firstPane = seedPowerSaveTarget(firstManager)
        val secondPane = seedPowerSaveTarget(secondManager)
        every { mockProjectManager.openProjects } returns arrayOf(firstProject, secondProject)
        every { firstProject.getService(GlowOverlayManager::class.java) } returns firstManager
        every { secondProject.getService(GlowOverlayManager::class.java) } returns secondManager
        val failure = IllegalStateException("Power Save peer failed")
        every { firstPane.changeWaveformPowerSave(true) } throws failure

        GlowOverlayManager.broadcastPowerSave(enabled = true)

        verify(exactly = 1) { secondPane.changeWaveformPowerSave(true) }
        assertSame(failure, assertFailsWith<IllegalStateException> { firstManager.input.onPowerSaveChanged(true) })
    }

    @Test
    fun `held changes cannot rewrite an active overlay and release reports refresh`() {
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val manager = createManager(stubProject("held-overlay"))
        val pane = mockk<GlowGlassPane>(relaxed = true)
        every { pane.isWaveform } returns true
        seedOverlaysMapWithMocks(manager, pane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setActiveGlow(manager)
        markManagerWarm(manager)
        val hold = manager.holdUpdates()
        try {
            manager.updateGlow(AccentHex.unsafeOf("#ABCDEF"))
            manager.input.onPowerSaveChanged(enabled = true)
            manager.input.onKeystroke()
            verify(exactly = 0) { pane.glowColor = any() }
            verify(exactly = 0) { pane.changeWaveformPowerSave(any()) }
            verify(exactly = 0) { pane.onWaveformKeystroke(any()) }

            assertTrue(hold.release())
            manager.updateGlow()
            manager.input.onPowerSaveChanged(enabled = false)

            verify(exactly = 0) { pane.glowColor = Color.decode("#ABCDEF") }
            verify(exactly = 1) { pane.glowColor = Color.decode("#5CCFE6") }
            verify(exactly = 1) { pane.changeWaveformPowerSave(false) }
        } finally {
            hold.release()
        }
    }

    @Test
    fun `activation already queued before a hold cannot replay after release`() {
        val manager = createManager(stubProject("queued-overlay"))
        val pane = mockk<GlowGlassPane>(relaxed = true)
        every { pane.isWaveform } returns true
        seedOverlaysMapWithMocks(manager, pane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setActiveGlow(manager)
        val listener = readActivationListener(manager)
        val frame = mockk<IdeFrame>()
        val scheduled = mutableListOf<Runnable>()
        every { SwingUtilities.invokeLater(any()) } answers { scheduled.add(firstArg<Runnable>()) }
        every { SwingUtilities.isEventDispatchThread() } returns false
        listener.applicationDeactivated(frame)
        every { SwingUtilities.isEventDispatchThread() } returns true
        val hold = manager.holdUpdates()

        assertTrue(hold.release())
        scheduled.single().run()
        verify(exactly = 0) { pane.deactivateWaveform() }
        listener.applicationDeactivated(frame)
        verify(exactly = 1) { pane.deactivateWaveform() }
    }

    @Test
    fun `transient changes are dropped without requesting a persistent refresh`() {
        val manager = createManager(stubProject("held-preview"))
        val pane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(manager, pane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setActiveGlow(manager)
        val hold = manager.holdUpdates()

        manager.input.onKeystroke()
        manager.previewPlacements(GlowPlacement.SIDE_EDGES, GlowPlacement.SIDE_EDGES)

        assertFalse(hold.release())
        verify(exactly = 0) { pane.glowPlacement = any() }
        manager.previewPlacements(GlowPlacement.SIDE_EDGES, GlowPlacement.SIDE_EDGES)
        verify(exactly = 1) { pane.glowPlacement = GlowPlacement.SIDE_EDGES }
    }

    @Test
    fun `playback resumes the same pane and animator timers without resetting visible progress`() {
        val manager = createManager(stubProject("paused-playback"))
        val pane = configuredPane(WaveformMovement.CLOCKWISE)
        var playbackNowMs = 1_000L
        pane.timeSource = { playbackNowMs }
        val animator = GlowAnimator()
        seedOverlaysMapWithMocks(manager, pane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setAnimator(manager, animator)

        EventQueue.invokeAndWait {
            try {
                pane.startFadeIn()
                pane.activateWaveform(powerSaveEnabled = false)
                animator.start(GlowAnimation.REACTIVE) { pane.animationAlpha = it }
                animator.onKeystroke()
                val fade = ownedTimer(pane, "fadeTimer")
                val waveform = ownedTimer(pane, "waveformTimer")
                val animation = ownedTimer(animator, "timer")
                val timers = listOf(fade, waveform, animation)
                fireTimer(fade)
                fireTimer(animation)
                fireTimer(waveform)
                playbackNowMs += 20
                fireTimer(waveform)
                val traceOffset = waveformAnchorOffset(pane)
                val fadeAlpha = pane.readFadeAlpha()
                val alpha = pane.animationAlpha
                val boost = animator.reactiveBoost
                assertTrue(timers.all { it.isRunning })
                val hold = manager.holdUpdates()

                hold.pausePlayback()
                hold.pausePlayback()

                assertTrue(timers.none { it.isRunning })
                assertEquals(fadeAlpha, pane.readFadeAlpha())
                assertEquals(alpha, pane.animationAlpha)
                assertEquals(boost, animator.reactiveBoost)
                assertEquals(1L, animator.frame)

                playbackNowMs += 1_000
                hold.release()

                assertTrue(timers.all { it.isRunning })
                assertSame(fade, ownedTimer(pane, "fadeTimer"))
                assertSame(waveform, ownedTimer(pane, "waveformTimer"))
                assertSame(animation, ownedTimer(animator, "timer"))
                fireTimer(waveform)
                assertEquals(traceOffset, waveformAnchorOffset(pane))
                fireTimer(animation)
                assertEquals(2L, animator.frame)
                assertTrue(animator.reactiveBoost in 0f..<boost)
            } finally {
                pane.stopAnimation()
                manager.dispose()
            }
        }
    }

    @Test
    fun `route playback resumes after a hold without reviving replaced pane timers`() {
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("paused-route")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        EventQueue.invokeAndWait {
            try {
                manager.updateGlow()
                scheduleGraphRefresh(manager)
                val pane = readGlassPane(manager, "Editor")
                val previousFade = ownedTimer(pane, "fadeTimer")
                val stoppedFade = ownedTimer(readGlassPane(manager, "Commit"), "fadeTimer")
                stoppedFade.stop()
                val routeTimer = ownedTimer(readRouteController(manager), "timer")
                val layoutTimer = ownedTimer(readRouteController(manager), "layoutTimer")
                assertTrue(routeTimer.isRunning && layoutTimer.isRunning && previousFade.isRunning)
                val coordinator = requireNotNull(readRouteCoordinator(manager))
                coordinator.handle(RouteEvent.Tick(1_000))
                coordinator.handle(RouteEvent.Tick(1_020))
                val routeBeforeHold = coordinator.snapshot
                assertTrue(routeBeforeHold.distanceOnLeg > 0f)
                val hold = manager.holdUpdates()

                hold.pausePlayback()
                assertFalse(routeTimer.isRunning || layoutTimer.isRunning || previousFade.isRunning)
                pane.startFadeOut()
                val replacement = ownedTimer(pane, "fadeTimer")
                hold.release()

                assertTrue(routeTimer.isRunning && layoutTimer.isRunning && replacement.isRunning)
                assertFalse(previousFade.isRunning)
                assertFalse(stoppedFade.isRunning)
                assertSame(replacement, ownedTimer(pane, "fadeTimer"))
                coordinator.handle(RouteEvent.Tick(2_020))
                assertEquals(routeBeforeHold, coordinator.snapshot)
            } finally {
                manager.dispose()
                stopOverlayAnimations(manager)
            }
        }
    }

    @Test
    fun `focus handoff deactivates old waveform and activates only the new overlay`() {
        state.glowShape = GlowShape.WAVEFORM.name
        val project = stubProject("focus-project")
        val manager = createManager(project)
        val old = mockk<GlowGlassPane>(relaxed = true)
        val new = mockk<GlowGlassPane>(relaxed = true)
        every { old.isWaveform } returns true
        every { new.isWaveform } returns true
        seedOverlaysMapWithMocks(manager, old, mockk(relaxed = true), mockk(relaxed = true), key = "old")
        seedOverlaysMapWithMocks(manager, new, mockk(relaxed = true), mockk(relaxed = true), key = "new")

        invokeMoveGlowFocus(manager)

        verify(exactly = 1) { old.deactivateWaveform() }
        verify(exactly = 1) { new.activateWaveform(powerSaveEnabled = false) }
        verify(exactly = 0) { old.activateWaveform(any()) }
        verify(exactly = 1) { old.startFadeOut() }
        verify(exactly = 1) { new.startFadeIn() }
    }

    @Test
    fun `chaotic movement owns one central timer and disables pane timers`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-route-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)

            assertNotNull(readRouteCoordinator(manager))
            assertEquals(1, routeTimerCount(manager))
            assertFalse(readGlassPane(manager, "Editor").hasWaveformTimer())
            assertFalse(readGlassPane(manager, "Commit").hasWaveformTimer())
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `entering chaotic routing restores full animation alpha`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-animation-alpha-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val editor = readGlassPane(manager, "Editor")
        val commit = readGlassPane(manager, "Commit")
        editor.animationAlpha = 0.25f
        commit.animationAlpha = 0.5f

        try {
            manager.updateGlow()

            assertEquals(1f, editor.animationAlpha)
            assertEquals(1f, commit.animationAlpha)
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `chaotic route graph uses screen coordinates and filters unavailable islands`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-graph-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)

            val graph = requireNotNull(readRouteGraph(manager))
            val commitTrack = graph.surfaces.getValue("Commit").track
            assertTrue(commitTrack.samples.minOf { sample -> sample.x } >= 408f)

            val commitHost = readOverlayHost(manager, "Commit")
            every { commitHost.isShowing } returns false
            rebuildRouteGraph(manager)
            assertFalse(requireNotNull(readRouteGraph(manager)).surfaces.containsKey("Commit"))

            val editorHost = readOverlayHost(manager, "Editor")
            every { editorHost.isShowing } returns false
            rebuildRouteGraph(manager)
            assertTrue(requireNotNull(readRouteGraph(manager)).surfaces.isEmpty())
            assertEquals(0, routeTimerCount(manager))
            assertTrue(readRouteLayers(manager).isEmpty())

            every { editorHost.isShowing } returns true
            every { commitHost.isShowing } returns true
            state.glowGit = false
            rebuildRouteGraph(manager)
            assertFalse(requireNotNull(readRouteGraph(manager)).surfaces.containsKey("Commit"))
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `chaotic mode keeps every enabled island base visible`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-base-visibility-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)

            val editor = readGlassPane(manager, "Editor")
            val commit = readGlassPane(manager, "Commit")
            editor.advanceFade()
            commit.advanceFade()

            assertTrue(editor.readFadeAlpha() > 0f)
            assertTrue(commit.readFadeAlpha() > 0f)
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `chaotic handoff keeps island base opacity stable`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        state.waveformLoopSeconds = 1.5f
        val project = stubProject("chaotic-handoff-opacity-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)

            val editor = readGlassPane(manager, "Editor")
            val commit = readGlassPane(manager, "Commit")
            editor.setFadeAlpha(1f)
            commit.setFadeAlpha(1f)
            val initialSurface = readRouteState(manager).currentSurfaceId
            val controller = readRouteController(manager)
            stopRouteTimer(manager)
            assertTrue(controller.handle(RouteEvent.Tick(0L)))

            var surfaceChanged = false
            for (tick in 1L..100L) {
                assertTrue(controller.handle(RouteEvent.Tick(tick * 100L)))
                editor.advanceFade()
                commit.advanceFade()
                assertEquals(1f, editor.readFadeAlpha(), 0.001f)
                assertEquals(1f, commit.readFadeAlpha(), 0.001f)
                if (readRouteState(manager).currentSurfaceId != initialSurface) {
                    surfaceChanged = true
                    break
                }
            }

            assertTrue(surfaceChanged, "Expected the chaotic route to hand off between islands")
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `Power Save suspends and resumes the central chaotic timer`() {
        withRunningChaoticTimer("chaotic-power-save-project") { manager ->
            manager.input.onKeystroke()
            manager.input.onPowerSaveChanged(enabled = true)

            assertEquals(0, routeTimerCount(manager))
            assertFalse(readGlassPane(manager, "Editor").hasWaveformTimer())
            assertFalse(readGlassPane(manager, "Commit").hasWaveformTimer())

            manager.input.onPowerSaveChanged(enabled = false)
            assertEquals(1, routeTimerCount(manager))
        }
    }

    @Test
    fun `global application activation suspends and resumes the central chaotic timer`() {
        val frame = mockk<IdeFrame>()
        every { frame.project } returns stubProject("other-project")

        withRunningChaoticTimer("chaotic-application-project") { manager ->
            val listener = readActivationListener(manager)

            listener.applicationDeactivated(frame)
            assertEquals(0, routeTimerCount(manager))

            listener.applicationActivated(frame)
            assertEquals(1, routeTimerCount(manager))
        }
    }

    private fun withRunningChaoticTimer(
        projectName: String,
        exercise: (GlowOverlayManager) -> Unit,
    ) {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject(projectName)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        val manager = createManager(project)
        try {
            // SwingUtilities is mocked in this fixture. The real timer still fires on the event queue.
            EventQueue.invokeAndWait {
                try {
                    seedRouteOverlays(manager, project)
                    markManagerWarm(manager)
                    manager.updateGlow()
                    rebuildRouteGraph(manager)
                    assertEquals(1, routeTimerCount(manager))
                    assertTrue(EventQueue.isDispatchThread(), "Timer lifecycle checks must run on the Swing EDT")
                    exercise(manager)
                } finally {
                    manager.dispose()
                }
            }
        } finally {
            // From the test thread this waits behind the removal queued by dispose, even if an assertion failed.
            stopOverlayAnimations(manager)
        }
        assertTrue(readOverlaysMap(manager).isEmpty(), "Dispose must remove the overlays before mock cleanup")
    }

    @Test
    fun `chaotic route starts suspended while the application is inactive`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("inactive-chaotic-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { mockApplication.isActive } returns false

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)

            assertEquals(0, routeTimerCount(manager))
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `late overlay joins active chaotic route mode`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("late-chaotic-overlay-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)

            invokeAttachOverlay(manager, LATE_OVERLAY_KEY, attachableHost())

            assertTrue(lateOverlayPane(manager).hasRouteMode())
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `leaving chaotic movement restores active and inactive fades`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-exit-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        setActiveGlow(manager, "Editor")
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)
            val editor = readGlassPane(manager, "Editor")
            val commit = readGlassPane(manager, "Commit")
            editor.stopAnimation()
            commit.stopAnimation()
            editor.setFadeAlpha(0.5f)
            commit.setFadeAlpha(0.5f)

            state.waveformDirection = WaveformMovement.CLOCKWISE.name
            manager.updateGlow()

            editor.advanceFade()
            commit.advanceFade()
            assertTrue(editor.readFadeAlpha() > 0.5f)
            assertTrue(commit.readFadeAlpha() < 0.5f)
            assertFalse(editor.hasRouteMode())
            assertFalse(commit.hasRouteMode())
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `terminal route failure releases routing and restores pane focus`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-failure-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        setActiveGlow(manager, "Editor")
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val layeredPane = readEditorLayer(manager)
        every { layeredPane.add(any<java.awt.Component>()) } throws RuntimeException("route layer failure")
        val editor = readGlassPane(manager, "Editor")
        val commit = readGlassPane(manager, "Commit")
        editor.setFadeAlpha(0.5f)
        commit.setFadeAlpha(0.5f)

        try {
            manager.updateGlow()

            assertNull(readRouteCoordinator(manager))
            assertEquals(0, routeTimerCount(manager))
            assertFalse(editor.hasRouteMode())
            assertFalse(commit.hasRouteMode())
            editor.advanceFade()
            commit.advanceFade()
            assertTrue(editor.readFadeAlpha() > 0.5f)
            assertTrue(commit.readFadeAlpha() < 0.5f)
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `entering chaotic movement fades an unavailable overlay out`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-entry-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        setActiveGlow(manager, "Commit")
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val commitHost = readOverlayHost(manager, "Commit")
        every { commitHost.isShowing } returns false
        val commit = readGlassPane(manager, "Commit")
        commit.setFadeAlpha(1f)

        try {
            manager.updateGlow()
            commit.advanceFade()

            assertTrue(commit.readFadeAlpha() < 1f)
            assertTrue(commit.hasRouteMode())
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `failed connector stays excluded after a graph rebuild`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-bridge-failure-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        try {
            manager.updateGlow()
            rebuildRouteGraph(manager)
            val connectorId =
                requireNotNull(
                    requireNotNull(readRouteGraph(manager))
                        .connectors
                        .values
                        .flatten()
                        .firstOrNull(),
                ).id

            recordBridgeFailure(manager, connectorId)
            assertTrue(
                requireNotNull(readRouteGraph(manager))
                    .connectors
                    .values
                    .flatten()
                    .none { connector -> connector.id == connectorId },
            )
            rebuildRouteGraph(manager)

            assertTrue(
                requireNotNull(readRouteGraph(manager))
                    .connectors
                    .values
                    .flatten()
                    .none { connector -> connector.id == connectorId },
            )
        } finally {
            manager.dispose()
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `route graph refresh is debounced and disposal clears route resources`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-disposal-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        manager.updateGlow()
        rebuildRouteGraph(manager)
        scheduleGraphRefresh(manager)
        val layoutTimer = requireNotNull(readLayoutTimer(manager))
        scheduleGraphRefresh(manager)

        assertSame(layoutTimer, readLayoutTimer(manager))
        assertFalse(layoutTimer.isRepeats)
        assertEquals(80, layoutTimer.delay)
        assertEquals(1, readRouteLayers(manager).size)

        manager.dispose()

        assertNull(readRouteCoordinator(manager))
        assertEquals(0, routeTimerCount(manager))
        assertNull(readLayoutTimer(manager))
        assertTrue(readRouteLayers(manager).isEmpty())
        assertTrue(readRouteBridges(manager).isEmpty())
        stopOverlayAnimations(manager)
    }

    @Test
    fun `a scheduled layout refresh leaves the route intact until its hold settles`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("held-layout")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        EventQueue.invokeAndWait {
            try {
                manager.updateGlow()
                val current = requireNotNull(readRouteGraph(manager))
                assertTrue("Commit" in current.surfaces)
                scheduleGraphRefresh(manager)
                val timer = requireNotNull(readLayoutTimer(manager))
                timer.stop()
                val event = ActionEvent(timer, ActionEvent.ACTION_PERFORMED, null)
                val refresh = { timer.actionListeners.single().actionPerformed(event) }
                val hold = manager.holdUpdates()
                state.glowGit = false

                refresh()
                assertSame(current, readRouteGraph(manager))
                assertTrue(hold.release())

                refresh()
                assertFalse("Commit" in requireNotNull(readRouteGraph(manager)).surfaces)
            } finally {
                manager.dispose()
                stopOverlayAnimations(manager)
            }
        }
    }

    @Test
    fun `focus changes do not reroute an active chaotic waveform`() {
        state.glowEnabled = true
        state.glowEditor = true
        state.glowGit = true
        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformDirection = WaveformMovement.CHAOTIC.name
        val project = stubProject("chaotic-focus-project")
        val manager = createManager(project)
        seedRouteOverlays(manager, project)
        markManagerWarm(manager)
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        EventQueue.invokeAndWait {
            try {
                manager.updateGlow()
                rebuildRouteGraph(manager)
                val controller = readRouteController(manager)
                assertTrue(controller.handle(RouteEvent.Tick(0L)))
                assertTrue(controller.handle(RouteEvent.Tick(100L)))
                val before = readRouteState(manager)
                assertTrue(before.distanceOnLeg > 0f)

                invokeMoveGlowFocus(manager, from = "Editor", to = "Commit")

                assertSameRoutePosition(before, readRouteState(manager))
            } finally {
                manager.dispose()
                stopOverlayAnimations(manager)
            }
        }
    }

    @Test
    fun `fixed movement retains active pane focus handoff`() {
        state.waveformDirection = WaveformMovement.CLOCKWISE.name
        val manager = createManager(stubProject("fixed-focus-project"))
        val editor = configuredPane(WaveformMovement.CLOCKWISE)
        val commit = configuredPane(WaveformMovement.CLOCKWISE)
        seedOverlaysMapWithMocks(manager, editor, mockk(relaxed = true), mockk(relaxed = true), "Editor")
        seedOverlaysMapWithMocks(manager, commit, mockk(relaxed = true), mockk(relaxed = true), "Commit")
        markManagerWarm(manager)

        try {
            invokeMoveGlowFocus(manager, from = "Editor", to = "Commit")

            assertFalse(readGlassPane(manager, "Editor").hasWaveformTimer())
            assertTrue(readGlassPane(manager, "Commit").hasWaveformTimer())
            assertNull(readRouteCoordinator(manager))
        } finally {
            stopOverlayAnimations(manager)
        }
    }

    @Test
    fun `application focus changes freeze and resume every active waveform`() {
        state.glowShape = GlowShape.WAVEFORM.name
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } just Runs
        val project = stubProject("application-focus-project")
        val manager = createManager(project)
        val projectBus = mockk<MessageBus>()
        val projectConnection = mockk<MessageBusConnection>(relaxed = true)
        every { project.messageBus } returns projectBus
        every { projectBus.connect(any<Disposable>()) } returns projectConnection
        val applicationBus = mockk<MessageBus>()
        val applicationConnection = mockk<MessageBusConnection>(relaxed = true)
        every { mockApplication.messageBus } returns applicationBus
        every { applicationBus.connect(manager) } returns applicationConnection
        val activationListener = slot<ApplicationActivationListener>()
        every {
            applicationConnection.subscribe(
                eq(ApplicationActivationListener.TOPIC),
                capture(activationListener),
            )
        } just Runs
        every { mockApplication.getService(KeystrokeHub::class.java) } returns mockk(relaxed = true)
        val pane = mockk<GlowGlassPane>(relaxed = true)
        every { pane.isWaveform } returns true
        seedOverlaysMapWithMocks(manager, pane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setActiveGlow(manager)
        val matchingFrame = mockk<IdeFrame>()
        every { matchingFrame.project } returns project

        manager.initialize()
        activationListener.captured.applicationDeactivated(matchingFrame)
        activationListener.captured.applicationActivated(matchingFrame)

        verify(exactly = 1) { pane.deactivateWaveform() }
        verify(exactly = 1) { pane.activateWaveform(powerSaveEnabled = false) }

        val otherFrame = mockk<IdeFrame>()
        every { otherFrame.project } returns stubProject("other-project")
        activationListener.captured.applicationDeactivated(otherFrame)
        activationListener.captured.applicationActivated(otherFrame)
        verify(exactly = 2) { pane.deactivateWaveform() }
        verify(exactly = 2) { pane.activateWaveform(powerSaveEnabled = false) }

        val solidPane = mockk<GlowGlassPane>(relaxed = true)
        every { solidPane.isWaveform } returns false
        seedOverlaysMapWithMocks(manager, solidPane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        activationListener.captured.applicationDeactivated(matchingFrame)
        activationListener.captured.applicationActivated(matchingFrame)
        verify(exactly = 0) { solidPane.deactivateWaveform() }
        verify(exactly = 0) { solidPane.activateWaveform(any()) }
    }

    @Test
    fun `waveform overlay expands outward while solid bounds stay unchanged`() {
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        val project = stubProject("bounds-project")
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val geometryListeners = mutableListOf<ComponentListener>()
        every { host.addComponentListener(capture(geometryListeners)) } just Runs
        val rootPane = mockk<javax.swing.JRootPane>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        every { host.width } returns 120
        every { host.height } returns 80
        every { host.isShowing } returns true
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(50, 40)

        val solidManager = createManager(project)
        invokeAttachOverlay(solidManager, "solid", host)
        assertEquals(Rectangle(50, 40, 120, 80), readGlassPane(solidManager, "solid").bounds)

        state.glowShape = GlowShape.WAVEFORM.name
        state.waveformAmplitude = 10
        val waveformManager = createManager(project)
        invokeAttachOverlay(waveformManager, "waveform", host)
        val margin = WaveformPainter.marginFor(10, state.getWidthForStyle(GlowStyle.SOFT)).toInt()
        assertEquals(
            Rectangle(50 - margin, 40 - margin, 120 + margin * 2, 80 + margin * 2),
            readGlassPane(waveformManager, "waveform").bounds,
        )

        val listener = geometryListeners.first()
        val solidPane = readGlassPane(solidManager, "solid")
        val resize = ComponentEvent(host, ComponentEvent.COMPONENT_RESIZED)
        val hold = solidManager.holdUpdates()
        every { host.width } returns 140
        listener.componentResized(resize)
        assertEquals(120, solidPane.width)
        assertTrue(hold.release())
        listener.componentResized(resize)
        assertEquals(140, solidPane.width)
    }

    @Test
    fun `accepted attachment settles its bounds and inherits existing focus after release`() {
        val root = javax.swing.JRootPane()
        val host =
            object : JPanel() {
                var showing = false

                override fun isShowing(): Boolean = showing
            }
        root.contentPane.add(host)
        host.setBounds(7, 9, 180, 90)
        state.glowAnimation = GlowAnimation.NONE.name
        val manager = createManager(stubProject("accepted-attachment"))
        val oldPane = mockk<GlowGlassPane>(relaxed = true)
        var focusDepartures = 0
        every { oldPane.startFadeOut() } answers { focusDepartures++ }
        seedOverlaysMapWithMocks(manager, oldPane, mockk(relaxed = true), mockk(relaxed = true), key = "existing")
        setActiveGlow(manager, "existing")
        val hold = manager.holdUpdates()
        val appearance = GlowGlassPane(Color.CYAN, GlowStyle.SOFT, 60, 4).captureAppearance()
        val attachment = hold.prepareAttachment(GlowOverlayAddition("Terminal", host, appearance))
        val newPane = attachment.entry.glassPane
        try {
            attachment.apply()
            assertEquals(Rectangle(), newPane.bounds)

            val focusManager = mockk<KeyboardFocusManager>(relaxed = true)
            mockkStatic(KeyboardFocusManager::class)
            every { KeyboardFocusManager.getCurrentKeyboardFocusManager() } returns focusManager
            every { focusManager.permanentFocusOwner } returns host
            val scheduled = mutableListOf<Runnable>()
            every { SwingUtilities.invokeLater(any()) } answers { scheduled += firstArg<Runnable>() }
            attachment.accept()
            assertTrue(scheduled.isEmpty(), "The hold still owns playback and layout")

            host.showing = true
            hold.release()
            scheduled.toList().forEach(Runnable::run)

            assertEquals(1 to Rectangle(7, 9, 180, 90), focusDepartures to newPane.bounds)
        } finally {
            newPane.stopAnimation()
            manager.dispose()
        }
    }

    @Test
    fun `editor attach reports missing tab hierarchy only after settling`() {
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val scheduled = mutableListOf<Runnable>()
        every { SwingUtilities.invokeLater(any()) } answers { scheduled += firstArg<Runnable>() }
        val project = stubProject("settling-editor-project")
        val editorManager = mockk<FileEditorManager>()
        mockkStatic(FileEditorManager::class)
        every { FileEditorManager.getInstance(project) } returns editorManager
        every { editorManager.selectedEditor } returns mockk()
        val host = SettlingEditorHost().apply { setSize(800, 600) }
        val rootPane = mockk<javax.swing.JRootPane>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(0, 0)
        val warnings = mutableListOf<String>()
        val processor =
            object : LoggedErrorProcessor() {
                override fun processWarn(
                    category: String,
                    message: String,
                    throwable: Throwable?,
                ): Boolean {
                    if (category.contains("EditorTabGeometry")) warnings += message
                    return false
                }
            }

        LoggedErrorProcessor.executeWith<RuntimeException>(processor) {
            invokeAttachOverlay(createManager(project), "settling-editor", host, isEditorOverlay = true)
            assertTrue(warnings.isEmpty(), "initial fallback must remain silent: $warnings")
            assertEquals(1, scheduled.size)

            scheduled.removeAt(0).run()
            assertTrue(warnings.isEmpty(), "first post-layout correction must remain silent: $warnings")
            assertEquals(1, scheduled.size)

            scheduled.removeAt(0).run()
            assertEquals(1, warnings.size, "settled fallback must retain one actionable warning")
        }
    }

    @Test
    fun `editor settling stops after manager disposal`() {
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        val scheduled = mutableListOf<Runnable>()
        every { SwingUtilities.invokeLater(any()) } answers { scheduled += firstArg<Runnable>() }
        val project = stubProject("disposed-settling-project")
        val editorManager = mockk<FileEditorManager>()
        mockkStatic(FileEditorManager::class)
        every { FileEditorManager.getInstance(project) } returns editorManager
        every { editorManager.selectedEditor } returns mockk()
        val host = SettlingEditorHost().apply { setSize(800, 600) }
        val rootPane = mockk<javax.swing.JRootPane>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(0, 0)
        val manager = createManager(project)

        invokeAttachOverlay(manager, "disposed-settling-editor", host, isEditorOverlay = true)
        assertEquals(1, scheduled.size)

        scheduled.removeAt(0).run()
        assertEquals(1, scheduled.size)
        manager.dispose()

        scheduled.removeAt(0).run()

        verify(exactly = 2) { SwingUtilities.convertPoint(host, 0, 0, layeredPane) }
    }

    @Test
    fun `waveform directs clipped edges inward and clears them when space returns`() {
        val project = stubProject("clipped-waveform-project")
        val manager = createManager(project)
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        val pane =
            GlowGlassPane(
                glowColor = Color(0x5CCFE6),
                glowStyle = GlowStyle.SHARP_NEON,
                glowIntensity = 100,
                glowWidth = 4,
            )
        pane.configureWaveform(GlowShape.WAVEFORM, WaveformConfig(amplitude = 24))
        every { host.isShowing } returns true
        every { host.width } returns 120
        every { host.height } returns 80
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(0, 0)
        every { layeredPane.visibleRect } returns Rectangle(0, 0, 120, 80)

        invokeUpdateOverlayBounds(manager, pane, host, layeredPane)

        assertEquals(WaveformEdge.entries.toSet(), pane.waveformInwardEdges)

        every { layeredPane.visibleRect } returns Rectangle(0, 0, 240, 200)
        val singletonCases =
            mapOf(
                WaveformEdge.TOP to Point(60, 0),
                WaveformEdge.RIGHT to Point(120, 60),
                WaveformEdge.BOTTOM to Point(60, 120),
                WaveformEdge.LEFT to Point(0, 60),
            )
        for (edge in singletonCases.keys) {
            every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns singletonCases.getValue(edge)
            invokeUpdateOverlayBounds(manager, pane, host, layeredPane)
            assertEquals(setOf(edge), pane.waveformInwardEdges)
        }

        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(60, 60)
        invokeUpdateOverlayBounds(manager, pane, host, layeredPane)

        assertTrue(pane.waveformInwardEdges.isEmpty())
    }

    @Test
    fun `existing editor overlay refreshes top spans when editor selection changes`() {
        val project = stubProject("editor-tab-geometry-project")
        val manager = createManager(project)
        val editorManager = mockk<FileEditorManager>()
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        val pane =
            GlowGlassPane(
                glowColor = Color(0x5CCFE6),
                glowStyle = GlowStyle.SOFT,
                glowIntensity = 80,
                glowWidth = 4,
                isEditorOverlay = true,
            )
        pane.configureWaveform(GlowShape.WAVEFORM, WaveformConfig())
        mockkStatic(FileEditorManager::class)
        every { FileEditorManager.getInstance(project) } returns editorManager
        every { editorManager.selectedEditor } returns mockk()
        every { host.isShowing } returns true
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(10, 20)
        mockkObject(EditorTabGeometry)
        every { EditorTabGeometry.editorOverlayGeometry(host, any()) } returns
            EditorOverlayGeometry(Rectangle(0, 28, 120, 80), listOf(0..72))
        seedOverlaysMapWithMocks(manager, pane, host, layeredPane, key = "Editor")

        invokeAttachEditorOverlayIfNeeded(manager)

        assertEquals(listOf(0..72), pane.waveformTopSpans)
    }

    @Test
    fun `empty editor attaches`() {
        state.glowEditor = true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } answers { firstArg<Runnable>().run() }

        val project = stubProject("empty-editor-project")
        val manager = createManager(project)
        val extendedManager = mockk<FileEditorManagerEx>()
        val editorRoot = mockk<javax.swing.JComponent>()
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val rootPane = mockk<javax.swing.JRootPane>()
        val layeredPane = mockk<JLayeredPane>(relaxed = true)

        mockkStatic(FileEditorManager::class)
        mockkStatic(FileEditorManagerEx::class)
        mockkObject(ComponentHierarchyUtils)
        every { FileEditorManager.getInstance(project) } returns extendedManager
        every { extendedManager.selectedEditor } returns null
        every { FileEditorManagerEx.getInstanceEx(project) } returns extendedManager
        every { extendedManager.component } returns editorRoot
        every { ComponentHierarchyUtils.findEditorHost(editorRoot) } returns host
        every { host.width } returns 320
        every { host.height } returns 240
        every { host.isShowing } returns true
        every { host.isDisplayable } returns true
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(0, 0)
        val warnings = mutableListOf<String>()
        val processor =
            object : LoggedErrorProcessor() {
                override fun processWarn(
                    category: String,
                    message: String,
                    throwable: Throwable?,
                ): Boolean {
                    if (category.contains("EditorTabGeometry")) warnings += message
                    return false
                }
            }

        LoggedErrorProcessor.executeWith<RuntimeException>(processor) {
            invokeAttachEditorOverlayIfNeeded(manager)
        }

        assertTrue(readOverlaysMap(manager).containsKey("Editor"))
        assertTrue(warnings.isEmpty(), "an empty editor has no tab hierarchy to warn about: $warnings")
    }

    @Test
    fun `selected editor wins`() {
        state.glowEditor = true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } answers { firstArg<Runnable>().run() }

        val project = stubProject("selected-editor-project")
        val manager = createManager(project)
        val extendedManager = mockk<FileEditorManagerEx>()
        val selectedEditor = mockk<FileEditor>()
        val selectedRoot = mockk<javax.swing.JComponent>()
        val mainRoot = mockk<javax.swing.JComponent>()
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val rootPane = mockk<javax.swing.JRootPane>()
        val layeredPane = mockk<JLayeredPane>(relaxed = true)

        mockkStatic(FileEditorManager::class)
        mockkStatic(FileEditorManagerEx::class)
        mockkObject(ComponentHierarchyUtils)
        every { FileEditorManager.getInstance(project) } returns extendedManager
        every { extendedManager.selectedEditor } returns selectedEditor
        every { selectedEditor.component } returns selectedRoot
        every { FileEditorManagerEx.getInstanceEx(project) } returns extendedManager
        every { extendedManager.component } returns mainRoot
        every { ComponentHierarchyUtils.findEditorHost(selectedRoot) } returns host
        every { ComponentHierarchyUtils.findEditorHost(mainRoot) } returns host
        every { host.width } returns 320
        every { host.height } returns 240
        every { host.isShowing } returns true
        every { host.isDisplayable } returns true
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(0, 0)

        invokeAttachEditorOverlayIfNeeded(manager)

        verify(exactly = 1) { ComponentHierarchyUtils.findEditorHost(selectedRoot) }
        verify(exactly = 0) { ComponentHierarchyUtils.findEditorHost(mainRoot) }
    }

    @Test
    fun `updateGlow continues to paint when AyuVariant isAyuActive is true`() {
        // Sanity: when the user IS on Ayu, the guard does NOT short-circuit and
        // the rest of the method runs. We only assert the guard didn't dispose —
        // overlay attachment requires a live Swing tree which is out of scope
        // for this unit test.
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE

        val project = stubProject("test-project")
        val manager = createManager(project)
        markManagerWarm(manager)

        // Seed the overlays map with a sentinel so we can prove the guard did
        // NOT dispose. If updateGlow walked the disposal path, the sentinel
        // would be cleared.
        val sentinelKey = "GUARD_SENTINEL"
        seedOverlaysMap(manager, sentinelKey)

        manager.updateGlow()

        val overlaysAfter = readOverlaysMap(manager)
        assertFalse(
            overlaysAfter.isEmpty() && !overlaysAfter.containsKey(sentinelKey),
            "updateGlow with isAyuActive=true MUST NOT dispose pre-existing overlays",
        )
    }

    @Test
    fun `updateGlow continues to paint when external context is active`() {
        state.externalThemeEnhancementsEnabled = true
        state.externalThemeGlowEnabled = true
        every { AyuVariant.isAyuActive() } returns false
        every { AyuVariant.detect() } returns null

        val project = stubProject("external-theme-project")
        val manager = createManager(project)
        markManagerWarm(manager)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(
            manager,
            glassPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
        )

        accent = AccentHex.require("#AABBCC")
        manager.updateGlow()

        assertFalse(
            readOverlaysMap(manager).isEmpty(),
            "updateGlow with external accent context MUST NOT dispose pre-existing overlays",
        )
        verify(exactly = 1) { glassPane.glowColor = Color.decode("#AABBCC") }
    }

    @Test
    fun `updateGlow disposes external overlays when external glow inheritance is disabled`() {
        state.externalThemeEnhancementsEnabled = true
        state.externalThemeGlowEnabled = false
        every { AyuVariant.isAyuActive() } returns false
        every { AyuVariant.detect() } returns null

        val project = stubProject("external-theme-project")
        val manager = createManager(project)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(
            manager,
            glassPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
        )

        manager.updateGlow()

        assertTrue(
            readOverlaysMap(manager).isEmpty(),
            "External Glow permission OFF must dispose overlays instead of painting inherited glow",
        )
        verify(exactly = 0) { glassPane.glowColor = any() }
    }

    @Test
    fun `updateGlow pushes per-surface placement onto live overlays`() {
        // Changing placement in Settings must restyle live overlays through the
        // normal updateGlow path: the editor overlay picks the editor placement,
        // every other overlay picks the tool-window placement.
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        state.glowEditorPlacement = GlowPlacement.SIDE_EDGES.name
        state.glowToolWindowPlacement = GlowPlacement.ISLAND.name

        val project = stubProject("placement-project")
        val manager = createManager(project)
        markManagerWarm(manager)
        val editorPane = mockk<GlowGlassPane>(relaxed = true)
        val toolWindowPane = mockk<GlowGlassPane>(relaxed = true)
        every { editorPane.isEditorOverlay } returns true
        every { toolWindowPane.isEditorOverlay } returns false
        seedOverlaysMapWithMocks(
            manager,
            editorPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
            key = "Editor",
        )
        seedOverlaysMapWithMocks(
            manager,
            toolWindowPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
        )

        manager.updateGlow()

        verify(exactly = 1) { editorPane.glowPlacement = GlowPlacement.SIDE_EDGES }
        verify(exactly = 1) { toolWindowPane.glowPlacement = GlowPlacement.ISLAND }
        verify(exactly = 0) { editorPane.glowPlacement = GlowPlacement.ISLAND }
        verify(exactly = 0) { toolWindowPane.glowPlacement = GlowPlacement.SIDE_EDGES }
    }

    @Test
    fun `preview placements restyle live overlays and revert re-reads state`() {
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        state.glowEditorPlacement = GlowPlacement.ISLAND.name
        state.glowToolWindowPlacement = GlowPlacement.SIDE_EDGES.name

        val project = stubProject("preview-project")
        val manager = createManager(project)
        val editorPane = mockk<GlowGlassPane>(relaxed = true)
        val toolWindowPane = mockk<GlowGlassPane>(relaxed = true)
        every { editorPane.isEditorOverlay } returns true
        every { toolWindowPane.isEditorOverlay } returns false
        seedOverlaysMapWithMocks(
            manager,
            editorPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
            key = "editor-with-nonstandard-key",
        )
        seedOverlaysMapWithMocks(
            manager,
            toolWindowPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
            key = "Editor",
        )

        manager.previewPlacements(GlowPlacement.SIDE_EDGES, GlowPlacement.ISLAND)
        verify(exactly = 1) { editorPane.glowPlacement = GlowPlacement.SIDE_EDGES }
        verify(exactly = 1) { toolWindowPane.glowPlacement = GlowPlacement.ISLAND }

        manager.previewPlacements(null, null)
        verify(exactly = 1) { editorPane.glowPlacement = GlowPlacement.ISLAND }
        verify(exactly = 1) { toolWindowPane.glowPlacement = GlowPlacement.SIDE_EDGES }
    }

    @Test
    fun `updateGlow paints clean last applied accent instead of project resolver`() {
        // Glow follows the app-global chrome color that was actually painted.
        // A background project may resolve to a different override, but its
        // status bar was already repainted with the last clean apply payload.
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        state.lastAppliedAccentHex = "#5CCFE6"
        state.lastApplyOk = true

        val project = stubProject("background-project")
        val manager = createManager(project)
        markManagerWarm(manager)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(
            manager,
            glassPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
        )

        manager.updateGlow()

        verify(exactly = 1) { glassPane.glowColor = Color.decode("#5CCFE6") }
        verify(exactly = 0) { glassPane.glowColor = Color.decode("#FFCC66") }
    }

    @Test
    fun `attachOverlay seeds clean last applied accent instead of project resolver`() {
        // Late-created overlays must match the already-painted status bar even
        // if this project's resolver would choose a different override. This is
        // the startup/late-attach path that does not receive a fresh topic
        // payload after the overlay exists.
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        state.lastAppliedAccentHex = "#5CCFE6"
        state.lastApplyOk = true

        val project = stubProject("late-overlay-project")
        val manager = createManager(project)
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val rootPane = mockk<javax.swing.JRootPane>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        every { host.width } returns 120
        every { host.height } returns 80
        every { host.isShowing } returns true
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(0, 0)

        invokeAttachOverlay(manager, LATE_OVERLAY_KEY, host)

        assertEquals(
            Color.decode("#5CCFE6"),
            lateOverlayPane(manager).glowColor,
            "new overlays must seed from the clean app-global applied accent, not the project resolver",
        )
    }

    @Test
    fun `attachOverlay skips external overlays when external glow inheritance is disabled`() {
        state.externalThemeEnhancementsEnabled = true
        state.externalThemeGlowEnabled = false
        every { AyuVariant.detect() } returns null
        every { SwingUtilities.invokeLater(any()) } answers { firstArg<Runnable>().run() }

        val project = stubProject("external-late-overlay-project")
        val manager = createManager(project)
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val rootPane = mockk<javax.swing.JRootPane>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        every { host.width } returns 120
        every { host.height } returns 80
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane

        invokeAttachOverlay(manager, "ExternalLateOverlay", host)

        assertTrue(
            readOverlaysMap(manager).isEmpty(),
            "External Glow permission OFF must prevent late attach events from recreating overlays",
        )
    }

    @Test
    fun `AccentChangedTopic event uses applied accent payload for matching project`() {
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } just Runs

        val project = stubProject("focused-project")
        val messageBus = mockk<MessageBus>()
        val connection = mockk<MessageBusConnection>(relaxed = true)
        val accentListenerSlot = slot<AccentChangeListener>()
        every { project.messageBus } returns messageBus
        every { messageBus.connect(any<Disposable>()) } returns connection
        every {
            connection.subscribe(eq(AccentChangedTopic.TOPIC), capture(accentListenerSlot))
        } just Runs

        val manager = createManager(project)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(
            manager,
            glassPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
        )

        manager.initialize()

        assertTrue(
            accentListenerSlot.isCaptured,
            "GlowOverlayManager must subscribe to AccentChangedTopic so chrome-only accent refreshes recolor glow",
        )

        accentListenerSlot.captured.accentChanged(
            project,
            AccentHex.unsafeOf("#5CCFE6"),
            AccentResolver.Source.GLOBAL,
        )

        verify(exactly = 1) { glassPane.glowColor = Color.decode("#5CCFE6") }
        verify(exactly = 0) { glassPane.glowColor = Color.decode("#FFCC66") }
    }

    @Test
    fun `AccentChangedTopic event ignores a different project`() {
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } just Runs

        val project = stubProject("focused-project")
        val otherProject = stubProject("other-project")
        val messageBus = mockk<MessageBus>()
        val connection = mockk<MessageBusConnection>(relaxed = true)
        val accentListenerSlot = slot<AccentChangeListener>()
        every { project.messageBus } returns messageBus
        every { messageBus.connect(any<Disposable>()) } returns connection
        every {
            connection.subscribe(eq(AccentChangedTopic.TOPIC), capture(accentListenerSlot))
        } just Runs

        val manager = createManager(project)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(
            manager,
            glassPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
        )

        manager.initialize()

        assertTrue(
            accentListenerSlot.isCaptured,
            "GlowOverlayManager must subscribe before it can filter project-scoped accent events",
        )

        accentListenerSlot.captured.accentChanged(
            otherProject,
            AccentHex.unsafeOf("#D95757"),
            AccentResolver.Source.PROJECT_OVERRIDE,
        )

        verify(exactly = 0) { glassPane.glowColor = any<Color>() }
    }

    @Test
    fun `AccentChangedTopic event reschedules glow update when fired off EDT`() {
        every { AyuVariant.isAyuActive() } returns true
        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        every { SwingUtilities.invokeLater(any()) } just Runs

        val project = stubProject("focused-project")
        val messageBus = mockk<MessageBus>()
        val connection = mockk<MessageBusConnection>(relaxed = true)
        val accentListenerSlot = slot<AccentChangeListener>()
        every { project.messageBus } returns messageBus
        every { messageBus.connect(any<Disposable>()) } returns connection
        every {
            connection.subscribe(eq(AccentChangedTopic.TOPIC), capture(accentListenerSlot))
        } just Runs

        val manager = createManager(project)
        val glassPane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(
            manager,
            glassPane,
            host = mockk(relaxed = true),
            layeredPane = mockk(relaxed = true),
        )

        manager.initialize()

        assertTrue(
            accentListenerSlot.isCaptured,
            "GlowOverlayManager must subscribe before it can reschedule off-EDT accent events",
        )

        val scheduled = mutableListOf<Runnable>()
        every { SwingUtilities.isEventDispatchThread() } returns false
        every { SwingUtilities.invokeLater(any()) } answers {
            scheduled.add(firstArg<Runnable>())
        }

        accentListenerSlot.captured.accentChanged(
            project,
            AccentHex.unsafeOf("#5CCFE6"),
            AccentResolver.Source.GLOBAL,
        )

        verify(exactly = 0) { glassPane.glowColor = any<Color>() }

        scheduled.forEach { it.run() }

        verify(exactly = 1) { glassPane.glowColor = Color.decode("#5CCFE6") }
        verify(exactly = 0) { glassPane.glowColor = Color.decode("#FFCC66") }
    }

    @Test
    fun `syncGlowForAllProjects continues to second project when first project updateGlow throws`() {
        // Regression lock for the companion-level RuntimeException catch.
        // `syncGlowForAllProjects` iterates every open project; one project
        // whose `updateGlow` throws (e.g. mid-dispose race) MUST NOT block the
        // other projects from being disposed. Pattern B isolation — narrow
        // `RuntimeException` catch, log warning, continue.
        every { AyuVariant.isAyuActive() } returns false
        every { AyuVariant.detect() } returns null

        val project1 = stubProject("project-1")
        val project2 = stubProject("project-2")
        every { mockProjectManager.openProjects } returns arrayOf(project1, project2)

        val manager1 = mockk<GlowOverlayManager>(relaxed = true)
        val manager2 = createManager(project2)
        seedOverlaysMap(manager2, "p2-sentinel")

        // Project 1's updateGlow throws — must not bubble out of the loop.
        every { manager1.updateGlow() } throws RuntimeException("project-1 glow exploded")

        every { project1.getService(GlowOverlayManager::class.java) } returns manager1
        every { project2.getService(GlowOverlayManager::class.java) } returns manager2

        GlowOverlayManager.syncGlowForAllProjects() // MUST NOT throw

        // Project 2's overlays still cleared — proves the loop continued
        // past project 1's failure rather than aborting on the first throw.
        assertTrue(
            readOverlaysMap(manager2).isEmpty(),
            "syncGlowForAllProjects MUST continue to project 2 after project 1 throws " +
                "(isolation lock — Pattern B)",
        )
        verify(exactly = 1) { manager1.updateGlow() }
    }

    @Test
    fun `syncGlowForAllProjects invalidates the cached keystroke license gate`() {
        val hub = mockk<KeystrokeHub>(relaxed = true)
        every { mockApplication.getService(KeystrokeHub::class.java) } returns hub
        every { mockProjectManager.openProjects } returns emptyArray()

        GlowOverlayManager.syncGlowForAllProjects()

        verify(exactly = 1) { hub.invalidateLicenseGate() }
    }

    @Test
    fun `syncGlowForAllProjects disposes every project glow when variant becomes null`() {
        // When the LAF listener detects a non-Ayu LAF, it calls
        // `GlowOverlayManager.syncGlowForAllProjects()` which iterates every
        // open project and triggers per-project disposal via the guard. This
        // test pins the multi-project dispatch — without it, only the focused
        // project's overlay would be disposed.
        every { AyuVariant.isAyuActive() } returns false
        every { AyuVariant.detect() } returns null

        val project1 = stubProject("project-1")
        val project2 = stubProject("project-2")
        every { mockProjectManager.openProjects } returns arrayOf(project1, project2)

        val manager1 = createManager(project1)
        val manager2 = createManager(project2)
        seedOverlaysMap(manager1, "p1-sentinel")
        seedOverlaysMap(manager2, "p2-sentinel")

        // Stub project.getService(GlowOverlayManager::class.java) so the
        // companion's `getInstance(project)` lookup returns our seeded managers
        // instead of trying to spin up a real ProjectComponent.
        every { project1.getService(GlowOverlayManager::class.java) } returns manager1
        every { project2.getService(GlowOverlayManager::class.java) } returns manager2

        GlowOverlayManager.syncGlowForAllProjects()

        assertTrue(
            readOverlaysMap(manager1).isEmpty(),
            "syncGlowForAllProjects MUST dispose overlays for project1 when variant null",
        )
        assertTrue(
            readOverlaysMap(manager2).isEmpty(),
            "syncGlowForAllProjects MUST dispose overlays for project2 when variant null",
        )
    }

    private fun stubProject(name: String): Project =
        mockk(relaxed = true) {
            every { isDisposed } returns false
            every { isDefault } returns false
            every { this@mockk.name } returns name
        }

    private fun attachableHost(): javax.swing.JComponent {
        every { SwingUtilities.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        val host = mockk<javax.swing.JComponent>(relaxed = true)
        val rootPane = mockk<javax.swing.JRootPane>(relaxed = true)
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        every { host.width } returns 120
        every { host.height } returns 80
        every { host.isShowing } returns true
        every { rootPane.layeredPane } returns layeredPane
        every { SwingUtilities.getRootPane(host) } returns rootPane
        every { SwingUtilities.convertPoint(host, 0, 0, layeredPane) } returns Point(0, 0)
        mockkObject(EditorTabGeometry)
        every { EditorTabGeometry.calculateEditorOverlayBounds(host) } returns Rectangle(0, 0, 120, 80)
        return host
    }

    /**
     * Reads the private `overlays` MutableMap from a [GlowOverlayManager] instance
     * via reflection. The map is the disposal contract's observable surface — an
     * empty map after `updateGlow()` proves the guard fired. Star projection
     * `Map<*, *>` keeps the cast checked-by-Kotlin (no UNCHECKED_CAST warning)
     * since we only need `isEmpty()` and `containsKey(...)` from the read side.
     */
    private fun readOverlaysMap(manager: GlowOverlayManager): Map<*, *> {
        val field = GlowOverlayManager::class.java.getDeclaredField("overlays")
        field.isAccessible = true
        return field.get(manager) as Map<*, *>
    }

    private fun lateOverlayPane(manager: GlowOverlayManager): GlowGlassPane {
        val entry = readOverlaysMap(manager)[LATE_OVERLAY_KEY] ?: error("Overlay '$LATE_OVERLAY_KEY' was not attached")
        val field = entry.javaClass.getDeclaredField("glassPane")
        field.isAccessible = true
        return field.get(entry) as GlowGlassPane
    }

    private fun readGlassPane(
        manager: GlowOverlayManager,
        key: String,
    ): GlowGlassPane {
        val entry = readOverlaysMap(manager)[key] ?: error("Overlay '$key' was not attached")
        val field = entry.javaClass.getDeclaredField("glassPane")
        field.isAccessible = true
        return field.get(entry) as GlowGlassPane
    }

    private fun setActiveGlow(
        manager: GlowOverlayManager,
        overlayId: String = "active",
    ) {
        val field = GlowOverlayManager::class.java.getDeclaredField("activeGlowId")
        field.isAccessible = true
        field.set(manager, overlayId)
    }

    private fun seedPowerSaveTarget(manager: GlowOverlayManager): GlowGlassPane {
        val pane = mockk<GlowGlassPane>(relaxed = true)
        seedOverlaysMapWithMocks(manager, pane, mockk(relaxed = true), mockk(relaxed = true), key = "active")
        setActiveGlow(manager)
        return pane
    }

    private fun ownedTimer(
        owner: Any,
        name: String,
    ): Timer {
        val field = owner.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(owner) as Timer
    }

    private fun fireTimer(timer: Timer) {
        timer.actionListeners.single().actionPerformed(ActionEvent(timer, ActionEvent.ACTION_PERFORMED, null))
    }

    private fun markManagerWarm(manager: GlowOverlayManager) {
        val field = GlowOverlayManager::class.java.getDeclaredField("messageBusConnected")
        field.isAccessible = true
        field.setBoolean(manager, true)
    }

    private fun setAnimator(
        manager: GlowOverlayManager,
        animator: GlowAnimator,
    ) {
        val field = GlowOverlayManager::class.java.getDeclaredField("animator")
        field.isAccessible = true
        field.set(manager, animator)
    }

    private fun readAnimator(manager: GlowOverlayManager): GlowAnimator? {
        val field = GlowOverlayManager::class.java.getDeclaredField("animator")
        field.isAccessible = true
        return field.get(manager) as GlowAnimator?
    }

    private fun setWaveformFailed(pane: GlowGlassPane) {
        val field = GlowGlassPane::class.java.getDeclaredField("waveformFailed")
        field.isAccessible = true
        field.setBoolean(pane, true)
    }

    private fun invokeUpdateOverlayBounds(
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
        host: javax.swing.JComponent,
        layeredPane: JLayeredPane,
    ) {
        val method =
            GlowOverlayManager::class.java.getDeclaredMethod(
                "updateOverlayBounds",
                GlowGlassPane::class.java,
                javax.swing.JComponent::class.java,
                JLayeredPane::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        method.isAccessible = true
        method.invoke(manager, pane, host, layeredPane, true, true)
    }

    private fun invokeAttachEditorOverlayIfNeeded(manager: GlowOverlayManager) {
        val method = GlowOverlayManager::class.java.getDeclaredMethod("attachEditorOverlayIfNeeded")
        method.isAccessible = true
        method.invoke(manager)
    }

    private fun invokeMoveGlowFocus(
        manager: GlowOverlayManager,
        from: String? = "old",
        to: String? = "new",
    ) {
        val method =
            GlowOverlayManager::class.java.getDeclaredMethod(
                "moveGlowFocus",
                String::class.java,
                String::class.java,
            )
        method.isAccessible = true
        method.invoke(manager, from, to)
    }

    private fun readRouteCoordinator(manager: GlowOverlayManager): RouteCoordinator? {
        val controller = readRouteController(manager)
        val field = controller.javaClass.getDeclaredField("coordinator")
        field.isAccessible = true
        return field.get(controller) as RouteCoordinator?
    }

    private fun readRouteState(manager: GlowOverlayManager): RouteSnapshot =
        requireNotNull(readRouteCoordinator(manager)).snapshot

    private fun assertSameRoutePosition(
        before: RouteSnapshot,
        after: RouteSnapshot,
    ) {
        assertEquals(before.currentSurfaceId, after.currentSurfaceId)
        assertEquals(before.distanceOnLeg, after.distanceOnLeg, 0.001f)
    }

    private fun readRouteGraph(manager: GlowOverlayManager): RouteGraph? {
        val controller = readRouteController(manager)
        val field = controller.javaClass.getDeclaredField("graph")
        field.isAccessible = true
        return field.get(controller) as RouteGraph?
    }

    private fun readLayoutTimer(manager: GlowOverlayManager): Timer? {
        val controller = readRouteController(manager)
        val field = controller.javaClass.getDeclaredField("layoutTimer")
        field.isAccessible = true
        return field.get(controller) as Timer?
    }

    private fun readRouteLayers(manager: GlowOverlayManager): Map<RouteRootId, WaveformRouteLayer> {
        val controller = readRouteController(manager)
        val field = controller.javaClass.getDeclaredField("layers")
        field.isAccessible = true
        val rawLayers = field.get(controller) as Map<*, *>
        return rawLayers.entries.associate { entry ->
            entry.key as RouteRootId to entry.value as WaveformRouteLayer
        }
    }

    private fun readRouteBridges(manager: GlowOverlayManager): Collection<CrossWindowBridge> {
        val controller = readRouteController(manager)
        val field = controller.javaClass.getDeclaredField("bridges")
        field.isAccessible = true
        return (field.get(controller) as Map<*, *>).values.filterIsInstance<CrossWindowBridge>()
    }

    private fun readActivationListener(manager: GlowOverlayManager): ApplicationActivationListener {
        val field = GlowOverlayManager::class.java.getDeclaredField("activationListener")
        field.isAccessible = true
        return field.get(manager) as ApplicationActivationListener
    }

    private fun stopOverlayAnimations(manager: GlowOverlayManager) {
        // Dispose clears the same map on the real EDT, even when SwingUtilities is mocked.
        val stopAnimations =
            Runnable {
                readOverlaysMap(manager).values.forEach { entry ->
                    val field = entry?.javaClass?.getDeclaredField("glassPane") ?: return@forEach
                    field.isAccessible = true
                    (field.get(entry) as GlowGlassPane).stopAnimation()
                }
            }
        if (EventQueue.isDispatchThread()) {
            stopAnimations.run()
        } else {
            EventQueue.invokeAndWait(stopAnimations)
        }
    }

    private fun routeTimerCount(manager: GlowOverlayManager): Int {
        val controller = readRouteController(manager)
        val field = controller.javaClass.getDeclaredField("timer")
        field.isAccessible = true
        val timer = field.get(controller) as Timer?
        return if (timer?.isRunning == true) 1 else 0
    }

    private fun stopRouteTimer(manager: GlowOverlayManager) {
        val controller = readRouteController(manager)
        val field = controller.javaClass.getDeclaredField("timer")
        field.isAccessible = true
        (field.get(controller) as Timer?)?.stop()
    }

    private fun GlowGlassPane.hasWaveformTimer(): Boolean {
        val field = GlowGlassPane::class.java.getDeclaredField("waveformTimer")
        field.isAccessible = true
        return field.get(this) != null
    }

    private fun GlowGlassPane.setFadeAlpha(alpha: Float) {
        val field = GlowGlassPane::class.java.getDeclaredField("fadeAlpha")
        field.isAccessible = true
        field.setFloat(this, alpha)
    }

    private fun GlowGlassPane.readFadeAlpha(): Float {
        val field = GlowGlassPane::class.java.getDeclaredField("fadeAlpha")
        field.isAccessible = true
        return field.getFloat(this)
    }

    private fun waveformAnchorOffset(pane: GlowGlassPane): Float {
        val field = GlowGlassPane::class.java.getDeclaredField("waveformFrame")
        field.isAccessible = true
        return assertNotNull((field.get(pane) as? WaveformFrame)?.trace).anchorOffset
    }

    private fun GlowGlassPane.advanceFade() {
        val field = GlowGlassPane::class.java.getDeclaredField("fadeTimer")
        field.isAccessible = true
        val timer = requireNotNull(field.get(this) as Timer?)
        timer.actionListeners.forEach { listener ->
            listener.actionPerformed(ActionEvent(timer, 0, "tick"))
        }
    }

    private fun GlowGlassPane.hasRouteMode(): Boolean {
        val field = GlowGlassPane::class.java.getDeclaredField("isRouteMode")
        field.isAccessible = true
        return field.getBoolean(this)
    }

    private fun rebuildRouteGraph(manager: GlowOverlayManager) {
        val rebuild =
            Runnable {
                val controller = readRouteController(manager)
                val method = controller.javaClass.getDeclaredMethod("rebuildGraph")
                method.isAccessible = true
                method.invoke(controller)
            }
        if (EventQueue.isDispatchThread()) {
            rebuild.run()
        } else {
            EventQueue.invokeAndWait(rebuild)
        }
    }

    private fun scheduleGraphRefresh(manager: GlowOverlayManager) {
        val controller = readRouteController(manager)
        val method = controller.javaClass.getDeclaredMethod("scheduleGraphRefresh")
        method.isAccessible = true
        method.invoke(controller)
    }

    private fun recordBridgeFailure(
        manager: GlowOverlayManager,
        connectorId: RouteConnectorId,
    ) {
        val controller = readRouteController(manager)
        val method = controller.javaClass.getDeclaredMethod("recordBridgeFailure", RouteConnectorId::class.java)
        method.isAccessible = true
        method.invoke(controller, connectorId)
    }

    private fun readRouteController(manager: GlowOverlayManager): RouteController {
        val field = GlowOverlayManager::class.java.getDeclaredField("routeController")
        field.isAccessible = true
        return field.get(manager) as RouteController
    }

    private fun readOverlayHost(
        manager: GlowOverlayManager,
        id: String,
    ): javax.swing.JComponent {
        val entry = requireNotNull(readOverlaysMap(manager)[id])
        val field = entry.javaClass.getDeclaredField("host")
        field.isAccessible = true
        return field.get(entry) as javax.swing.JComponent
    }

    private fun readEditorLayer(manager: GlowOverlayManager): JLayeredPane {
        val entry = requireNotNull(readOverlaysMap(manager)["Editor"])
        val field = entry.javaClass.getDeclaredField("layeredPane")
        field.isAccessible = true
        return field.get(entry) as JLayeredPane
    }

    private fun configuredPane(movement: WaveformMovement): GlowGlassPane =
        GlowGlassPane(
            glowColor = Color(255, 204, 102),
            glowStyle = GlowStyle.SOFT,
            glowIntensity = 20,
            glowWidth = 4,
        ).apply {
            setSize(400, 300)
            configureWaveform(
                GlowShape.WAVEFORM,
                WaveformConfig(movement = movement),
            )
        }

    private fun seedRouteOverlays(
        manager: GlowOverlayManager,
        project: Project,
    ): javax.swing.JComponent {
        val layeredPane = mockk<JLayeredPane>(relaxed = true)
        val window = mockk<Window>(relaxed = true)
        val editorHost = mockk<javax.swing.JComponent>(relaxed = true)
        val commitHost = mockk<javax.swing.JComponent>(relaxed = true)
        val toolWindowManager = mockk<ToolWindowManager>(relaxed = true)
        every { window.isActive } returns true
        every { editorHost.isShowing } returns true
        every { editorHost.isDisplayable } returns true
        every { editorHost.width } returns 400
        every { editorHost.height } returns 300
        every { commitHost.isShowing } returns true
        every { commitHost.isDisplayable } returns true
        every { commitHost.width } returns 220
        every { commitHost.height } returns 180
        every { SwingUtilities.getWindowAncestor(editorHost) } returns window
        every { SwingUtilities.getWindowAncestor(commitHost) } returns window
        every { SwingUtilities.convertPoint(editorHost, 0, 0, layeredPane) } returns Point(0, 0)
        every { SwingUtilities.convertPoint(commitHost, 0, 0, layeredPane) } returns Point(408, 40)
        every { project.getService(ToolWindowManager::class.java) } returns toolWindowManager

        val editor = configuredPane(WaveformMovement.CHAOTIC)
        val commit = configuredPane(WaveformMovement.CHAOTIC).apply { setSize(220, 180) }
        every { SwingUtilities.convertPointToScreen(any(), editor) } answers {
            firstArg<Point>().setLocation(0, 0)
        }
        every { SwingUtilities.convertPointToScreen(any(), commit) } answers {
            firstArg<Point>().setLocation(408, 40)
        }
        every { SwingUtilities.convertPointToScreen(any(), layeredPane) } answers {
            firstArg<Point>().setLocation(0, 0)
        }
        seedOverlaysMapWithMocks(manager, editor, editorHost, layeredPane, "Editor")
        seedOverlaysMapWithMocks(manager, commit, commitHost, layeredPane, "Commit")
        return commitHost
    }

    private fun invokeAttachOverlay(
        manager: GlowOverlayManager,
        id: String,
        host: javax.swing.JComponent,
        isEditorOverlay: Boolean = false,
    ) {
        val method =
            GlowOverlayManager::class.java.getDeclaredMethod(
                "attachOverlay",
                String::class.java,
                javax.swing.JComponent::class.java,
                Boolean::class.javaPrimitiveType,
            )
        method.isAccessible = true
        method.invoke(manager, id, host, isEditorOverlay)
    }

    /**
     * Inserts a sentinel entry into the private `overlays` map so the disposal
     * test can prove the map was cleared. The map's value type is the private
     * `OverlayEntry` data class. A `removeAllOverlays()` disposal path runs
     * inside `updateGlow()`'s guard, AND `updateOverlayStyles` iterates the
     * same map on the non-disposal branch — both destructure the value as
     * `OverlayEntry` (`for ((_, entry) in overlays)`), so seeding a
     * non-`OverlayEntry` value triggers a `ClassCastException` at runtime.
     *
     * We construct a real `OverlayEntry` via its synthetic data-class
     * constructor (the class is `private`, so we reach it through
     * `getDeclaredConstructors`) with mockk-relaxed Swing peers. The disposal
     * path's `detachOverlayEntry(entry)` calls `glassPane.stopAnimation()`,
     * `host.removeComponentListener(...)`, `layeredPane.remove(...)`, and
     * `layeredPane.repaint(...)` — all no-ops against relaxed mocks. The
     * non-disposal path's `updateOverlayStyles` only assigns properties on the
     * mocked `glassPane`, also a no-op.
     */
    private fun seedOverlaysMap(
        manager: GlowOverlayManager,
        key: String,
    ) {
        val field = GlowOverlayManager::class.java.getDeclaredField("overlays")
        field.isAccessible = true
        val map = field.get(manager) as Map<*, *>
        // `MutableMap::class.java` resolves to the same JVM `java.util.Map`
        // class but lets Kotlin's IDE tooling treat the lookup as
        // collection-language-canonical rather than a bare java.* reference.
        val putMethod =
            MutableMap::class.java.getDeclaredMethod(
                "put",
                Any::class.java,
                Any::class.java,
            )
        putMethod.invoke(map, key, makeOverlayEntry())
    }

    /**
     * Seed the overlays map with EXPLICIT mocks (rather than the relaxed-mock
     * anonymous trio inside [makeOverlayEntry]) so tests can verify
     * `detachOverlayEntry`'s side effects against the same mock instances they
     * passed in. The non-disposal-path `updateOverlayStyles` iteration just
     * assigns properties on the glassPane mock, which relaxed-mock no-ops.
     *
     * Seeds under [DISPOSAL_TARGET_KEY] by default (the disposal-path tests
     * don't vary the key); the placement-push test varies [key] only to seed
     * two entries, while each pane's `isEditorOverlay` flag selects placement.
     */
    private fun seedOverlaysMapWithMocks(
        manager: GlowOverlayManager,
        glassPane: GlowGlassPane,
        host: javax.swing.JComponent,
        layeredPane: JLayeredPane,
        key: String = DISPOSAL_TARGET_KEY,
    ) {
        val field = GlowOverlayManager::class.java.getDeclaredField("overlays")
        field.isAccessible = true
        val map = field.get(manager) as Map<*, *>
        // `MutableMap::class.java` resolves to the same JVM `java.util.Map`
        // class but lets Kotlin's IDE tooling treat the lookup as
        // collection-language-canonical rather than a bare java.* reference.
        val putMethod =
            MutableMap::class.java.getDeclaredMethod(
                "put",
                Any::class.java,
                Any::class.java,
            )
        putMethod.invoke(map, key, makeOverlayEntryWith(glassPane, host, layeredPane))
    }

    private fun makeOverlayEntryWith(
        glassPane: GlowGlassPane,
        host: javax.swing.JComponent,
        layeredPane: JLayeredPane,
    ): Any {
        val entryClass =
            GlowOverlayManager::class.java.declaredClasses
                .first { it.simpleName == "OverlayEntry" }
        val ctor =
            entryClass.declaredConstructors
                .first { it.parameterCount == OVERLAY_ENTRY_PRIMARY_CTOR_ARITY }
        ctor.isAccessible = true
        return ctor.newInstance(glassPane, host, layeredPane, null, null)
    }

    /**
     * Builds a real `GlowOverlayManager$OverlayEntry` via reflection. The
     * primary data-class constructor takes 5 args (glassPane, host,
     * layeredPane, componentListener, hierarchyBoundsListener). Kotlin also
     * generates a synthetic default-argument constructor with extra
     * (Int $mask, DefaultConstructorMarker) trailing slots — we pin to the
     * exact 5-param ctor so the synthetic one is never picked. All five are
     * mocked so `detachOverlayEntry` / `updateOverlayStyles` see well-typed
     * objects but every call routes to a relaxed-mock no-op.
     */
    private fun makeOverlayEntry(): Any {
        val entryClass =
            GlowOverlayManager::class.java.declaredClasses
                .first { it.simpleName == "OverlayEntry" }
        val ctor =
            entryClass.declaredConstructors
                .first { it.parameterCount == OVERLAY_ENTRY_PRIMARY_CTOR_ARITY }
        ctor.isAccessible = true
        return ctor.newInstance(
            mockk<GlowGlassPane>(relaxed = true),
            mockk<javax.swing.JComponent>(relaxed = true),
            mockk<JLayeredPane>(relaxed = true),
            // Nullable componentListener / hierarchyBoundsListener — null
            // matches the editor-overlay production branch and exercises the
            // `?.let { ... }` guards inside detachOverlayEntry.
            null,
            null,
        )
    }

    private companion object {
        /** Primary data-class ctor of OverlayEntry: 5 declared parameters. */
        private const val OVERLAY_ENTRY_PRIMARY_CTOR_ARITY = 5

        /** Sentinel key for the disposal-path test seed. */
        private const val DISPOSAL_TARGET_KEY = "DISPOSAL_TARGET"

        /** Sentinel key for the late-overlay attach-path test. */
        private const val LATE_OVERLAY_KEY = "LateOverlay"

        // Keep instrumentation across methods. Each test gets fresh fixture instances, answers, and call history.
        @BeforeAll
        @JvmStatic
        fun installSharedMocks() {
            mockkStatic(SwingUtilities::class, ApplicationManager::class, PowerSaveMode::class, ProjectManager::class)
            mockkObject(LicenseChecker, AyuVariant.Companion)
        }

        @AfterAll
        @JvmStatic
        fun uninstallSharedMocks() {
            unmockkAll()
        }
    }

    private class SettlingEditorHost : javax.swing.JComponent() {
        override fun isShowing(): Boolean = true
    }
}
