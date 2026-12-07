package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.PlatformTestUtil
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
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioOverrideEdits
import dev.ayuislands.studio.session.StudioRotationEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.Submission
import io.mockk.every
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import javax.swing.UIManager
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class StudioLastProjectPlatformTest {
    @get:Rule val app = ApplicationRule()

    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `closing the last IDE project retains its visible pin and rotation in Global`(): Unit =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                Executors.newSingleThreadScheduledExecutor().use { scheduler ->
                    verifyLastProjectClose(this, io, scheduler)
                }
            }
        }

    private suspend fun verifyLastProjectClose(
        scope: CoroutineScope,
        io: CoroutineDispatcher,
        scheduler: ScheduledExecutorService,
    ) {
        val config = withContext(io) { temporary.newFolder().toPath() }
        val projectDirectory = config.resolve("Harbor")
        withContext(io) { Files.createDirectories(projectDirectory.resolve(Project.DIRECTORY_STORE_FOLDER)) }
        val lifetime = Disposer.newDisposable("Studio last project fixture")
        val projectLifetime = Disposer.newDisposable(lifetime, "Harbor project")
        mockkStatic(::resolveActiveProject)
        mockkObject(AyuVariant.Companion)
        try {
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE
            val project = PlatformTestUtil.loadAndOpenProject(projectDirectory, projectLifetime)
            withContext(Dispatchers.EDT) {
                val manager = ProjectManager.getInstance()
                assertEquals(listOf(project), manager.openProjects.toList())
                every { resolveActiveProject() } answers {
                    project.takeIf { candidate -> candidate in manager.openProjects }
                }
                isolateLifecycleEditor(lifetime)
            }
            val targets = StudioPlatformTargets(ioDispatcher = io)
            val selected = assertNotNull(targets.focusedTarget())
            val platform =
                createStudioPlatformApplication(
                    storage = StudioPlatformStorage(io, config),
                    observeEffects = { _, _ -> EffectObservation(capabilityRevision = 0) },
                    observeEntitlement = { LicenseEntitlement.LICENSED },
                    applyLeases = baseLeases(),
                    rotationBindings =
                        StudioRotationBindings(
                            scope,
                            clock = { ClockSample(System.currentTimeMillis(), System.nanoTime()) },
                            scheduler,
                            reportFault = { error("Unexpected rotation fault: $it") },
                        ),
                )
            try {
                assertIs<Submission.Admitted<StudioDocument>>(platform.projectOpened(project))
                val accepted = assertIs<Submission.Admitted<ApplyExecution>>(platform.projectActivated()).result
                assertIs<ApplySettlement.Accepted>(accepted.settlement, accepted.failure.toString())
                val ready = assertIs<StudioApplicationState.Ready>(platform.open(scope))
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
                Disposer.dispose(projectLifetime)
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
                val next = applyOtherPin(ready, targets.observe(StudioTarget.Global))
                assertEquals(after.runtime, next.runtime)
                assertEquals(PIN_COLOR, visibleAccent())
            } finally {
                try {
                    platform.close()
                } finally {
                    withContext(Dispatchers.EDT) { uiDefaultsOwner.restore(AccentUiKeys.colors) }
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

    private suspend fun awaitAccepted(
        ready: StudioApplicationState.Ready,
        matches: (StudioDocument) -> Boolean,
    ): StudioDocument? =
        withTimeoutOrNull(5.seconds) {
            var document = ready.document
            while (document == null || !matches(document)) {
                delay(10.milliseconds)
                document = ready.document
            }
            document
        }

    private fun baseLeases() =
        StudioApplyLeases(
            acquire = {
                object : StudioApplyLease {
                    override suspend fun qualifies() = true

                    override suspend fun capture(owner: EffectOwner) = null

                    override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

                    override suspend fun release(accepted: StudioDocument?) = Unit
                }
            },
            recover = { _, _ -> null },
        )

    private companion object {
        const val RED = "#F07178"
        const val BLUE = "#73D0FF"
        val PIN_COLOR: Color = Color.decode(RED)
    }
}
