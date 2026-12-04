package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioEditorSchemeFiles
import dev.ayuislands.studio.session.StudioEditorSchemeTargets
import dev.ayuislands.studio.session.StudioEditorSchemes
import dev.ayuislands.studio.session.withSyntax
import dev.ayuislands.studio.session.withVcs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Composes Syntax and VCS against the same registered editor schemes and entitlement observation. */
internal fun StudioApplyLeases.withPlatformEditorEffects(
    ioDispatcher: CoroutineDispatcher,
    observeEntitlement: () -> LicenseEntitlement,
    files: StudioEditorSchemeFiles = StudioEditorSchemeFiles.ide(ioDispatcher),
): StudioApplyLeases {
    val editor =
        StudioEditorSchemes(
            observe = {
                val manager = EditorColorsManager.getInstance()
                StudioEditorSchemeTargets(manager.activeVisibleScheme, StudioList(manager.allSchemes.asList()))
            },
            ioDispatcher = ioDispatcher,
            files = files,
        )
    val nativeContext = Dispatchers.EDT
    return withSyntax(nativeContext, editor, observeEntitlement)
        .withVcs(nativeContext, editor, observeEntitlement = observeEntitlement)
}
