package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioBootstrapResult
import dev.ayuislands.studio.StudioPlatformApplication
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioSyntaxEdit
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioOwnerOperation
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioSyntaxEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.syntax.FontStyleOverride
import dev.ayuislands.syntax.PrimitiveCategory
import dev.ayuislands.syntax.SyntaxIntensityService
import dev.ayuislands.syntax.SyntaxPreset
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.AWTEvent
import java.awt.Frame
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.AWTEventListenerProxy
import java.awt.event.WindowEvent
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class StudioProjectLifecyclePlatformTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testFocusRestoresEachOpenProjectsAcceptedSyntax(): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                verifyProjectActivation(io, this)
            }
        }

    private suspend fun verifyProjectActivation(
        io: CoroutineDispatcher,
        scope: CoroutineScope,
    ) {
        val config = withContext(io) { createTempDirectory("ayu-studio-focus") }
        val lifetime = Disposer.newDisposable("Studio focus fixture")
        mockkStatic(::resolveActiveProject)
        mockkObject(AyuVariant.Companion)
        try {
            val peerDirectory = config.resolve("peer")
            withContext(io) { Files.createDirectories(peerDirectory.resolve(Project.DIRECTORY_STORE_FOLDER)) }
            val peer = PlatformTestUtil.loadAndOpenProject(peerDirectory, lifetime)
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE
            withContext(Dispatchers.EDT) {
                assertTrue(ProjectManager.getInstance().openProjects.any { it === project })
                assertTrue(ProjectManager.getInstance().openProjects.any { it === peer })
                every { resolveActiveProject() } returns project
                isolateSyntax()
            }
            val scheduler = Executors.newSingleThreadScheduledExecutor()
            try {
                val rotation =
                    StudioRotationBindings(
                        scope = scope,
                        clock = { ClockSample(System.currentTimeMillis(), System.nanoTime()) },
                        scheduler = scheduler,
                        reportFault = { error("Unexpected rotation fault: $it") },
                    )
                val platform = focusApplication(StudioPlatformStorage(io, config), rotation)
                val listeners = windowListeners()
                try {
                    assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project))
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns null }
                    assertEquals(ready, platform.open(scope))
                    val watcher = (windowListeners() - listeners.toSet()).single()
                    assertEquals(ready, platform.open(scope, retry = true))
                    assertEquals(listOf(watcher), windowListeners() - listeners.toSet())
                    verifyActiveProjectAdmission(platform, ready, io, peer)
                    withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
                    verifyFocusRoundTrip(platform, ready, io, peer, watcher)
                } finally {
                    platform.close()
                }
                platform.close()
                assertEquals(listeners.toSet(), windowListeners().toSet())
                assertEquals(Submission.Blocked(AcceptanceBlock.READ_ONLY), platform.projectActivated())
            } finally {
                scheduler.shutdownNow()
            }
        } finally {
            unmockkObject(AyuVariant.Companion)
            unmockkStatic(::resolveActiveProject)
            try {
                Disposer.dispose(lifetime)
            } finally {
                withContext(io) { config.toFile().deleteRecursively() }
            }
        }
    }

    private fun isolateSyntax() {
        val app = ApplicationManager.getApplication()
        app.replaceService(SyntaxIntensityService::class.java, SyntaxIntensityService(), testRootDisposable)
        val original = EditorColorsManager.getInstance()
        val editor = mockk<EditorColorsManager>()
        every { editor.activeVisibleScheme } answers { original.activeVisibleScheme }
        every { editor.globalScheme } answers { original.globalScheme }
        every { editor.allSchemes } returns emptyArray()
        every { editor.getScheme(any()) } returns null
        app.replaceService(EditorColorsManager::class.java, editor, testRootDisposable)
    }

    private fun focusApplication(
        storage: StudioPlatformStorage,
        rotation: StudioRotationBindings,
    ): StudioPlatformApplication =
        createStudioPlatformApplication(
            storage = storage,
            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 0) },
            observeEntitlement = { LicenseEntitlement.LICENSED },
            applyLeases =
                StudioApplyLeases(
                    acquire = {
                        object : StudioApplyLease {
                            override suspend fun qualifies(): Boolean = true

                            override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? = null

                            override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState =
                                candidate.runtime

                            override suspend fun release(accepted: StudioDocument?) = Unit
                        }
                    },
                    recover = { _, _ -> null },
                ),
            rotationBindings = rotation,
        )

    private suspend fun verifyActiveProjectAdmission(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        io: CoroutineDispatcher,
        peer: Project,
    ) {
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns peer }
        val target = checkNotNull(StudioPlatformTargets(ioDispatcher = io).focusedTarget())
        assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE), platform.projectActivated())
        val opened = assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(peer)).result
        val accepted =
            withTimeoutOrNull(5.seconds) {
                var rotation = ready.document?.runtime?.rotation
                while (rotation?.owner?.target != target) {
                    delay(10.milliseconds)
                    rotation = ready.document?.runtime?.rotation
                }
                ready.document
            }
        assertNotNull("First admission should restore its already focused project", accepted)
        assertEquals(opened.currents, checkNotNull(accepted).currents)
    }

    private suspend fun verifyFocusRoundTrip(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        io: CoroutineDispatcher,
        peer: Project,
        watcher: AWTEventListener,
    ) {
        val targets = StudioPlatformTargets(ioDispatcher = io)
        val first = checkNotNull(targets.focusedTarget())
        writeSyntax(ready, targets.observe(first), FontStyleOverride.BOLD)
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns peer }
        val second = checkNotNull(targets.focusedTarget())
        assertTrue(first != second)
        writeSyntax(ready, targets.observe(second), FontStyleOverride.ITALIC)
        val baseline = checkNotNull(ready.document)

        suspend fun verifyFocus(
            active: Project,
            target: StudioTarget.Project,
            style: FontStyleOverride,
        ) {
            withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns active }
            val execution = assertIs<Submission.Admitted<ApplyExecution>>(platform.projectActivated()).result
            val settled = assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
            val accepted = settled.document
            assertEquals(target, checkNotNull(accepted.runtime.rotation).owner.target)
            assertEquals(baseline.currents, accepted.currents)
            assertEquals(baseline.shared, accepted.shared)
            assertEquals(baseline.runtime.confirmedEntitlement(), accepted.runtime.confirmedEntitlement())
            assertSyntax(style)
        }

        verifyFocus(project, first, FontStyleOverride.BOLD)
        verifyWindowActivation(watcher, ready, peer, second, baseline)
        assertEquals(Submission.NoChanges, platform.projectActivated())
        verifyFocus(project, first, FontStyleOverride.BOLD)
        val accepted = ready.document
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns null }
        assertEquals(Submission.NoChanges, platform.projectActivated())
        assertEquals(accepted, ready.document)
        assertSyntax(FontStyleOverride.BOLD)
    }

    private suspend fun verifyWindowActivation(
        watcher: AWTEventListener,
        ready: StudioApplicationState.Ready,
        peer: Project,
        target: StudioTarget.Project,
        baseline: StudioDocument,
    ) {
        withContext(Dispatchers.EDT) {
            every { resolveActiveProject() } returns peer
            val activation = mockk<WindowEvent>()
            every { activation.id } returns WindowEvent.WINDOW_ACTIVATED
            every { activation.window } returns mockk<Frame>()
            watcher.eventDispatched(activation)
        }
        val accepted =
            withTimeoutOrNull(5.seconds) {
                while (checkNotNull(ready.document?.runtime?.rotation).owner.target != target || !hasItalicSyntax()) {
                    delay(10.milliseconds)
                }
                ready.document
            }
        assertNotNull("Window activation should publish the peer's Syntax", accepted)
        assertEquals(baseline.currents, checkNotNull(accepted).currents)
    }

    private suspend fun hasItalicSyntax(): Boolean =
        withContext(Dispatchers.EDT) {
            val style = SyntaxIntensityService.getInstance().replacementFontType("Kotlin", PrimitiveCategory.KEYWORD)
            style == FontStyleOverride.ITALIC.fontType
        }

    private suspend fun writeSyntax(
        ready: StudioApplicationState.Ready,
        observed: TargetObservation,
        style: FontStyleOverride,
    ) {
        val id = UUID.randomUUID()
        val document = checkNotNull(ready.document)
        val sessionId = id.toString()
        val draftId = DraftId("syntax")
        val session = checkNotNull(StudioSessionRecords.current(document, observed.target, sessionId, draftId))
        val preset = StudioSyntaxEdit.Preset(SyntaxPreset.CUSTOM)
        val custom = StudioSyntaxEditing.edit(session.work.drafts.single(), preset)
        val edit = StudioSyntaxEdit.Style("Kotlin", PrimitiveCategory.KEYWORD, style)
        val draft = StudioSyntaxEditing.edit(custom, edit)
        val work = session.work.copy(drafts = StudioList(listOf(draft)))
        val request = ApplyRequest(session.copy(work = work), observed.generation)
        val execution = assertIs<Submission.Admitted<ApplyExecution>>(ready.coordinator.submit(request, id)).result
        assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
        assertSyntax(style)
    }

    private suspend fun assertSyntax(style: FontStyleOverride) {
        withContext(Dispatchers.EDT) {
            val actual = SyntaxIntensityService.getInstance().replacementFontType("Kotlin", PrimitiveCategory.KEYWORD)
            assertEquals(style.fontType, actual)
        }
    }

    private suspend fun windowListeners(): List<AWTEventListener> =
        withContext(Dispatchers.EDT) {
            Toolkit.getDefaultToolkit().getAWTEventListeners(AWTEvent.WINDOW_EVENT_MASK).map { listener ->
                (listener as? AWTEventListenerProxy)?.listener ?: listener
            }
        }

    fun testProjectOpenUsesTheRetainedApplicationStore(): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-project")
            try {
                withContext(Dispatchers.EDT) {
                    assertTrue(ProjectManager.getInstance().openProjects.any { it === project })
                }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    fun openApplication() =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEffects = { _, _ -> error("Project initialization must not apply appearance") },
                            observeEntitlement = { LicenseEntitlement.UNLICENSED },
                            applyLeases =
                                StudioApplyLeases(
                                    acquire = { error("Project initialization must not acquire a native Apply lease") },
                                    recover = { _, _ -> null },
                                ),
                        )

                    val platform = openApplication()
                    val accepted =
                        try {
                            val template = withContext(Dispatchers.EDT) { ProjectManager.getInstance().defaultProject }
                            assertEquals(
                                Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE),
                                platform.projectOpened(template),
                            )
                            assertFalse(Files.exists(config.resolve("ayu-islands/studio")))
                            val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                            val before = checkNotNull(ready.document)
                            assertTrue(before.currents.projects.isEmpty())
                            val opened =
                                assertIs<Submission.Admitted<StudioDocument>>(
                                    platform.projectOpened(project),
                                ).result
                            val current = opened.currents.projects.single()
                            assertEquals(withContext(io) { AccentResolver.projectKey(project) }, current.key.value)
                            assertEquals(before.currents.global.appearance, current.current.appearance)
                            assertNull(current.current.source)
                            assertEquals(before.currents.global, opened.currents.global)
                            assertEquals(before.shared, opened.shared)
                            assertEquals(before.catalog, opened.catalog)
                            assertEquals(before.runtime, opened.runtime)
                            assertEquals(opened, ready.document)

                            val competing = openApplication()
                            try {
                                val attempted = competing.projectOpened(project)
                                assertEquals(Submission.Blocked(AcceptanceBlock.READ_ONLY), attempted)
                                val unavailable = assertIs<StudioApplicationState.Unavailable>(competing.studio.start())
                                val readOnly = assertIs<StudioBootstrapResult.ReadOnly>(unavailable.reason)
                                assertEquals(StoreIssue.LOCKED, readOnly.state.issue)
                                assertEquals(opened, ready.document)
                            } finally {
                                competing.studio.close()
                            }
                            opened
                        } finally {
                            platform.studio.close()
                        }
                    assertEquals(Submission.Blocked(AcceptanceBlock.READ_ONLY), platform.projectOpened(project))

                    val reopened = openApplication()
                    try {
                        assertEquals(Submission.Admitted(accepted), reopened.projectOpened(project))
                        val ready = assertIs<StudioApplicationState.Ready>(reopened.studio.start())
                        assertEquals(accepted, ready.document)
                    } finally {
                        reopened.studio.close()
                    }
                }
            } finally {
                config.toFile().deleteRecursively()
            }
        }
}
