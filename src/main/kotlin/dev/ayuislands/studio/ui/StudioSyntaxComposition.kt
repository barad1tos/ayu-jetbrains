package dev.ayuislands.studio.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.util.Disposer
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.ContextLanguageController
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.settings.SyntaxCapabilityController
import dev.ayuislands.settings.SyntaxCapabilityState
import dev.ayuislands.settings.SyntaxLanguageResolver
import dev.ayuislands.settings.observeProjectLanguage
import dev.ayuislands.settings.runCleanupSteps
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.syntax.PrimitiveCategory
import dev.ayuislands.syntax.RgbBlend
import dev.ayuislands.syntax.SyntaxIntensityApplicator
import dev.ayuislands.syntax.SyntaxOverlayLoader
import dev.ayuislands.syntax.SyntaxPreset
import dev.ayuislands.theme.AyuEditorSchemeBinder
import java.awt.Color
import javax.swing.SwingUtilities

internal data class StudioSyntaxColors(
    val currentIgnore: Boolean,
    val draftIgnore: Boolean,
)

/** Connects the hosted Syntax controls to detached preview assets and the existing capability probe. */
internal class StudioSyntaxComposition(
    private val variant: AyuVariant,
    private val context: SettingsOpenContext,
    stage: ((DraftRecord) -> DraftRecord) -> Unit,
    private val colors: () -> StudioSyntaxColors,
    private val refreshView: () -> Unit,
) : AutoCloseable {
    private var language = DEFAULT_LANGUAGE
    private var capability: SyntaxCapabilityState? = null
    private var palette: SyntaxPalette? = null
    private var comparison: CachedComparison? = null
    private var isOpened = false
    private var isClosed = false
    private val contextLanguage = ContextLanguageController(SyntaxLanguageResolver()::resolve, ::observeProjectLanguage)
    private val capabilities =
        SyntaxCapabilityController(context.project, { result ->
            if (!isClosed) {
                capability = result
                refreshView()
            }
        })
    private val syntax = StudioSyntaxSection(languageExpanded = false, stage, ::handle)
    val content = syntax.content

    fun open() {
        if (isClosed) return
        comparison = null
        if (isOpened) return
        isOpened = true
        val initial = contextLanguage.start(context.project, context.activeFile, DEFAULT_LANGUAGE, ::chooseLanguage)
        chooseLanguage(initial)
        requestSyntaxPalette(variant) { loaded ->
            if (!isClosed) {
                palette = loaded
                refreshView()
            }
        }
    }

    fun render(
        view: StudioAccentView,
        isLicensed: Boolean,
        isSelected: Boolean,
    ) {
        syntax.render(
            StudioSyntaxView(
                view.draft.appearance,
                language,
                capability,
                palette?.categories?.get(language).orEmpty(),
                view.isEditable,
                isLicensed,
            ),
            if (isSelected) preview(view, isLicensed) else null,
        )
    }

    override fun close() {
        if (isClosed) return
        isClosed = true
        runCleanupSteps(contextLanguage::dispose, { Disposer.dispose(capabilities) }, { Disposer.dispose(syntax) })
    }

    private fun handle(action: StudioSyntaxAction) {
        when (action) {
            is StudioSyntaxAction.SelectLanguage -> {
                contextLanguage.select(action.language)
                chooseLanguage(action.language)
            }
            is StudioSyntaxAction.DiscloseLanguage -> Unit
            StudioSyntaxAction.RecoverSupport -> {
                comparison = null
                capabilities.performRecoveryAction()
            }
            StudioSyntaxAction.OpenColorScheme -> BrowserUtil.browse(COLOR_SCHEME_HELP)
            StudioSyntaxAction.Unlock -> LicenseChecker.requestLicense("Unlock custom syntax settings")
        }
    }

    private fun chooseLanguage(selected: String) {
        language = selected
        capabilities.selectLanguage(selected)
        refreshView()
    }

    private fun preview(
        view: StudioAccentView,
        isLicensed: Boolean,
    ): StudioSyntaxComparison? {
        val assets = palette ?: return null
        val input = ComparisonInput(view.accepted.syntax, view.draft.appearance.syntax, colors(), isLicensed)
        val manager = EditorColorsManager.getInstance()
        val active = manager.globalScheme
        val source =
            active.takeIf { AyuEditorSchemeBinder.matchesVariant(it.name, variant) }
                ?: manager.getScheme(AyuEditorSchemeBinder.targetSchemeName(variant))
                ?: active
        comparison?.takeIf { it.source === source && it.input == input }?.let { return it.value }
        val background = source.defaultBackground
        val editorBackground =
            if (variant != AyuVariant.LIGHT && background.rgb == Color.WHITE.rgb) {
                RgbBlend.fallbackEditorBgFor(assets.request.variantName)
            } else {
                background
            }
        val request = assets.request.copy(editorBg = editorBackground)
        val prepared =
            StudioSyntaxComparison(
                StudioSyntaxPreview.prepare(source, request, view.accepted, isLicensed, input.colors.currentIgnore),
                StudioSyntaxPreview.prepare(
                    source,
                    request,
                    view.draft.appearance,
                    isLicensed,
                    input.colors.draftIgnore,
                ),
            )
        comparison = CachedComparison(source, input, prepared)
        return prepared
    }

    private companion object {
        const val DEFAULT_LANGUAGE = "Kotlin"
        const val COLOR_SCHEME_HELP = "https://www.jetbrains.com/help/idea/configuring-colors-and-fonts.html"
    }
}

private data class ComparisonInput(
    val current: StudioFields,
    val draft: StudioFields,
    val colors: StudioSyntaxColors,
    val isLicensed: Boolean,
)

private data class CachedComparison(
    val source: EditorColorsScheme,
    val input: ComparisonInput,
    val value: StudioSyntaxComparison,
)

private data class SyntaxPalette(
    val request: SyntaxIntensityApplicator.Request,
    val categories: Map<String, Set<PrimitiveCategory>>,
)

private fun requestSyntaxPalette(
    variant: AyuVariant,
    complete: (SyntaxPalette?) -> Unit,
) {
    val application = ApplicationManager.getApplication() ?: return
    application.executeOnPooledThread {
        val palette = loadSyntaxPalette(variant)
        SwingUtilities.invokeLater { complete(palette) }
    }
}

private fun loadSyntaxPalette(variant: AyuVariant): SyntaxPalette? {
    val tag = variant.name.lowercase().replaceFirstChar(Char::uppercaseChar)
    val loader = SyntaxOverlayLoader.getInstance()
    val baseline = loader.loadBaselineForVariant(tag)
    val overlay = loader.loadOverlayForVariant(tag)
    if (baseline.isEmpty() && overlay.isEmpty()) return null
    val fallbacks = loader.fallbacksFor(tag)
    val request =
        SyntaxIntensityApplicator.Request(
            preset = SyntaxPreset.AMBIENT,
            variantName = tag,
            editorBg = RgbBlend.fallbackEditorBgFor(tag),
            baseline = baseline,
            overlay = overlay,
            fallbacks = fallbacks,
        )
    return SyntaxPalette(request, SyntaxIntensityApplicator.tunableCategories(baseline, overlay, fallbacks))
}
