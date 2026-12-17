package dev.ayuislands.studio.runtime

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.WindowManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Window
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/** Reads a live project instance without putting platform state into the accepted document. */
internal class StudioPlatformTargets(
    private val nativeContext: CoroutineContext? = null,
    private val ioDispatcher: CoroutineDispatcher,
    private val openProjects: () -> List<Project> = { ProjectManager.getInstance().openProjects.asList() },
    private val focusedProject: () -> Project? = ::resolveActiveProject,
) {
    data class OpenProject(
        val project: Project,
        val target: StudioTarget.Project,
    )

    suspend fun focusedTarget(): StudioTarget.Project? {
        val context = nativeContext ?: Dispatchers.EDT
        val project = withContext(context) { activeProject() } ?: return null
        return observeFocusedProject(project)?.target as? StudioTarget.Project
    }

    @RequiresEdt
    fun activeProject(): Project? =
        focusedProject()?.takeIf { project ->
            openProjects().any { it === project && !it.isDefault && !it.isDisposed }
        }

    @RequiresEdt
    fun projectForWindow(window: Window): Project? {
        val manager = WindowManager.getInstance()
        return openProjects().singleOrNull { !it.isDefault && !it.isDisposed && manager.getFrame(it) === window }
    }

    fun hasOpenProjects(): Boolean = openProjects().any { !it.isDefault && !it.isDisposed }

    @RequiresEdt
    fun isLastOpenProject(project: Project): Boolean =
        openProjects().singleOrNull { !it.isDefault && !it.isDisposed } === project

    suspend fun observeFocusedProject(project: Project): TargetObservation? =
        observeProjectInstance(project)?.takeIf { it.presence == TargetPresence.ACTIVE }

    suspend fun observeOpeningTarget(project: Project?): TargetObservation? =
        if (project == null) observe(StudioTarget.Global) else observeProjectInstance(project)

    suspend fun observeProjectInstance(project: Project): TargetObservation? {
        val context = nativeContext ?: Dispatchers.EDT
        val opened = openProjectTargets().singleOrNull { it.project === project } ?: return null
        return withContext(context) { observeOpenProject(opened) }
    }

    suspend fun openProjectTargets(): List<OpenProject> {
        val context = nativeContext ?: Dispatchers.EDT
        val projects = withContext(context) { openProjects().filter { !it.isDefault && !it.isDisposed } }
        val byKey = withContext(ioDispatcher) { projects.groupBy(AccentResolver::projectKey) }
        return withContext(context) {
            val live = openProjects()
            byKey.mapNotNull { (key, matches) ->
                val project = matches.singleOrNull() ?: return@mapNotNull null
                if (key == null || project.isDisposed || live.none { it === project }) {
                    null
                } else {
                    OpenProject(project, StudioTarget.Project(StudioProjectKey(key)))
                }
            }
        }
    }

    /** Reads the captured project generation and open-project membership without consulting focus. */
    fun matchesLifetime(
        project: Project,
        generation: Long,
    ): Boolean =
        !project.isDisposed &&
            project.getUserData(PROJECT_GENERATION) == generation &&
            openProjects().any { it === project }

    @RequiresEdt
    fun isFocused(project: Project?): Boolean = activeProject() === project

    suspend fun observe(target: StudioTarget): TargetObservation =
        when (target) {
            StudioTarget.Global ->
                withContext(nativeContext ?: Dispatchers.EDT) {
                    val presence = if (isFocused(null)) TargetPresence.ACTIVE else TargetPresence.INACTIVE
                    TargetObservation(target, NO_PROJECT_GENERATION, presence)
                }
            is StudioTarget.Project -> observeProject(target)
        }

    private suspend fun observeProject(target: StudioTarget.Project): TargetObservation {
        val unavailable = TargetObservation(target, NO_PROJECT_GENERATION, TargetPresence.UNAVAILABLE)
        val context = nativeContext ?: Dispatchers.EDT
        val opened = openProjectTargets().singleOrNull { it.target == target } ?: return unavailable
        return withContext(context) { observeOpenProject(opened) ?: unavailable }
    }

    @RequiresEdt
    fun observeOpenProject(opened: OpenProject): TargetObservation? {
        val project = opened.project
        if (project.isDisposed || openProjects().none { it === project }) return null
        val presence = if (isFocused(project)) TargetPresence.ACTIVE else TargetPresence.INACTIVE
        return TargetObservation(opened.target, generation(project), presence)
    }

    @RequiresEdt
    private fun generation(project: Project): Long =
        project.getUserData(PROJECT_GENERATION) ?: nextGeneration.incrementAndGet().also {
            project.putUserData(PROJECT_GENERATION, it)
        }

    private companion object {
        const val NO_PROJECT_GENERATION = 0L
        val PROJECT_GENERATION = Key.create<Long>("AyuIslands.Studio.ProjectGeneration")
        val nextGeneration = AtomicLong()
    }
}
