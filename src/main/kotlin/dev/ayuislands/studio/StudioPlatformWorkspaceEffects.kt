package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.ProjectManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.commitpanel.CommitPanelAutoFitManager
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.gitpanel.GitPanelAutoFitManager
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioWorkspaceOperation
import dev.ayuislands.studio.session.withWorkspaceEffects
import kotlinx.coroutines.Dispatchers

internal fun StudioApplyLeases.withPlatformWorkspaceEffects(
    observeEntitlement: () -> LicenseEntitlement,
): StudioApplyLeases =
    withWorkspaceEffects(
        nativeContext = Dispatchers.EDT,
        observeTargets = { observeWorkspaceTargets() },
        observeEntitlement = observeEntitlement,
    )

@RequiresEdt
private fun observeWorkspaceTargets(): StudioWorkspaceOperation.Targets {
    val projects = ProjectManager.getInstance().openProjects.filterNot { it.isDisposed }
    return StudioWorkspaceOperation.Targets(
        editors = projects.mapNotNull { it.getServiceIfCreated(EditorScrollbarManager::class.java) },
        projects = projects.mapNotNull { it.getServiceIfCreated(ProjectViewScrollbarManager::class.java) },
        commits = projects.mapNotNull { it.getServiceIfCreated(CommitPanelAutoFitManager::class.java) },
        git = projects.mapNotNull { it.getServiceIfCreated(GitPanelAutoFitManager::class.java) },
    )
}
