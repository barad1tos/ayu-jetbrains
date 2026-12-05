package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.ProjectManager
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.commitpanel.CommitPanelAutoFitManager
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.gitpanel.GitPanelAutoFitManager
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioWorkspaceOperation
import dev.ayuislands.studio.session.StudioWorkspaceSelection
import dev.ayuislands.studio.session.withWorkspaceEffects
import kotlinx.coroutines.Dispatchers

internal fun StudioApplyLeases.withPlatformWorkspaceEffects(
    observeEntitlement: () -> LicenseEntitlement,
): StudioApplyLeases =
    withWorkspaceEffects(
        nativeContext = Dispatchers.EDT,
        observeTargets = ::observeWorkspaceTargets,
        observeEntitlement = observeEntitlement,
    )

@RequiresEdt
private fun observeWorkspaceTargets(selection: StudioWorkspaceSelection): StudioWorkspaceOperation.Targets {
    val projects = ProjectManager.getInstance().openProjects.filterNot { it.isDisposed }
    val needsCommit =
        (WorkspaceSurface.COMMIT in selection.widths || selection.isCommitRendererSelected) &&
            PanelWidthMode.fromString(selection.settings.commit.mode) != PanelWidthMode.DEFAULT
    val needsGit =
        WorkspaceSurface.GIT in selection.widths &&
            PanelWidthMode.fromString(selection.settings.git.mode) != PanelWidthMode.DEFAULT
    return StudioWorkspaceOperation.Targets(
        editors = projects.mapNotNull { it.getServiceIfCreated(EditorScrollbarManager::class.java) },
        projects = projects.mapNotNull { it.getServiceIfCreated(ProjectViewScrollbarManager::class.java) },
        commits =
            projects.mapNotNull {
                if (needsCommit) {
                    CommitPanelAutoFitManager.getInstance(it)
                } else {
                    it.getServiceIfCreated(CommitPanelAutoFitManager::class.java)
                }
            },
        git =
            projects.mapNotNull {
                if (needsGit) {
                    GitPanelAutoFitManager.getInstance(it)
                } else {
                    it.getServiceIfCreated(GitPanelAutoFitManager::class.java)
                }
            },
    )
}
