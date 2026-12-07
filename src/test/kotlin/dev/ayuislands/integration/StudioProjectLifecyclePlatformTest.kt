package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.ProjectManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioBootstrapResult
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.assertIs

class StudioProjectLifecyclePlatformTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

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
