package dev.ayuislands.font

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import org.jetbrains.annotations.TestOnly
import java.io.File
import java.io.IOException

/**
 * Filesystem delete pipeline for curated font presets.
 *
 * Separation from [FontInstaller] is deliberate — install and uninstall are
 * opposite lifecycle operations with independent test surfaces and different
 * failure modes. [FontInstaller.persistFontState] remains the sole writer of
 * `state.installedFonts` on the install path; this object is the sole remover
 * via [runUninstallPipeline].
 *
 * Pipeline:
 * 1. Consent dialog via [FontInstallConsent.confirmUninstall] — **caller responsibility**.
 *    This object ASSUMES consent has been obtained. Consent is NOT inside the
 *    pipeline because [Task.Backgroundable] queue indirection would surface the
 *    dialog from a background thread, which either deadlocks on EDT or silently
 *    skips.
 * 2. Off-EDT filesystem work in [Task.Backgroundable], matching [FontInstaller.install]'s
 *    threading.
 * 3. Reads authoritative paths from `AyuIslandsState.installedFontFiles` — never
 *    re-derives from regex.
 * 4. Rejects any persisted path not canonically under [FontInstaller.platformFontDir]
 *    (path-traversal guard). Rejection returns [UninstallResult.Failure] WITHOUT
 *    mutating state.
 * 5. State mutation on EDT: removes from `AyuIslandsState.installedFonts`, adds to
 *    `AyuIslandsState.explicitlyUninstalledFonts` (resurrection guard), clears the
 *    `AyuIslandsState.installedFontFiles` entry, calls [FontDetector.invalidateCache].
 * 6. Calls [FontPresetApplicator.revert] for the deleted family across available
 *    schemes, restoring only surfaces whose recorded ownership still matches.
 * 7. Notifies outcome — success, partial (file lock), or failure (path rejection).
 *
 * **Residual risk:** TOCTOU between canonical-path check and `File.delete()` via
 * symlink swap. Accepted — requires local fs write access to race the delete in
 * milliseconds, and the attacker can already delete the target directly.
 *
 * No exception ever escapes to the caller; `onComplete` always fires with an
 * [UninstallResult].
 */
object FontUninstaller {
    private val LOG = logger<FontUninstaller>()
    private const val NOTIFICATION_GROUP = "Ayu Islands"
    private const val NOTIFICATION_TITLE = "Ayu Islands — Font remove"
    private const val GH_ISSUES_URL = "https://github.com/AyuIslands/ayu-jetbrains/issues"

    sealed class UninstallResult {
        abstract val familyName: String

        data class Success(
            override val familyName: String,
            val filesRemoved: Int,
        ) : UninstallResult()

        /**
         * Some files could not be deleted (file lock, permission denied).
         * State was still mutated — the family is removed from `AyuIslandsState.installedFonts`
         * and added to `AyuIslandsState.explicitlyUninstalledFonts`. The stale file(s) will
         * be fully released after the next IDE restart.
         */
        data class Partial(
            override val familyName: String,
            val failedPaths: List<String>,
        ) : UninstallResult() {
            init {
                require(failedPaths.isNotEmpty()) { "Partial with no failed paths is a Success" }
            }
        }

        /**
         * Uninstall could not proceed (e.g., path-traversal guard rejected the persisted
         * paths). State was NOT mutated.
         */
        data class Failure(
            override val familyName: String,
            val message: String,
        ) : UninstallResult()
    }

    internal data class Registration(
        val family: String,
        val paths: List<String>,
    )

    private data class RemovedFiles(
        val family: String,
        val attempted: Int,
        val failed: List<String>,
    )

    fun uninstall(
        preset: FontPreset,
        project: Project?,
        onComplete: (UninstallResult) -> Unit,
    ) = queueRemoval(preset, project, onComplete) { entry, indicator, complete ->
        runUninstallPipeline(entry, project, indicator, complete)
    }

    /** Reads the caller's confirmed installation after the resource task is admitted. */
    internal fun uninstallFromInventory(
        preset: FontPreset,
        project: Project?,
        read: (FontPreset) -> Registration?,
        record: (FontRemovalFiles, (Boolean) -> Unit) -> Unit,
        onComplete: (UninstallResult) -> Unit,
    ) = queueRemoval(preset, project, onComplete) removal@{ entry, indicator, complete ->
        val registration = read(preset)
        if (registration == null) {
            finishUninstallFailure(entry, project, complete, "No installed files are recorded in Ayu Islands Settings.")
            return@removal
        }
        indicator.text = "Locating installed files…"
        val onFailure = { message: String -> finishUninstallFailure(entry, project, complete, message) }
        val paths = validateRemovalPaths(registration, onFailure) ?: return@removal
        val removal =
            try {
                captureFontRemoval(registration.family, paths)
            } catch (failure: IOException) {
                LOG.warn("Could not capture installed Font files", failure)
                onFailure("Could not read the installed font files")
                return@removal
            } catch (failure: SecurityException) {
                LOG.warn("Access denied reading installed Font files", failure)
                onFailure("Could not read the installed font files")
                return@removal
            }
        val application = ApplicationManager.getApplication()
        application.invokeLater {
            record(removal) { accepted ->
                if (accepted) {
                    application.executeOnPooledThread {
                        val remaining = remainingFontFiles(removal)
                        FontDetector.invalidateCache()
                        val removed = RemovedFiles(removal.family, removal.files.size, remaining)
                        application.invokeLater { finishUninstall(entry, project, removed, complete) }
                    }
                } else {
                    onFailure("Could not confirm removal. Reopen Ayu Islands Settings to check.")
                }
            }
        }
    }

    private fun queueRemoval(
        preset: FontPreset,
        project: Project?,
        onComplete: (UninstallResult) -> Unit,
        remove: (FontCatalog.Entry, ProgressIndicator, (UninstallResult) -> Unit) -> Unit,
    ) {
        // Non-curated presets (CUSTOM) have no install metadata to uninstall.
        // UI rows that route here are gated by fontInstalled, which is
        // force-false for non-curated; this is unreachable under normal flow.
        // Defensive log + fire onComplete with a Failure so callers tracking
        // progress don't hang waiting for a callback that never fires.
        val entry =
            FontCatalog.forPreset(preset)
                ?: run {
                    LOG.warn("FontUninstaller.uninstall called for non-curated preset $preset; ignoring")
                    // familyName uses preset.name (sentinel "CUSTOM") rather than
                    // preset.fontFamily — the latter is `DEFAULT_CUSTOM_FONT` for
                    // CUSTOM unless overridden, which would lie to telemetry/logs
                    // about "we removed JetBrains Mono" when nothing was removed.
                    onComplete(
                        UninstallResult.Failure(
                            familyName = preset.name,
                            message = "No catalog entry for preset ${preset.name} (non-curated)",
                        ),
                    )
                    return
                }
        val onBusy = { finishUninstallFailure(entry, project, onComplete, FONT_OPERATION_BUSY) }
        queueFontOperation(project, "Removing ${entry.displayName}…", onComplete, onBusy) { indicator, complete ->
            remove(entry, indicator, complete)
        }
    }

    @TestOnly
    @Suppress("LongMethod")
    internal fun runUninstallPipeline(
        entry: FontCatalog.Entry,
        project: Project?,
        indicator: ProgressIndicator,
        onComplete: (UninstallResult) -> Unit,
    ) {
        val state = AyuIslandsSettings.getInstance().state
        val family = entry.familyName
        val registration = Registration(family, AyuIslandsState.decodeFontPaths(state.installedFontFiles[family]))
        removeFiles(
            registration,
            indicator,
            onFailure = { finishUninstallFailure(entry, project, onComplete, it) },
        ) { removed ->
            ApplicationManager.getApplication().invokeLater {
                state.installedFonts.remove(family)
                state.installedFontFiles.remove(family)
                state.explicitlyUninstalledFonts.add(family)
                FontDetector.invalidateCache()

                try {
                    FontPresetApplicator.revert(family)
                } catch (e: RuntimeException) {
                    LOG.warn("FontPresetApplicator.revert() failed during uninstall of $family", e)
                }
                finishUninstall(entry, project, removed, onComplete)
            }
        }
    }

    private fun removeFiles(
        registration: Registration,
        indicator: ProgressIndicator,
        onFailure: (String) -> Unit,
        onRemoved: (RemovedFiles) -> Unit,
    ) {
        indicator.text = "Locating installed files…"
        val safePaths = validateRemovalPaths(registration, onFailure) ?: return
        indicator.text = "Removing files…"
        val failed = deleteSafely(safePaths)
        onRemoved(RemovedFiles(registration.family, safePaths.size, failed))
    }

    private fun validateRemovalPaths(
        registration: Registration,
        onFailure: (String) -> Unit,
    ): List<String>? {
        // Path-traversal guard: reject any path that escapes platformFontDir.
        // Runs BEFORE any File.delete() call so a malicious ayuIslands.xml can
        // never make us touch /etc/passwd or anywhere else.
        val platformDirCanonical =
            try {
                FontInstaller.platformFontDir().canonicalPath
            } catch (e: IOException) {
                LOG.warn("Could not canonicalize platformFontDir", e)
                onFailure("Could not resolve platform font directory")
                return null
            }

        val (safePaths, rejectedPaths) = partitionSafePaths(registration.paths, platformDirCanonical)

        if (rejectedPaths.isNotEmpty()) {
            LOG.warn(
                "Path-traversal guard rejected ${rejectedPaths.size} path(s) " +
                    "for family ${registration.family}: $rejectedPaths",
            )
            onFailure(
                "Installation record contained paths outside the font directory. " +
                    "State was not modified. Please report at $GH_ISSUES_URL.",
            )
            return null
        }
        return safePaths
    }

    private fun finishUninstall(
        entry: FontCatalog.Entry,
        project: Project?,
        removed: RemovedFiles,
        onComplete: (UninstallResult) -> Unit,
    ) {
        val (family, attempted, failed) = removed
        val result =
            if (failed.isEmpty()) {
                UninstallResult.Success(family, attempted)
            } else {
                UninstallResult.Partial(family, failed)
            }
        val type = if (failed.isEmpty()) NotificationType.INFORMATION else NotificationType.WARNING
        notifyUninstall(project, uninstallMessage(entry, attempted, failed.size), type)
        onComplete(result)
    }

    private fun partitionSafePaths(
        rawPaths: List<String>,
        platformDirCanonical: String,
    ): Pair<List<String>, List<String>> =
        rawPaths.partition { rawPath ->
            val canonical =
                try {
                    File(rawPath).canonicalPath
                } catch (e: IOException) {
                    LOG.warn("Could not canonicalize $rawPath", e)
                    return@partition false
                }
            canonical.startsWith(platformDirCanonical + File.separator)
        }

    private fun deleteSafely(safePaths: List<String>): List<String> {
        val failed = mutableListOf<String>()
        for (path in safePaths) {
            val file = File(path)
            try {
                if (file.exists() && !file.delete()) {
                    failed.add(path)
                }
            } catch (e: SecurityException) {
                LOG.warn("SecurityException deleting $path", e)
                failed.add(path)
            }
        }
        return failed
    }

    private fun finishUninstallFailure(
        entry: FontCatalog.Entry,
        project: Project?,
        onComplete: (UninstallResult) -> Unit,
        message: String,
    ) {
        ApplicationManager.getApplication().invokeLater {
            notifyUninstall(project, message, NotificationType.ERROR)
            onComplete(UninstallResult.Failure(entry.familyName, message))
        }
    }

    private fun notifyUninstall(
        project: Project?,
        message: String,
        type: NotificationType,
    ) {
        val notification = Notification(NOTIFICATION_GROUP, NOTIFICATION_TITLE, message, type)
        Notifications.Bus.notify(notification, project)
    }

    private fun uninstallMessage(
        entry: FontCatalog.Entry,
        totalPaths: Int,
        failedCount: Int,
    ): String {
        val removed = totalPaths - failedCount
        return if (failedCount == 0) {
            val plural = if (removed == 1) "" else "s"
            "${entry.displayName} removed ($removed file$plural). " +
                "Restart the IDE to fully release the JVM font registration."
        } else {
            "${entry.displayName}: $removed of $totalPaths files removed. " +
                "Remaining file(s) are in use — restart the IDE to complete removal."
        }
    }
}
