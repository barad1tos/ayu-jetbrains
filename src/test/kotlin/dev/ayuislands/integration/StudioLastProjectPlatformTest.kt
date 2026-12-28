package dev.ayuislands.integration

import com.intellij.ide.ui.LafManager
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.PlatformTestUtil
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.AccentRotationMode
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformApplication
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.LANGUAGE_FALLBACK_ACCENT
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioOverrideEdits
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioRotationEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.Submission
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.swing.UIManager
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class StudioLastProjectPlatformTest {
    @get:Rule val app = ApplicationRule()

    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `startup without projects restores the accepted global accent`(): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                mockkStatic(::resolveActiveProject)
                mockkObject(AyuVariant.Companion)
                val lifetime = Disposer.newDisposable("Studio global startup fixture")
                try {
                    every { resolveActiveProject() } returns null
                    every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                    withContext(Dispatchers.EDT) {
                        assertEquals(emptyList(), ProjectManager.getInstance().openProjects.toList())
                        isolateLifecycleEditor(lifetime)
                    }
                    val config = withContext(io) { temporary.newFolder().toPath() }
                    verifyGlobalStartup(StudioPlatformStorage(io, config), this)
                } finally {
                    withContext(Dispatchers.EDT) { uiDefaultsOwner.restore(AccentUiKeys.managed) }
                    Disposer.dispose(lifetime)
                    unmockkObject(AyuVariant.Companion)
                    unmockkStatic(::resolveActiveProject)
                }
            }
        }

    private suspend fun verifyGlobalStartup(
        storage: StudioPlatformStorage,
        scope: CoroutineScope,
    ) {
        fun platform() =
            createStudioPlatformApplication(
                storage,
                observeEntitlement = { LicenseEntitlement.LICENSED },
                applyLeases = baseLeases(null),
            )

        val existing = platform()
        val before =
            try {
                val ready = assertIs<StudioApplicationState.Ready>(existing.studio.start())
                // Font discovery is an independent write. Finish it before measuring the startup revision.
                assertIs<Submission.Admitted<StudioDocument>>(ready.fontInventory.seedDiscoveredFonts())
                val target = StudioPlatformTargets(ioDispatcher = storage.ioDispatcher).observe(StudioTarget.Global)
                apply(ready, target, "global-startup-accent") { _, work ->
                    val chosen =
                        StudioAccentEditing.choose(
                            work.drafts.single(),
                            AyuVariant.MIRAGE,
                            AccentHex.unsafeOf(BLUE),
                        )
                    work.copy(drafts = StudioList(listOf(chosen)))
                }
            } finally {
                existing.close()
            }
        val accent = visibleAccent()
        withContext(Dispatchers.EDT) {
            uiDefaultsOwner.restore(AccentUiKeys.managed)
            check(accent != UIManager.getColor("Button.default.startBackground")) {
                "Expected the native palette to reset before startup"
            }
        }

        val reopened = platform()
        try {
            val ready = assertIs<StudioApplicationState.Ready>(reopened.open(scope))
            assertEquals(Submission.NoChanges, reopened.projectActivated())
            assertNull(
                awaitAccepted(ready, 1.seconds) { it.header.revision > before.header.revision },
                "An empty project list alone must not apply Global before Welcome",
            )
            assertNull(reopened.observeNativeEntitlement(null) { true })
            assertEquals(ready, reopened.open(scope, welcomeScreen = true))
            val restored =
                withTimeoutOrNull(5.seconds) {
                    while (withContext(Dispatchers.EDT) { UIManager.getColor("Button.default.startBackground") } !=
                        accent
                    ) {
                        delay(10.milliseconds)
                    }
                    awaitAccepted(ready) { it.header.revision > before.header.revision }
                }
            val after = assertNotNull(restored, "Startup without a project must apply the accepted Global appearance")
            assertEquals(before.currents, after.currents)
            assertEquals(before.shared, after.shared)
            assertEquals(before.sessions, after.sessions)
            assertEquals(before.runtime.rotation, after.runtime.rotation)
            assertEquals(accent, visibleAccent())
            assertEquals(ready, reopened.open(scope, welcomeScreen = true))
            assertEquals(after, ready.document, "Repeated Welcome must not apply Global twice")
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `last project close retains its visible pin and rotation through a rejected handoff`() =
        exercise(CloseTiming.AFTER_OPEN)

    @Test
    fun `closing an accepted project before open still transfers it to Global`() = exercise(CloseTiming.BEFORE_OPEN)

    @Test
    fun `closing during release of a committed focus still transfers it`() = exercise(CloseTiming.AFTER_FOCUS_COMMIT)

    @Test
    fun `closing before focus commit preserves Global`() = exercise(CloseTiming.BEFORE_FOCUS_COMMIT)

    @Test
    fun `closing before any project focus leaves Global intact`() = exercise(CloseTiming.WITHOUT_FOCUS)

    @Test
    fun `a replacement project prevents a queued close from overwriting Global`() =
        exercise(CloseTiming.BEFORE_OPEN_WITH_REPLACEMENT)

    @Test
    fun `closing retains the migrated language fallback on an external theme until manually replaced`() =
        exercise(CloseTiming.AFTER_OPEN, external = true)

    private fun exercise(
        timing: CloseTiming,
        external: Boolean = false,
    ): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                RotationClock().use { rotation ->
                    verifyLastProjectClose(this, io, rotation, timing, external)
                }
            }
        }

    private suspend fun verifyLastProjectClose(
        scope: CoroutineScope,
        io: CoroutineDispatcher,
        clock: RotationClock,
        timing: CloseTiming,
        external: Boolean,
    ) {
        val config = withContext(io) { temporary.newFolder().toPath() }
        val projectDirectory = config.resolve("Harbor")
        val nextProjectDirectory = config.resolve("Relay")
        withContext(io) {
            Files.createDirectories(projectDirectory.resolve(Project.DIRECTORY_STORE_FOLDER))
            Files.createDirectories(nextProjectDirectory.resolve(Project.DIRECTORY_STORE_FOLDER))
            if (external) seedExternalFallback(config)
        }
        val lifetime = Disposer.newDisposable("Studio last project fixture")
        val projectLifetime = Disposer.newDisposable(lifetime, "Harbor project")
        mockkStatic(::resolveActiveProject)
        mockkObject(AyuVariant.Companion)
        try {
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE.takeUnless { external }
            val project = PlatformTestUtil.loadAndOpenProject(projectDirectory, projectLifetime)
            withContext(Dispatchers.EDT) {
                val manager = ProjectManager.getInstance()
                assertEquals(listOf(project), manager.openProjects.toList())
                every { resolveActiveProject() } returns project
                isolateLifecycleEditor(lifetime)
            }
            val targets = StudioPlatformTargets(ioDispatcher = io)
            val selected = assertNotNull(targets.focusedTarget())
            val focusPause =
                when (timing) {
                    CloseTiming.AFTER_OPEN, CloseTiming.BEFORE_FOCUS_COMMIT -> FocusPause(afterCommit = false)
                    CloseTiming.AFTER_FOCUS_COMMIT -> FocusPause(afterCommit = true)
                    else -> null
                }
            val platform =
                createStudioPlatformApplication(
                    storage = StudioPlatformStorage(io, config),
                    observeEffects = { _, _ -> EffectObservation(capabilityRevision = 0) },
                    observeEntitlement = { LicenseEntitlement.LICENSED },
                    applyLeases = baseLeases(focusPause),
                    rotationBindings =
                        StudioRotationBindings(
                            scope,
                            clock = clock::sample,
                            scheduler = clock,
                            reportFault = { error("Unexpected rotation fault: $it") },
                        ),
                )
            try {
                assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project))
                if (timing == CloseTiming.WITHOUT_FOCUS) {
                    scope.verifyUnfocusedClose(platform, projectLifetime)
                    return
                }
                if (timing in setOf(CloseTiming.BEFORE_FOCUS_COMMIT, CloseTiming.AFTER_FOCUS_COMMIT)) {
                    verifyCloseDuringFocus(scope, platform, projectLifetime, checkNotNull(focusPause))
                    return
                }
                val accepted = assertIs<Submission.Admitted<ApplyExecution>>(platform.projectActivated()).result
                assertIs<ApplySettlement.Accepted>(accepted.settlement, accepted.failure.toString())
                val closeBeforeOpen =
                    timing in setOf(CloseTiming.BEFORE_OPEN, CloseTiming.BEFORE_OPEN_WITH_REPLACEMENT)
                val state = if (closeBeforeOpen) platform.studio.start() else platform.open(scope)
                val ready = assertIs<StudioApplicationState.Ready>(state)
                if (external) {
                    verifyExternalFallback(ready, targets, selected, projectLifetime)
                    return
                }
                configureProject(ready, targets.observe(selected), selected)
                val before =
                    assertNotNull(
                        awaitAccepted(ready) { document ->
                            val rotation = document.runtime.rotation
                            rotation?.schedule != null && rotation.output != null
                        },
                        "Rotation must have accepted an output and scheduled its next step before close",
                    )
                assertEquals(PIN_COLOR, visibleAccent())
                val context = AccentContext.Ayu(AyuVariant.MIRAGE)
                val published = platform.acceptedAccentChain(project, context)?.resolvedAccent
                assertEquals(PIN_COLOR, published?.hex?.let(Color::decode))
                Disposer.dispose(projectLifetime)
                if (timing == CloseTiming.BEFORE_OPEN_WITH_REPLACEMENT) {
                    scope.verifyReplacementKeepsGlobal(platform, ready, nextProjectDirectory, lifetime, before)
                    return
                }
                if (closeBeforeOpen) assertEquals(ready, platform.open(scope))
                withContext(Dispatchers.EDT) {
                    assertEquals(emptyList(), ProjectManager.getInstance().openProjects.toList())
                }
                val after =
                    assertNotNull(
                        awaitAccepted(ready) { document ->
                            val owner = document.runtime.rotation?.owner
                            owner?.target == StudioTarget.Global
                        },
                        "Last project close must transfer Current to Global",
                    )
                assertTransferred(before, after, selected)
                assertEquals(PIN_COLOR, visibleAccent())
                val retainedAccent =
                    withTimeoutOrNull(1.seconds) {
                        var accent = platform.acceptedAccentChain(null, context)?.resolvedAccent
                        while (accent == null) {
                            delay(10.milliseconds)
                            accent = platform.acceptedAccentChain(null, context)?.resolvedAccent
                        }
                        accent
                    }
                assertEquals(
                    PIN_COLOR,
                    retainedAccent?.hex?.let(Color::decode),
                    "The toolbar retains the accepted color after close",
                )
                val next = applyOtherPin(ready, targets.observe(StudioTarget.Global))
                assertEquals(after.runtime, next.runtime)
                assertEquals(PIN_COLOR, visibleAccent())
                if (focusPause != null) {
                    scope.verifyGlobalWake(platform, nextProjectDirectory, focusPause, clock)
                }
            } finally {
                try {
                    platform.close()
                } finally {
                    withContext(Dispatchers.EDT) { uiDefaultsOwner.restore(AccentUiKeys.managed) }
                }
            }
        } finally {
            try {
                Disposer.dispose(lifetime)
            } finally {
                unmockkObject(AyuVariant.Companion)
                unmockkStatic(::resolveActiveProject)
            }
        }
    }

    private suspend fun CoroutineScope.verifyReplacementKeepsGlobal(
        platform: StudioPlatformApplication,
        ready: StudioApplicationState.Ready,
        directory: Path,
        lifetime: Disposable,
        before: StudioDocument,
    ) {
        PlatformTestUtil.loadAndOpenProject(directory, lifetime)
        assertEquals(ready, platform.open(this))
        assertNull(
            awaitAccepted(ready, 1.seconds) { document ->
                document.currents.global != before.currents.global ||
                    document.runtime.effectiveContinuation != before.runtime.effectiveContinuation
            },
        )
    }

    private suspend fun CoroutineScope.verifyUnfocusedClose(
        platform: StudioPlatformApplication,
        projectLifetime: Disposable,
    ) {
        withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns null }
        val ready = assertIs<StudioApplicationState.Ready>(platform.open(this))
        val before = checkNotNull(ready.document)
        Disposer.dispose(projectLifetime)
        assertEquals(Submission.NoChanges, platform.projectActivated())
        withContext(Dispatchers.EDT) {
            val bus = ApplicationManager.getApplication().messageBus
            bus.syncPublisher(LafManagerListener.TOPIC).lookAndFeelChanged(LafManager.getInstance())
        }
        assertNull(awaitAccepted(ready, 1.seconds) { it != before })
    }

    private fun seedExternalFallback(config: Path) {
        val options = Files.createDirectory(config.resolve("options"))
        Files.writeString(
            options.resolve("ayuIslands.xml"),
            """
            <application><component name="AyuIslandsSettings">
              <option name="externalThemeEnhancementsEnabled" value="true" />
              <option name="externalThemeAccentOverrideEnabled" value="true" />
            </component></application>
            """.trimIndent(),
        )
        Files.writeString(
            options.resolve("ayuIslandsAccentMappings.xml"),
            """
            <application><component name="AyuIslandsAccentMappings">
              <option name="languageFallbackAccent" value="$RED" />
            </component></application>
            """.trimIndent(),
        )
    }

    private suspend fun verifyExternalFallback(
        ready: StudioApplicationState.Ready,
        targets: StudioPlatformTargets,
        selected: StudioTarget.Project,
        projectLifetime: Disposable,
    ) {
        apply(ready, targets.observe(selected), "use-language-fallback") { document, work ->
            val edit = StudioOverrideEdit.ForceLanguage(selected.key.value, "kotlin")
            work.copy(shared = StudioOverrideEdits.edit(document.shared.mappings, work.shared, edit))
        }
        assertEquals(PIN_COLOR, visibleExternalAccent())
        Disposer.dispose(projectLifetime)
        val after = assertNotNull(awaitAccepted(ready) { it.runtime.effectiveContinuation?.accent != null })
        val accent = checkNotNull(after.runtime.effectiveContinuation?.accent)
        assertNull(accent.variant)
        assertEquals(AccentResolver.Source.LANGUAGE_FALLBACK_OVERRIDE, accent.resolved.source)
        assertEquals(RED, accent.resolved.hex)
        val fallback = accent.dependencies.single { it.address.field.name == LANGUAGE_FALLBACK_ACCENT }
        assertEquals(FieldPart.Value, fallback.address.part)

        val global = targets.observe(StudioTarget.Global)
        assertEquals(after.runtime.effectiveContinuation, applyOtherPin(ready, global).runtime.effectiveContinuation)
        assertEquals(PIN_COLOR, visibleExternalAccent())
        val manual =
            apply(ready, global, "set-external-accent") { document, work ->
                val edit = StudioPluginsEdit.Accent(AccentHex.unsafeOf(BLUE))
                work.copy(shared = StudioPluginsEditing.edits(document.shared.plugins, edit))
            }
        assertNull(manual.runtime.effectiveContinuation?.accent)
        assertEquals(Color.decode(BLUE), visibleExternalAccent())
    }

    private suspend fun CoroutineScope.verifyGlobalWake(
        platform: StudioPlatformApplication,
        directory: Path,
        pause: FocusPause,
        rotation: RotationClock,
    ) {
        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.retry())
        val checkpoint = checkNotNull(ready.document?.runtime?.rotation)
        val lifetime = Disposer.newDisposable("Studio rejected focus")
        try {
            val project = PlatformTestUtil.loadAndOpenProject(directory, lifetime)
            assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project))
            withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
            val result = closeDuringFocus(platform, lifetime, pause)
            val execution = assertIs<Submission.Admitted<ApplyExecution>>(result).result
            assertEquals(ApplySettlement.NotAccepted, execution.settlement)
            assertEquals(checkpoint, ready.document?.runtime?.rotation)
            rotation.deliver(checkNotNull(checkpoint.schedule).deadlineEpochMillis)
            assertNotNull(
                awaitAccepted(ready) { document ->
                    val current = document.runtime.rotation
                    current?.owner == checkpoint.owner && current.successfulStepSerial > checkpoint.successfulStepSerial
                },
                "Global rotation must advance at its existing appointment",
            )
        } finally {
            Disposer.dispose(lifetime)
        }
    }

    private suspend fun verifyCloseDuringFocus(
        scope: CoroutineScope,
        platform: StudioPlatformApplication,
        projectLifetime: Disposable,
        pause: FocusPause,
    ) {
        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
        val before = checkNotNull(ready.document)
        val result = scope.closeDuringFocus(platform, projectLifetime, pause)
        val execution = assertIs<Submission.Admitted<ApplyExecution>>(result).result
        assertEquals(ready, platform.open(scope))
        if (pause.afterCommit) {
            assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
            assertNotNull(awaitAccepted(ready) { it.runtime.effectiveContinuation != null })
        } else {
            assertEquals(ApplySettlement.NotAccepted, execution.settlement)
            val after = checkNotNull(ready.document)
            assertEquals(before.currents, after.currents)
            assertEquals(before.runtime.effectiveContinuation, after.runtime.effectiveContinuation)
        }
    }

    private suspend fun CoroutineScope.closeDuringFocus(
        platform: StudioPlatformApplication,
        projectLifetime: Disposable,
        pause: FocusPause,
    ): Submission<ApplyExecution> {
        pause.armed.complete(Unit)
        val activation = async { platform.projectActivated() }
        try {
            withTimeout(5.seconds) { pause.reached.await() }
            Disposer.dispose(projectLifetime)
        } finally {
            pause.resume.complete(Unit)
        }
        return activation.await()
    }

    private suspend fun configureProject(
        ready: StudioApplicationState.Ready,
        target: TargetObservation,
        selected: StudioTarget.Project,
    ) {
        apply(ready, target, "pin-with-rotation") { document, work ->
            val chosen = StudioAccentEditing.choose(work.drafts.single(), AyuVariant.MIRAGE, AccentHex.unsafeOf(BLUE))
            val preset = StudioRotationEditing.setMode(chosen, AccentRotationMode.PRESET)
            val enabled = StudioRotationEditing.setEnabled(preset, true)
            val pin = StudioOverrideEdit.Put(StudioPinKind.PROJECT, selected.key.value, AccentHex.unsafeOf(RED))
            work.copy(
                drafts = StudioList(listOf(enabled)),
                shared = StudioOverrideEdits.edit(document.shared.mappings, work.shared, pin),
            )
        }
    }

    private fun assertTransferred(
        before: StudioDocument,
        after: StudioDocument,
        selected: StudioTarget.Project,
    ) {
        val appearance = after.currents.global.appearance
        assertEquals(StudioTargets.current(before, selected)?.appearance, appearance)
        assertEquals(BLUE, StudioAccentEditing.stored(appearance, AyuVariant.MIRAGE))
        assertEquals(before.currents.projects, after.currents.projects)
        assertEquals(before.shared, after.shared)

        val accent = assertNotNull(after.runtime.effectiveContinuation?.accent)
        assertEquals(AccentResolver.Source.PROJECT_OVERRIDE, accent.resolved.source)
        assertEquals(RED, accent.resolved.hex)
        val address = accent.dependencies.single().address
        assertEquals(StudioPinKind.PROJECT.fieldName, address.field.name)
        assertEquals(FieldPart.MapEntry(selected.key.value), address.part)

        val checkpoint = assertNotNull(before.runtime.rotation)
        val output = assertNotNull(checkpoint.output)
        val owner = RuntimeOwner(StudioTarget.Global, after.currents.global.revision)
        assertEquals(checkpoint.copy(owner = owner, output = output.copy(owner = owner)), after.runtime.rotation)
    }

    private suspend fun applyOtherPin(
        ready: StudioApplicationState.Ready,
        target: TargetObservation,
    ): StudioDocument =
        apply(ready, target, "edit-another-project-pin") { document, work ->
            val pin = StudioOverrideEdit.Put(StudioPinKind.PROJECT, "/work/another-project", AccentHex.unsafeOf(BLUE))
            work.copy(shared = StudioOverrideEdits.edit(document.shared.mappings, work.shared, pin))
        }

    private suspend fun apply(
        ready: StudioApplicationState.Ready,
        target: TargetObservation,
        sessionId: String,
        edit: (StudioDocument, SessionWork) -> SessionWork,
    ): StudioDocument {
        val document = checkNotNull(ready.document)
        val session = checkNotNull(StudioSessionRecords.current(document, target.target, sessionId, DraftId("edit")))
        val edited = session.copy(generation = session.generation + 1, work = edit(document, session.work))
        val request = ApplyRequest(edited, targetGeneration = target.generation)
        val submission = ready.coordinator.submit(request, UUID.randomUUID())
        val result = assertIs<Submission.Admitted<ApplyExecution>>(submission, submission.toString()).result
        return assertIs<ApplySettlement.Accepted>(result.settlement, result.failure.toString()).document
    }

    private suspend fun visibleAccent(): Color =
        withContext(Dispatchers.EDT) { UIManager.getColor("Button.default.startBackground") }

    private suspend fun visibleExternalAccent(): Color =
        withContext(Dispatchers.EDT) { UIManager.getColor(AccentUiKeys.TAB_UNDERLINE) }

    private suspend fun awaitAccepted(
        ready: StudioApplicationState.Ready,
        timeout: Duration = 5.seconds,
        matches: (StudioDocument) -> Boolean,
    ): StudioDocument? =
        withTimeoutOrNull(timeout) {
            var document = ready.document
            while (document == null || !matches(document)) {
                delay(10.milliseconds)
                document = ready.document
            }
            document
        }

    private fun baseLeases(focusPause: FocusPause?) =
        StudioApplyLeases(
            acquire = {
                object : StudioApplyLease {
                    override suspend fun qualifies() = true

                    override suspend fun capture(owner: EffectOwner) = null

                    override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState {
                        if (focusPause?.afterCommit == false) focusPause.awaitClose()
                        return candidate.runtime
                    }

                    override suspend fun release(accepted: StudioDocument?) {
                        if (accepted != null && focusPause?.afterCommit == true) focusPause.awaitClose()
                    }
                }
            },
            recover = { _, _ -> null },
        )

    private enum class CloseTiming {
        BEFORE_OPEN,
        AFTER_OPEN,
        BEFORE_FOCUS_COMMIT,
        AFTER_FOCUS_COMMIT,
        WITHOUT_FOCUS,
        BEFORE_OPEN_WITH_REPLACEMENT,
    }

    private class RotationClock : ScheduledThreadPoolExecutor(1) {
        private val advanced = AtomicReference<ClockSample?>(null)

        init {
            removeOnCancelPolicy = true
        }

        fun sample(): ClockSample = advanced.get() ?: ClockSample(System.currentTimeMillis(), System.nanoTime())

        fun deliver(deadline: Long) {
            val wake = assertNotNull(queue.singleOrNull(), "Global must keep its pending appointment")
            val time = sample()
            val elapsed = deadline - time.epochMillis + 1.seconds.inWholeMilliseconds
            val epochMillis = time.epochMillis + elapsed
            val monotonicNanos = time.monotonicNanos + TimeUnit.MILLISECONDS.toNanos(elapsed)
            advanced.set(ClockSample(epochMillis, monotonicNanos))
            check(queue.remove(wake))
            wake.run()
        }
    }

    private class FocusPause(
        val afterCommit: Boolean,
    ) {
        val reached = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val armed = CompletableDeferred<Unit>()

        suspend fun awaitClose() {
            if (!armed.isCompleted) return
            reached.complete(Unit)
            resume.await()
        }
    }

    private companion object {
        const val RED = "#F07178"
        const val BLUE = "#73D0FF"
        val PIN_COLOR: Color = Color.decode(RED)
    }
}
