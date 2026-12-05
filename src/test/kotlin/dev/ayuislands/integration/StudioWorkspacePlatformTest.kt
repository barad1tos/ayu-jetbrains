package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.settings.WorkspacePanelEvent
import dev.ayuislands.settings.WorkspaceToggle
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioWorkspaceEditing
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.createTempDirectory
import kotlin.test.assertIs

class StudioWorkspacePlatformTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testApplyHidesTheSelectedEditorScrollbar() =
        verifyWorkspaceApply({ LicenseEntitlement.LICENSED }, shouldCommit = true)

    fun testApplyKeepsTheEditorUnchangedWhileEntitlementIsUnknown() =
        verifyWorkspaceApply({ LicenseEntitlement.UNKNOWN }, shouldCommit = false)

    fun testApplyKeepsTheEditorUnchangedWhenEntitlementChanges() {
        val entitlement = AtomicReference(LicenseEntitlement.LICENSED)
        verifyWorkspaceApply(entitlement::get, shouldCommit = false) {
            entitlement.set(LicenseEntitlement.UNKNOWN)
        }
    }

    private fun verifyWorkspaceApply(
        observeEntitlement: () -> LicenseEntitlement,
        shouldCommit: Boolean,
        acquireBase: () -> Unit = {},
    ): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-workspace")
            val verticalSize = Dimension(14, 120)
            val horizontalSize = Dimension(120, 14)
            try {
                val pane =
                    withContext(Dispatchers.EDT) {
                        myFixture.configureByText("workspace.txt", "Workspace preview")
                        EditorScrollbarManager.getInstance(project)
                        assertTrue(ProjectManager.getInstance().openProjects.any { it === project })
                        (myFixture.editor as EditorEx).scrollPane.also {
                            it.verticalScrollBar.preferredSize = verticalSize
                            it.horizontalScrollBar.preferredSize = horizontalSize
                        }
                    }
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val platform =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 0) },
                            observeEntitlement = observeEntitlement,
                            applyLeases =
                                StudioApplyLeases(
                                    acquire = { baseLease.also { acquireBase() } },
                                    recover = { _, _ -> null },
                                ),
                        )
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.start())
                        val request = hideVerticalScrollbar(checkNotNull(ready.document))
                        val submitted = ready.coordinator.submit(request, UUID.randomUUID())
                        val execution = assertIs<Submission.Admitted<ApplyExecution>>(submitted).result
                        if (shouldCommit) {
                            assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
                        } else {
                            assertIs<ApplySettlement.NotAccepted>(execution.settlement)
                            assertEquals(ApplyFailure.LeaseLost, execution.failure)
                        }
                        val workspace = StudioWorkspaceEditing.settings(checkNotNull(ready.document).shared.workspace)
                        assertEquals(shouldCommit, workspace.hideEditorVertical)
                        withContext(Dispatchers.EDT) {
                            val expectedSize = if (shouldCommit) Dimension() else verticalSize
                            assertEquals(expectedSize, pane.verticalScrollBar.preferredSize)
                            assertEquals(horizontalSize, pane.horizontalScrollBar.preferredSize)
                        }
                    } finally {
                        platform.close()
                    }
                }
            } finally {
                config.toFile().deleteRecursively()
            }
        }

    private fun hideVerticalScrollbar(document: StudioDocument): ApplyRequest {
        val session =
            checkNotNull(StudioSessionRecords.current(document, StudioTarget.Global, "workspace", DraftId("edit")))
        val edits =
            StudioWorkspaceEditing.edits(
                document.shared.workspace,
                WorkspacePanelEvent.Toggle(WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR, true),
            )
        return ApplyRequest(session.copy(work = session.work.copy(shared = edits)), targetGeneration = 0)
    }

    private val baseLease =
        object : StudioApplyLease {
            override suspend fun qualifies() = true

            override suspend fun capture(owner: EffectOwner) = null

            override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

            override suspend fun release(accepted: StudioDocument?) = Unit
        }
}
