package dev.ayuislands.settings.mappings

import com.intellij.openapi.components.BaseState
import com.intellij.util.xmlb.annotations.OptionTag
import dev.ayuislands.accent.LanguageDetectionRules

/**
 * Persisted application-level accent overrides resolved in priority order:
 * project (by canonical path) > forced/detected language > language fallback >
 * project fallback for polyglot no-winner scans > global.
 *
 * Display names are kept alongside project paths so orphaned rows (path no longer
 * exists on disk) can still render meaningfully in the settings table.
 */
class AccentMappingsState : BaseState() {
    @get:OptionTag
    val projectAccents: MutableMap<String, String> by map()

    @get:OptionTag
    val languageAccents: MutableMap<String, String> by map()

    @get:OptionTag
    val projectDisplayNames: MutableMap<String, String> by map()

    @get:OptionTag
    val projectFallbackAccents: MutableMap<String, String> by map()

    @get:OptionTag
    val forcedProjectLanguages: MutableMap<String, String> by map()
    var languageFallbackAccent: String? by string(null)
    var dominanceThreshold: Float by property(LanguageDetectionRules.DEFAULT_DOMINANCE_THRESHOLD.toFloat())
    var dominanceMarginRatio: Float by property(LanguageDetectionRules.DOMINANCE_MARGIN_RATIO.toFloat())
    var dominanceFloor: Float by property(LanguageDetectionRules.DOMINANCE_FLOOR.toFloat())
    var tiebreakMinShare: Float by property(LanguageDetectionRules.TIE_BREAK_MIN_SHARE.toFloat())

    internal fun languageResolutionPolicy(): LanguageDetectionRules.ResolutionPolicy =
        LanguageDetectionRules.ResolutionPolicy.fromStored(
            dominanceThreshold,
            dominanceMarginRatio,
            dominanceFloor,
            tiebreakMinShare,
        )
}
