package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.commitpanel.CommitPanelAutoFitManager
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.gitpanel.GitPanelAutoFitManager
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspacePanelEvent
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.settings.WorkspaceToggle
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioWorkspaceEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.ui.ComponentTreeRefreshedTopic
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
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

    fun testApplyHidesTheSelectedEditorScrollbar() {
        mockkObject(LicenseChecker)
        try {
            every { LicenseChecker.isLicensedOrGrace() } returns true
            verifyWorkspaceApply({ LicenseEntitlement.LICENSED }, shouldCommit = true)
        } finally {
            unmockkObject(LicenseChecker)
        }
    }

    fun testApplyKeepsTheEditorUnchangedWhileEntitlementIsUnknown() =
        verifyWorkspaceApply({ LicenseEntitlement.UNKNOWN }, shouldCommit = false)

    fun testApplyPreservesUnselectedLegacyScrollbarAfterRefresh(): Unit =
        runBlocking {
            mockkObject(LicenseChecker)
            try {
                every { LicenseChecker.isLicensedOrGrace() } returns true
                withWorkspace({ LicenseEntitlement.LICENSED }) { ready ->
                    val (manager, pane, previousHorizontal) =
                        withContext(Dispatchers.EDT) {
                            myFixture.configureByText("workspace.txt", "Workspace preview")
                            val scrollbarManager = EditorScrollbarManager.getInstance(project)
                            val scrollPane = (myFixture.editor as EditorEx).scrollPane
                            val legacy = AyuIslandsSettings.getInstance().state
                            val previous = legacy.hideEditorHScrollbar
                            legacy.hideEditorHScrollbar = true
                            scrollbarManager.applyLegacySettings()
                            Triple(scrollbarManager, scrollPane, previous)
                        }
                    try {
                        val workspace = StudioWorkspaceEditing.settings(checkNotNull(ready.document).shared.workspace)
                        assertFalse(workspace.hideEditorHorizontal)
                        val execution =
                            applyEdits(
                                ready,
                                WorkspacePanelEvent.Toggle(WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR, true),
                            )
                        assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
                        withContext(Dispatchers.EDT) {
                            assertEquals(Dimension(), pane.horizontalScrollBar.preferredSize)
                            project.messageBus.syncPublisher(ComponentTreeRefreshedTopic.TOPIC).afterRefresh(project)
                            assertEquals(Dimension(), pane.verticalScrollBar.preferredSize)
                            assertEquals(Dimension(), pane.horizontalScrollBar.preferredSize)
                            verifyNewEditor(hidden = true, horizontalHidden = true)
                        }
                    } finally {
                        withContext(Dispatchers.EDT) {
                            AyuIslandsSettings.getInstance().state.hideEditorHScrollbar = previousHorizontal
                            manager.applyLegacySettings()
                        }
                    }
                }
            } finally {
                unmockkObject(LicenseChecker)
            }
        }

    fun testApplyKeepsTheEditorUnchangedWhenEntitlementChanges() {
        val entitlement = AtomicReference(LicenseEntitlement.LICENSED)
        verifyWorkspaceApply(entitlement::get, shouldCommit = false) {
            entitlement.set(LicenseEntitlement.UNKNOWN)
        }
    }

    fun testApplyAttachesCommitAndGitManagersForTheirFirstWidth(): Unit =
        runBlocking {
            withWorkspace({ LicenseEntitlement.LICENSED }) { ready ->
                withContext(Dispatchers.EDT) {
                    assertNull(project.getServiceIfCreated(CommitPanelAutoFitManager::class.java))
                    assertNull(project.getServiceIfCreated(GitPanelAutoFitManager::class.java))
                }
                val execution =
                    applyEdits(
                        ready,
                        WorkspacePanelEvent.Mode(WorkspaceSurface.COMMIT, PanelWidthMode.FIXED),
                        WorkspacePanelEvent.Mode(WorkspaceSurface.GIT, PanelWidthMode.FIXED),
                    )
                assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
                withContext(Dispatchers.EDT) {
                    assertNotNull(project.getServiceIfCreated(CommitPanelAutoFitManager::class.java))
                    assertNotNull(project.getServiceIfCreated(GitPanelAutoFitManager::class.java))
                }
            }
        }

    private fun verifyWorkspaceApply(
        observeEntitlement: () -> LicenseEntitlement,
        shouldCommit: Boolean,
        acquireBase: () -> Unit = {},
    ): Unit =
        runBlocking {
            val verticalSize = Dimension(14, 120)
            val horizontalSize = Dimension(120, 14)
            val pane =
                withContext(Dispatchers.EDT) {
                    myFixture.configureByText("workspace.txt", "Workspace preview")
                    EditorScrollbarManager.getInstance(project)
                    (myFixture.editor as EditorEx).scrollPane.also {
                        it.verticalScrollBar.preferredSize = verticalSize
                        it.horizontalScrollBar.preferredSize = horizontalSize
                    }
                }
            withWorkspace(observeEntitlement, acquireBase) { ready ->
                val execution =
                    applyEdits(
                        ready,
                        WorkspacePanelEvent.Toggle(WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR, true),
                    )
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
                    if (shouldCommit) {
                        project.messageBus.syncPublisher(ComponentTreeRefreshedTopic.TOPIC).afterRefresh(project)
                        assertEquals(expectedSize, pane.verticalScrollBar.preferredSize)
                        assertEquals(horizontalSize, pane.horizontalScrollBar.preferredSize)
                        verifyNewEditor(hidden = true)
                        every { LicenseChecker.isLicensedOrGrace() } returns false
                        project.messageBus.syncPublisher(ComponentTreeRefreshedTopic.TOPIC).afterRefresh(project)
                        assertEquals(verticalSize, pane.verticalScrollBar.preferredSize)
                        assertEquals(horizontalSize, pane.horizontalScrollBar.preferredSize)
                        verifyNewEditor(hidden = false)
                    }
                }
            }
        }

    private suspend fun withWorkspace(
        observeEntitlement: () -> LicenseEntitlement,
        acquireBase: () -> Unit = {},
        verify: suspend (StudioApplicationState.Ready) -> Unit,
    ) {
        val config = createTempDirectory("ayu-studio-workspace")
        try {
            withContext(Dispatchers.EDT) {
                assertTrue(ProjectManager.getInstance().openProjects.any { it === project })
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
                    ).studio
                try {
                    verify(assertIs<StudioApplicationState.Ready>(platform.start()))
                } finally {
                    platform.close()
                }
            }
        } finally {
            config.toFile().deleteRecursively()
        }
    }

    private suspend fun applyEdits(
        ready: StudioApplicationState.Ready,
        vararg events: WorkspacePanelEvent,
    ): ApplyExecution {
        val document = checkNotNull(ready.document)
        val session =
            checkNotNull(StudioSessionRecords.current(document, StudioTarget.Global, "workspace", DraftId("edit")))
        val edits = StudioList(events.flatMap { StudioWorkspaceEditing.edits(document.shared.workspace, it) })
        val request = ApplyRequest(session.copy(work = session.work.copy(shared = edits)), targetGeneration = 0)
        val submitted = ready.coordinator.submit(request, UUID.randomUUID())
        return assertIs<Submission.Admitted<ApplyExecution>>(submitted).result
    }

    private fun verifyNewEditor(
        hidden: Boolean,
        horizontalHidden: Boolean = false,
    ) {
        val factory = EditorFactory.getInstance()
        val editor = factory.createEditor(factory.createDocument("New editor"), project) as EditorEx
        try {
            assertEquals(hidden, editor.scrollPane.verticalScrollBar.preferredSize == Dimension())
            assertEquals(horizontalHidden, editor.scrollPane.horizontalScrollBar.preferredSize == Dimension())
        } finally {
            factory.releaseEditor(editor)
        }
    }

    private val baseLease =
        object : StudioApplyLease {
            override suspend fun qualifies() = true

            override suspend fun capture(owner: EffectOwner) = null

            override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

            override suspend fun release(accepted: StudioDocument?) = Unit
        }
}
