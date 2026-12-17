package dev.ayuislands.studio

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import dev.ayuislands.accent.ProjectLanguageDetectionListener
import dev.ayuislands.accent.ScanOutcome

/** Refreshes the focused project's Studio accent when the language detector publishes a settled verdict. */
@Service(Service.Level.PROJECT)
internal class StudioLanguageScanListener(
    project: Project,
) : Disposable {
    init {
        project.messageBus.connect(this).subscribe(
            ProjectLanguageDetectionListener.TOPIC,
            ProjectLanguageDetectionListener { outcome ->
                when (outcome) {
                    is ScanOutcome.Detected, ScanOutcome.Polyglot ->
                        service<StudioService>().application.platform.refreshLanguageAccent(project)

                    ScanOutcome.Unavailable -> Unit
                }
            },
        )
    }

    override fun dispose() = Unit
}
