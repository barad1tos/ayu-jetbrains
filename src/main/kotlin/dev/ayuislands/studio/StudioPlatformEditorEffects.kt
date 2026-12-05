package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import dev.ayuislands.font.FontDetector
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSettings
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.session.StudioAccentObservation
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioEditorSchemeFiles
import dev.ayuislands.studio.session.StudioEditorSchemeTargets
import dev.ayuislands.studio.session.StudioEditorSchemes
import dev.ayuislands.studio.session.withAccent
import dev.ayuislands.studio.session.withFont
import dev.ayuislands.studio.session.withSyntax
import dev.ayuislands.studio.session.withVcs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Composes the native editor owners against the same active and registered schemes. */
internal fun StudioApplyLeases.withPlatformEditorEffects(
    ioDispatcher: CoroutineDispatcher,
    observeEntitlement: () -> LicenseEntitlement,
    files: StudioEditorSchemeFiles,
    observeAccent: suspend (AcceptancePlan.Commit) -> StudioAccentObservation,
): StudioApplyLeases {
    val observeActive = { EditorColorsManager.getInstance().activeVisibleScheme }
    val observeRegistered = { EditorColorsManager.getInstance().allSchemes }
    val editor =
        StudioEditorSchemes(
            observe = {
                StudioEditorSchemeTargets(observeActive(), StudioList(observeRegistered().asList()))
            },
            ioDispatcher = ioDispatcher,
            files = files,
        )
    val nativeContext = Dispatchers.EDT
    return withFont(
        nativeContext,
        resolveFamily = { settings -> withContext(ioDispatcher) { installedFamily(settings) } },
        observeActive = observeActive,
        observeSchemes = { FontSchemeCensus(observeRegistered()) },
    ).withSyntax(nativeContext, editor, observeEntitlement)
        .withVcs(nativeContext, editor, observeEntitlement = observeEntitlement)
        .withAccent(nativeContext, observeAccent, editorSchemes = editor)
}

private fun installedFamily(settings: FontSettings): String? =
    if (settings.preset.isCurated) {
        FontDetector.resolveFamily(settings.preset)
    } else {
        settings.fontFamily.takeIf(FontDetector::isFamilyInstalled)
    }
