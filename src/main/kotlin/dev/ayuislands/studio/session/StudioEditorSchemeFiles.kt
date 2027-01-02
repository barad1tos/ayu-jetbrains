package dev.ayuislands.studio.session

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.impl.EditorColorsSchemeImpl
import com.intellij.openapi.util.JDOMUtil
import dev.ayuislands.theme.EditorSchemeOverrides.Recovery
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jdom.JDOMException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Observes detached copies of the IDE's saved color schemes. */
internal class StudioEditorSchemeFiles(
    private val directory: Path,
    private val extension: String,
    private val ioDispatcher: CoroutineDispatcher,
    private val saveSettings: () -> Unit,
) {
    suspend fun find(
        domain: StudioEditorSchemeDomain,
        id: String,
    ): List<Recovery.SavedScheme> =
        withContext(ioDispatcher) {
            if (Files.notExists(directory)) return@withContext emptyList()
            try {
                Files.newDirectoryStream(directory, "*$extension").use { files ->
                    files.mapNotNull { readScheme(it, domain, id) }
                }
            } catch (failure: IOException) {
                throw IllegalStateException("Could not verify saved editor schemes", failure)
            }
        }

    suspend fun save() = withContext(ioDispatcher) { saveSettings() }

    private fun readScheme(
        path: Path,
        domain: StudioEditorSchemeDomain,
        id: String,
    ): Recovery.SavedScheme? {
        val xml =
            try {
                JDOMUtil.load(path)
            } catch (failure: JDOMException) {
                throw IllegalStateException("Could not parse the saved editor scheme", failure)
            }
        val scheme = EditorColorsSchemeImpl(null).apply { readExternal(xml) }
        if (scheme.metaProperties[domain.metadataKey] != id) return null

        // readExternal drops attribute options with neither a value nor an inheritance marker.
        val roots = if (xml.name == "scheme") listOf(xml) else xml.getChildren("scheme")
        val declaredAttributes =
            roots
                .asSequence()
                .flatMap { it.getChildren("attributes") }
                .flatMap { it.getChildren("option") }
                .mapNotNull { it.getAttributeValue("name") }
                .toSet()
        return Recovery.SavedScheme(scheme, declaredAttributes)
    }

    companion object {
        fun ide(
            ioDispatcher: CoroutineDispatcher,
            configDirectory: Path = PathManager.getConfigDir(),
            saveSettings: () -> Unit = { ApplicationManager.getApplication().saveSettings() },
        ): StudioEditorSchemeFiles =
            StudioEditorSchemeFiles(
                configDirectory.resolve("colors"),
                EditorColorsManager.getColorSchemeFileExtension(),
                ioDispatcher,
                saveSettings,
            )
    }
}
