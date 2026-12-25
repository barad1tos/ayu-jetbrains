package dev.ayuislands.font

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.io.HttpRequests
import dev.ayuislands.licensing.LicenseChecker
import org.jetbrains.annotations.TestOnly
import java.awt.Font
import java.awt.FontFormatException
import java.awt.GraphicsEnvironment
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.UnknownHostException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipException
import javax.net.ssl.SSLException

private typealias CompleteFontRegistration = (FontInstaller.Registration, (FontInstaller.InstallResult) -> Unit) -> Unit

/**
 * Runtime font installer. Downloads a font archive from GitHub (or a direct URL),
 * extracts the required TTF/OTF file, copies it into the platform user-level
 * font directory, and registers it with the JVM. The caller confirms that the
 * application inventory recorded the installation.
 *
 * Download, extraction, copying and registration run in a [Task.Backgroundable].
 * The caller's completion path starts on the EDT and records the installation.
 *
 * Runtime pipeline failures map to distinct notifications. Invalid caller
 * preconditions, such as a non-canonical catalog entry or mismatched install
 * consent, fail fast before a background task is queued.
 */
object FontInstaller {
    private val LOG = logger<FontInstaller>()

    private const val NOTIFICATION_GROUP = "Ayu Islands"
    private const val NOTIFICATION_TITLE = "Ayu Islands — Font install"

    enum class FailureKind {
        OFFLINE,
        HTTP_ERROR,
        ASSET_NOT_FOUND,
        EXTRACTION_FAILED,
        REGISTER_FAILED,
        PERMISSION_DENIED,
        DROPDOWN_STALE,
        APPLY_FAILED,
        INVENTORY_UNCONFIRMED,
        PREMIUM_REQUIRED,
        BUSY,
        UNKNOWN,
    }

    sealed class InstallResult {
        data class Success(
            val familyName: String,
        ) : InstallResult()

        data class Failure(
            val kind: FailureKind,
            val message: String,
        ) : InstallResult()
    }

    internal data class Registration(
        val family: String,
        val files: List<File>,
        val availableInJvm: Boolean,
    )

    /** Keeps the resource task until the caller confirms the registration from its own inventory. */
    internal fun installForInventory(
        entry: FontCatalog.Entry,
        consent: FontInstallConsent.InstallConsent,
        project: Project?,
        record: (Registration, (Boolean) -> Unit) -> Unit,
        onComplete: (InstallResult) -> Unit,
    ) = queueInstall(entry, consent, project, onComplete) { registration, complete ->
        ApplicationManager.getApplication().invokeLater {
            record(registration) { recorded ->
                FontDetector.invalidateCache()
                if (recorded) {
                    complete(InstallResult.Success(registration.family))
                } else {
                    fail(entry, project, FailureKind.INVENTORY_UNCONFIRMED, complete, null)
                }
            }
        }
    }

    private fun queueInstall(
        entry: FontCatalog.Entry,
        consent: FontInstallConsent.InstallConsent,
        project: Project?,
        onComplete: (InstallResult) -> Unit,
        register: CompleteFontRegistration,
    ) {
        FontCatalog.requireCanonicalEntry(entry)
        require(consent.matches(entry)) {
            "Install consent does not match ${entry.preset.name}"
        }
        if (!LicenseChecker.isLicensedOrGrace()) {
            fail(entry, project, FailureKind.PREMIUM_REQUIRED, onComplete, null)
            return
        }
        val onBusy = { fail(entry, project, FailureKind.BUSY, onComplete, null) }
        queueFontOperation(project, "Installing ${entry.displayName}…", onComplete, onBusy) { indicator, complete ->
            runPipeline(entry, project, indicator, register, complete)
        }
    }

    private fun runPipeline(
        entry: FontCatalog.Entry,
        project: Project?,
        indicator: ProgressIndicator,
        register: CompleteFontRegistration,
        onComplete: (InstallResult) -> Unit,
    ) {
        val preset = entry.preset
        indicator.text = "Resolving download URL…"
        val url = resolveDownloadUrl(entry)

        indicator.text = "Downloading ${entry.displayName}…"
        indicator.isIndeterminate = false
        val zipFile = cachedZipFile(url, preset)
        try {
            downloadZip(url, zipFile, indicator)
        } catch (e: IOException) {
            return fail(entry, project, downloadFailureKind(e), onComplete, e)
        }

        indicator.text = "Unpacking…"
        val extractDir =
            File(PathManager.getTempPath(), "ayu-fonts/extracted-${preset.name}").apply { mkdirs() }
        val extracted: List<File>
        try {
            extracted = extractFonts(zipFile, extractDir, entry)
        } catch (e: IOException) {
            return fail(entry, project, extractionFailureKind(e, zipFile), onComplete, e)
        }

        val font: Font
        val installedFiles: List<File>
        try {
            // Load the font before replacing any user files. The stream form retains its own bytes.
            font =
                try {
                    extracted.first().inputStream().use { Font.createFont(Font.TRUETYPE_FONT, it) }
                } catch (e: FontFormatException) {
                    return fail(entry, project, FailureKind.REGISTER_FAILED, onComplete, e)
                } catch (e: IOException) {
                    return fail(entry, project, FailureKind.REGISTER_FAILED, onComplete, e)
                }
            indicator.text = "Installing…"
            installedFiles =
                try {
                    copyToPlatformFontDir(extracted)
                } catch (e: IOException) {
                    return fail(entry, project, FailureKind.PERMISSION_DENIED, onComplete, e)
                }
        } finally {
            cleanupQuietly(extractDir)
        }
        val graphics = GraphicsEnvironment.getLocalGraphicsEnvironment()
        graphics.registerFont(font)
        val canonicalFamily = font.family
        LOG.info("Font installed: $canonicalFamily (preset=${preset.name})")
        val families = graphics.availableFontFamilyNames
        val registration =
            Registration(
                canonicalFamily,
                installedFiles,
                entry.familyName in families || canonicalFamily in families,
            )
        if (!registration.availableInJvm) {
            notify(entry, project, FailureKind.DROPDOWN_STALE, NotificationType.WARNING)
        }
        register(registration, onComplete)
    }

    @TestOnly
    internal fun resolveDownloadUrl(entry: FontCatalog.Entry): String =
        try {
            FontAssetResolver().resolve(entry)
        } catch (e: RuntimeException) {
            LOG.warn("FontAssetResolver threw unexpectedly", e)
            entry.fallbackUrl
        }

    @TestOnly
    internal fun cachedZipFile(
        url: String,
        preset: FontPreset,
    ): File {
        val cacheDir = File(PathManager.getTempPath(), "ayu-fonts").apply { mkdirs() }
        return File(cacheDir, url.substringAfterLast('/').ifBlank { "${preset.name}.zip" })
    }

    /** Downloads the zip unless a valid cached copy already exists. */
    @TestOnly
    @Throws(IOException::class)
    internal fun downloadZip(
        url: String,
        zipFile: File,
        indicator: ProgressIndicator,
    ) {
        if (!zipFile.exists() || zipFile.length() == 0L) {
            HttpRequests
                .request(url)
                .productNameAsUserAgent()
                .connect<Any?> { request ->
                    request.saveToFile(zipFile, indicator)
                    null
                }
        }
    }

    @TestOnly
    internal fun downloadFailureKind(exception: IOException): FailureKind =
        when (exception) {
            is UnknownHostException, is SocketException, is SSLException -> FailureKind.OFFLINE
            else -> FailureKind.HTTP_ERROR
        }

    /** Extracts font files from the archive. */
    @TestOnly
    @Throws(IOException::class)
    internal fun extractFonts(
        zipFile: File,
        extractDir: File,
        entry: FontCatalog.Entry,
    ): List<File> =
        try {
            FontArchiveExtractor.extract(zipFile, extractDir, entry.filesToKeep)
        } catch (e: FontArchiveException) {
            throw IOException(e.message, e)
        }

    @TestOnly
    internal fun extractionFailureKind(
        exception: IOException,
        zipFile: File,
    ): FailureKind {
        val archiveCause = exception.cause
        if (archiveCause is FontArchiveException &&
            archiveCause.message?.contains("No matching files") == true
        ) {
            return FailureKind.ASSET_NOT_FOUND
        }
        if ((exception is ZipException || exception.cause is ZipException) && !zipFile.delete()) {
            LOG.warn("Failed to delete corrupt cache: $zipFile")
        }
        return FailureKind.EXTRACTION_FAILED
    }

    /**
     * Copies extracted font files into a destination directory.
     * Defaults to the platform user-level font directory; tests pass a temp dir
     * to avoid polluting the user's real font folder.
     */
    @TestOnly
    @Throws(IOException::class)
    internal fun copyToPlatformFontDir(
        extracted: List<File>,
        destDir: File = platformFontDir(),
    ): List<File> {
        if (!destDir.exists()) destDir.mkdirs()
        if (!destDir.canWrite()) {
            throw AccessDeniedException(destDir.absolutePath)
        }
        return extracted.map { source ->
            val target = File(destDir, source.name)
            Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            target
        }
    }

    @TestOnly
    internal fun cleanupQuietly(directory: File) {
        try {
            directory.deleteRecursively()
        } catch (exception: IOException) {
            LOG.debug("Failed to clean up extraction directory: $directory", exception)
        }
    }

    private fun fail(
        entry: FontCatalog.Entry,
        project: Project?,
        kind: FailureKind,
        onComplete: (InstallResult) -> Unit,
        cause: Throwable?,
    ) {
        if (cause != null) {
            LOG.warn("Font install failed: ${entry.displayName} / $kind", cause)
        } else {
            LOG.warn("Font install failed: ${entry.displayName} / $kind")
        }
        val message = notify(entry, project, kind, NotificationType.ERROR)
        ApplicationManager.getApplication().invokeLater {
            onComplete(InstallResult.Failure(kind, message))
        }
    }

    internal fun notify(
        entry: FontCatalog.Entry,
        project: Project?,
        kind: FailureKind,
        type: NotificationType,
    ): String {
        val base = installMessage(kind, entry)
        val full =
            if (SystemInfo.isMac && kind in BREW_HINT_KINDS) {
                "$base\n\nAlternative: run `brew install --cask ${entry.brewCaskSlug}` in Terminal."
            } else {
                base
            }
        val notification = Notification(NOTIFICATION_GROUP, NOTIFICATION_TITLE, full, type)
        Notifications.Bus.notify(notification, project)
        return full
    }

    @TestOnly
    internal fun platformFontDir(): File {
        val home = System.getProperty("user.home")
        return when {
            SystemInfo.isMac -> File(home, "Library/Fonts")
            SystemInfo.isWindows -> {
                val localAppData = System.getenv("LOCALAPPDATA") ?: "$home\\AppData\\Local"
                File(localAppData, "Microsoft\\Windows\\Fonts")
            }
            else -> File(home, ".local/share/fonts")
        }
    }
}

private const val GH_ISSUES_URL = "https://github.com/AyuIslands/ayu-jetbrains/issues"

private val BREW_HINT_KINDS =
    setOf(
        FontInstaller.FailureKind.OFFLINE,
        FontInstaller.FailureKind.HTTP_ERROR,
        FontInstaller.FailureKind.ASSET_NOT_FOUND,
        FontInstaller.FailureKind.EXTRACTION_FAILED,
    )

private fun installMessage(
    kind: FontInstaller.FailureKind,
    entry: FontCatalog.Entry,
): String =
    when (kind) {
        FontInstaller.FailureKind.OFFLINE ->
            "Can't reach GitHub. Check your connection and try again."
        FontInstaller.FailureKind.HTTP_ERROR ->
            "GitHub didn't return the expected asset. Report at $GH_ISSUES_URL — we'll ship a fix."
        FontInstaller.FailureKind.ASSET_NOT_FOUND ->
            "GitHub didn't return the expected asset. Report at $GH_ISSUES_URL — we'll ship a fix."
        FontInstaller.FailureKind.EXTRACTION_FAILED ->
            "Download was corrupted. Try again, or report at $GH_ISSUES_URL."
        FontInstaller.FailureKind.REGISTER_FAILED ->
            "Font file rejected by the JVM. Please report at $GH_ISSUES_URL."
        FontInstaller.FailureKind.PERMISSION_DENIED ->
            "Can't write to ${FontInstaller.platformFontDir().absolutePath}. Check folder permissions."
        FontInstaller.FailureKind.DROPDOWN_STALE ->
            "Font installed. Restart IDE to use it in the editor."
        FontInstaller.FailureKind.APPLY_FAILED ->
            "Installed, but couldn't apply automatically. " +
                "Open Settings → Editor → Font to pick ${entry.familyName}."
        FontInstaller.FailureKind.INVENTORY_UNCONFIRMED ->
            "Font files were installed. Reopen Ayu Islands Settings to check the installation record."
        FontInstaller.FailureKind.PREMIUM_REQUIRED ->
            "Ayu Islands Pro license is required to install or reinstall fonts from Settings."
        FontInstaller.FailureKind.BUSY -> FONT_OPERATION_BUSY
        FontInstaller.FailureKind.UNKNOWN ->
            "Unexpected error. Please report at $GH_ISSUES_URL."
    }
