package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import dev.ayuislands.font.FontDetector
import dev.ayuislands.font.FontPreset
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSettings
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.FontAvailability
import dev.ayuislands.studio.model.FontObservation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.session.StudioAccentObservations
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioApplyPreflight
import dev.ayuislands.studio.session.StudioEditorSchemeFiles
import dev.ayuislands.studio.session.StudioEditorSchemeTargets
import dev.ayuislands.studio.session.StudioEditorSchemes
import dev.ayuislands.studio.session.StudioFontProjection
import dev.ayuislands.studio.session.withAccent
import dev.ayuislands.studio.session.withFont
import dev.ayuislands.studio.session.withSyntax
import dev.ayuislands.studio.session.withVcs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Composes the native editor owners against the same active and registered schemes. */
internal fun StudioApplyLeases.withPlatformEditorEffects(
    ioDispatcher: CoroutineDispatcher,
    observeEntitlement: () -> LicenseEntitlement,
    files: StudioEditorSchemeFiles,
    observeAccent: StudioAccentObservations,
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
        resolveFamily = { settings ->
            withContext(ioDispatcher) { FontDetector.observeInstalledFamily(settings).getOrNull() }
        },
        observeActive = observeActive,
        observeSchemes = { FontSchemeCensus(observeRegistered()) },
    ).withSyntax(nativeContext, editor, observeEntitlement)
        .withVcs(nativeContext, editor, observeEntitlement = observeEntitlement)
        .withAccent(nativeContext, observeAccent, editorSchemes = editor)
}

/** Observe the requested font from the same JVM inventory used by the native Font owner. */
internal suspend fun EffectObservation.withPlatformFont(
    request: ApplyRequest,
    document: StudioDocument,
    context: ApplyContext,
    ioDispatcher: CoroutineDispatcher,
): EffectObservation {
    if (font != null) return this
    val appearance = StudioApplyPreflight.fontObservationTarget(request, document, context, this) ?: return this
    val settings = StudioFontProjection.settings(appearance).forApply(request.origin)
    val availability =
        settings?.let {
            withContext(ioDispatcher) { observeFontAvailability(it, document, context.observation.target.target) }
        } ?: FontAvailability.UNCONFIRMED
    return copy(font = FontObservation(appearance.font, availability))
}

private fun observeFontAvailability(
    settings: FontSettings,
    document: StudioDocument,
    target: StudioTarget,
): FontAvailability {
    val family = FontDetector.observeInstalledFamily(settings, refresh = true)
    return when {
        family.isFailure -> FontAvailability.UNCONFIRMED
        family.getOrNull() != null -> FontAvailability.AVAILABLE
        !settings.preset.isCurated -> FontAvailability.MISSING_CUSTOM
        else -> {
            val inventory = checkNotNull(StudioLegacyProjection.project(document, target)).settings
            recordedFontAvailability(settings.preset, inventory)
        }
    }
}

internal fun recordedFontAvailability(
    preset: FontPreset,
    inventory: AyuSettingsView,
): FontAvailability {
    val family =
        preset.fontAliases.firstOrNull { it in inventory.installedFonts } ?: return FontAvailability.MISSING_CURATED
    val files = AyuIslandsState.decodeFontPaths(inventory.installedFontFiles[family])
    return if (files.any { !File(it).exists() }) FontAvailability.CORRUPTED else FontAvailability.RESTART_REQUIRED
}
