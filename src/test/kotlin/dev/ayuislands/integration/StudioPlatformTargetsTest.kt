package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors

class StudioPlatformTargetsTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testProjectKeepsItsIdentityAcrossFocusChangesAndBecomesUnavailableOnClose() =
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            val current = project
            val key = requireNotNull(AccentResolver.projectKey(current))
            runBlocking {
                val target = StudioTarget.Project(StudioProjectKey(key))
                var open = listOf(current)
                var focused = true
                val targets =
                    StudioPlatformTargets(
                        nativeContext = Dispatchers.EDT,
                        ioDispatcher = io,
                        openProjects = { open },
                        focusedProject = { current.takeIf { focused } },
                    )

                val active = targets.observe(target)
                assertEquals(target, active.target)
                assertEquals(TargetPresence.ACTIVE, active.presence)

                focused = false
                val inactive = targets.observe(target)
                assertEquals(active.generation, inactive.generation)
                assertEquals(TargetPresence.INACTIVE, inactive.presence)

                open = emptyList()
                val unavailable = targets.observe(target)
                assertEquals(target, unavailable.target)
                assertEquals(TargetPresence.UNAVAILABLE, unavailable.presence)
                assertEquals(TargetPresence.ACTIVE, targets.observe(StudioTarget.Global).presence)
            }
        }
}
