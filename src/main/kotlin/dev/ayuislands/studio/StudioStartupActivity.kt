package dev.ayuislands.studio

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import dev.ayuislands.settings.FocusedEditorContext
import dev.ayuislands.studio.session.Submission

internal class StudioStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        FocusedEditorContext.getInstance()
        val studio = service<StudioService>().application
        if (studio.startProject(project) is Submission.Admitted) {
            studio.finishProjectStartup(project)
        }
    }
}
