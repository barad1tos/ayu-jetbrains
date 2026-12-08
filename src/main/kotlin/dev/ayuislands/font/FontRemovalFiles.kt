package dev.ayuislands.font

import com.intellij.openapi.diagnostic.logger
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

internal data class FontRemovalFile(
    val path: String,
    val identity: String,
)

internal data class FontRemovalFiles(
    val family: String,
    val files: List<FontRemovalFile>,
)

private val LOG = logger<FontRemovalFiles>()

/** Freeze the identity of each existing file before its installation record is dropped. */
internal fun captureFontRemoval(
    family: String,
    paths: List<String>,
): FontRemovalFiles =
    FontRemovalFiles(
        family,
        paths.distinct().mapNotNull { path ->
            fileIdentity(Path.of(path))?.let { FontRemovalFile(path, it) }
        },
    )

/** Retry confirmed removal without touching a file that replaced the original. */
internal fun completeFontRemoval(removal: FontRemovalFiles) {
    for ((path, expected) in removal.files) {
        try {
            val root = FontInstaller.platformFontDir().canonicalPath
            val file = File(path)
            if (file.canonicalPath.startsWith(root + File.separator) && fileIdentity(file.toPath()) == expected) {
                Files.deleteIfExists(file.toPath())
            }
        } catch (failure: IOException) {
            LOG.warn("Could not remove the confirmed Font file", failure)
        } catch (failure: SecurityException) {
            LOG.warn("Access denied removing the confirmed Font file", failure)
        }
    }
}

internal fun remainingFontFiles(removal: FontRemovalFiles): List<String> =
    removal.files.mapNotNull { (path, _) ->
        val absent =
            try {
                Files.notExists(Path.of(path), NOFOLLOW_LINKS)
            } catch (_: SecurityException) {
                false
            }
        path.takeUnless { absent }
    }

private fun fileIdentity(path: Path): String? {
    val attributes =
        try {
            Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        }
    if (!attributes.isRegularFile && !attributes.isSymbolicLink) throw IOException("Installed font path is not a file")
    return "${attributes.fileKey()};${attributes.creationTime()};${attributes.lastModifiedTime()};${attributes.size()}"
}
