package dev.ayuislands.studio

import com.intellij.ide.AppLifecycleListener
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.ui.LicensingFacade
import dev.ayuislands.accent.ProjectLanguageRootChangeListener
import dev.ayuislands.settings.FocusedEditorContext
import dev.ayuislands.studio.session.Submission

internal class StudioStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (project.isDefault || project.isDisposed) return
        FocusedEditorContext.getInstance()
        project.service<StudioLanguageScanListener>()
        ProjectLanguageRootChangeListener.getInstance(project)
        val studio = service<StudioService>().application
        if (studio.startProject(project) is Submission.Admitted) {
            studio.finishProjectStartup(project)
        }
    }
}

internal class StudioAppListener : AppLifecycleListener {
    // An empty frame can still be about to reopen the project that owns rotation.
    override fun welcomeScreenDisplayed() {
        service<StudioService>().application.startApplication()
    }
}

internal class StudioLicenseListener : LicensingFacade.LicenseStateListener {
    override fun licenseStateChanged(facade: LicensingFacade?) {
        service<StudioService>().application.licenseChanged()
    }
}
