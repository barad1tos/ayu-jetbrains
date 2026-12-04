package dev.ayuislands.studio

import com.intellij.openapi.application.PathManager
import dev.ayuislands.studio.session.StudioEditorSchemeFiles
import kotlinx.coroutines.CoroutineDispatcher
import java.nio.file.Path

internal class StudioPlatformStorage(
    val ioDispatcher: CoroutineDispatcher,
    val directory: Path = PathManager.getConfigDir(),
    val editorSchemes: StudioEditorSchemeFiles = StudioEditorSchemeFiles.ide(ioDispatcher, directory),
)
