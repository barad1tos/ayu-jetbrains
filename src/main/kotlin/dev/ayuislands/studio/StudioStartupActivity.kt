package dev.ayuislands.studio

import com.intellij.ide.AppLifecycleListener
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.ui.LicensingFacade
import dev.ayuislands.settings.FocusedEditorContext
import dev.ayuislands.studio.session.Submission

internal class StudioAppListener : AppLifecycleListener {
    override fun appFrameCreated(commandLineArgs: MutableList<String>) {
        service<StudioService>().application.startApplication()
    }
}

internal class StudioLicenseListener : LicensingFacade.LicenseStateListener {
    override fun licenseStateChanged(facade: LicensingFacade?) {
        service<StudioService>().application.licenseChanged()
    }
}

internal class StudioStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        FocusedEditorContext.getInstance()
        val studio = service<StudioService>().application
        if (studio.startProject(project) is Submission.Admitted) {
            studio.finishProjectStartup(project)
        }
    }
}
