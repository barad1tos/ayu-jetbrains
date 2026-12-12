package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontPreset
import dev.ayuislands.font.FontStatus
import dev.ayuislands.font.FontUninstaller
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.studio.model.FontAvailability
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.StudioFontInventoryStore
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioFontCommand
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioCuratedFont
import dev.ayuislands.studio.ui.StudioFontAvailability
import dev.ayuislands.studio.ui.StudioFontContext
import dev.ayuislands.studio.ui.StudioFontInstall
import dev.ayuislands.studio.ui.readFontAvailability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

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
        installFont = scope.studioFontInstaller(authority.fontInventory::recordRegistration),
        removeFont = { preset, removeProject, complete ->
            FontUninstaller.uninstallFromInventory(
                preset,
                removeProject,
                read = { authority.fontSettings()?.managedFontRegistration(it) },
                record = { removal, recorded ->
                    scope.confirmInventory(recorded) {
                        val command = StudioFontCommand.Remove(StudioNativeChange.FontRemoval(removal))
                        val result = authority.coordinator.submitFont(command, UUID.randomUUID())
                        val settlement = (result as? Submission.Admitted)?.result?.settlement
                        settlement is ApplySettlement.Accepted || settlement is ApplySettlement.AcceptedCleanupPending
                    }
                },
                onComplete = complete,
            )
        },
    )

internal fun CoroutineScope.studioFontInstaller(
    record: suspend (FontInstaller.Registration) -> Submission<StudioDocument>,
    selectAvailableFont: ((FontPreset) -> Unit)? = null,
): StudioFontInstall =
    { entry, consent, project, onComplete ->
        FontInstaller.installForInventory(
            entry,
            consent,
            project,
            record = { registration, recorded ->
                confirmInventory(
                    recorded = { confirmed ->
                        recorded(confirmed)
                        if (confirmed && registration.availableInJvm) selectAvailableFont?.invoke(entry.preset)
                    },
                ) { record(registration) is Submission.Admitted }
            },
            onComplete = onComplete,
        )
    }

internal suspend fun StudioFontInventoryStore.recordRegistration(
    registration: FontInstaller.Registration,
): Submission<StudioDocument> =
    recordInstalled(registration.family, AyuIslandsState.encodeFontPaths(registration.files))

private fun CoroutineScope.confirmInventory(
    recorded: (Boolean) -> Unit,
    record: suspend () -> Boolean,
) {
    launch(Dispatchers.EDT, start = CoroutineStart.UNDISPATCHED) {
        var confirmed = false
        try {
            confirmed = record()
        } catch (failure: RuntimeException) {
            failure.rethrowIfCancelled()
            LOG.warn("Could not update the font inventory in Ayu Islands Settings", failure)
        } finally {
            recorded(confirmed)
        }
    }
}

private fun AyuSettingsView.managedFontRegistration(preset: FontPreset): FontUninstaller.Registration? =
    preset.fontAliases.firstNotNullOfOrNull { family ->
        if (family !in installedFonts) return@firstNotNullOfOrNull null
        val paths = AyuIslandsState.decodeFontPaths(installedFontFiles[family])
        paths.takeIf(List<String>::isNotEmpty)?.let { FontUninstaller.Registration(family, it) }
    }

private fun StudioApplicationState.Ready.fontSettings(): AyuSettingsView? =
    document?.let { StudioLegacyProjection.project(it, StudioTarget.Global)?.settings }

private fun readAcceptedFonts(authority: StudioApplicationState.Ready): StudioFontAvailability? {
    val inventory = authority.fontSettings() ?: return null
    return readFontAvailability { preset, family ->
        val status =
            if (family != null) {
                FontStatus.HEALTHY
            } else {
                when (recordedFontAvailability(preset, inventory)) {
                    FontAvailability.CORRUPTED -> FontStatus.CORRUPTED
                    FontAvailability.MISSING_CURATED -> FontStatus.NOT_INSTALLED
                    else -> FontStatus.HEALTHY
                }
            }
        StudioCuratedFont(status, family, canDelete = inventory.managedFontRegistration(preset) != null)
    }
}
