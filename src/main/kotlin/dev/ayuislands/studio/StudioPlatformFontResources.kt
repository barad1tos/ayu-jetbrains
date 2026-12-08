package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontStatus
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.studio.model.FontAvailability
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.StudioFontInventoryStore
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioFontAvailability
import dev.ayuislands.studio.ui.StudioFontContext
import dev.ayuislands.studio.ui.readFontAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val LOG = logger<StudioFontInventoryStore>()

/** Keeps installation completion with the application even if the Settings view closes. */
internal fun createStudioPlatformFontContext(
    project: Project?,
    authority: StudioApplicationState.Ready,
    scope: CoroutineScope,
): StudioFontContext =
    StudioFontContext.platform(
        project = project,
        observeAvailability = { readAcceptedFonts(authority) },
        installFont = { entry, consent, installProject, complete ->
            FontInstaller.installForInventory(
                entry,
                consent,
                installProject,
                record = { registration, recorded ->
                    scope.launch(Dispatchers.EDT, start = CoroutineStart.UNDISPATCHED) {
                        var confirmed = false
                        try {
                            confirmed = authority.fontInventory.record(registration)
                        } finally {
                            recorded(confirmed)
                        }
                    }
                },
                onComplete = complete,
            )
        },
    )

private suspend fun StudioFontInventoryStore.record(registration: FontInstaller.Registration): Boolean =
    try {
        val files = AyuIslandsState.encodeFontPaths(registration.files)
        recordInstalled(registration.family, files) is Submission.Admitted
    } catch (failure: RuntimeException) {
        failure.rethrowIfCancelled()
        LOG.warn("Could not record the installed font in Ayu Islands Settings", failure)
        false
    }

private fun readAcceptedFonts(authority: StudioApplicationState.Ready): StudioFontAvailability? {
    val document = authority.document ?: return null
    val inventory = StudioLegacyProjection.project(document, StudioTarget.Global)?.settings ?: return null
    return readFontAvailability { preset, family ->
        if (family != null) {
            FontStatus.HEALTHY
        } else {
            when (recordedFontAvailability(preset, inventory)) {
                FontAvailability.CORRUPTED -> FontStatus.CORRUPTED
                FontAvailability.MISSING_CURATED -> FontStatus.NOT_INSTALLED
                else -> FontStatus.HEALTHY
            }
        }
    }
}
