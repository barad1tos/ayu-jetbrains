package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.ChromeBaseColors
import dev.ayuislands.accent.ChromeTarget
import dev.ayuislands.accent.ChromeTintSnapshot
import dev.ayuislands.accent.TintIntensity
import dev.ayuislands.accent.UiDefaultsOwnership.PreparedOverride
import dev.ayuislands.accent.UiOverrideValue
import dev.ayuislands.accent.conflict.ConflictRegistry
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.accent.registeredChromeElements
import dev.ayuislands.studio.persistence.AyuSettingsView
import java.awt.Color

internal class StudioChromeTint(
    settings: AyuSettingsView,
    context: AccentContext?,
    licensed: Boolean,
) {
    private val allowsChrome =
        context != null && (context != AccentContext.External || settings.externalThemeChromeTintEnabled)
    private val snapshot =
        ChromeTintSnapshot(
            chromeStatusBar = settings.chromeStatusBar,
            chromeMainToolbar = settings.chromeMainToolbar,
            chromeToolWindowStripe = settings.chromeToolWindowStripe,
            chromeNavBar = settings.chromeNavBar,
            chromePanelBorder = settings.chromePanelBorder,
            intensity = TintIntensity.of(settings.chromeTintIntensity),
            chromeTintingEnabled = licensed && allowsChrome && settings.chromeTintingEnabled,
        )
    private val forceOverrides = settings.forceOverrides

    fun capture(accent: Color?): StudioChromeDefaults {
        val elements = registeredChromeElements()
        val backgrounds = mutableMapOf<String, Color>()
        val peerTints = mutableMapOf<ChromeTarget, Color>()
        val values =
            buildMap {
                if (accent == null) return@buildMap
                for (element in elements) {
                    if (snapshot.isToggleEnabled(element.id) != true) continue
                    val conflict = ConflictRegistry.getConflictFor(element.id)
                    if (conflict != null && element.id.name !in forceOverrides) continue
                    val tint = element.prepareTintColors(accent, snapshot.intensity) ?: continue
                    backgrounds.putAll(tint.backgrounds)
                    tint.peerTarget?.let { peerTints[it] = tint.backgrounds.values.first() }
                    tint.backgrounds.entries.forEach { put(it.key, UiOverrideValue(it.value)) }
                    tint.clearedBackgrounds.forEach { key -> put(key, UiOverrideValue(null)) }
                    tint.foregrounds.entries.forEach { put(it.key, UiOverrideValue(it.value)) }
                }
            }
        return StudioChromeDefaults(
            elements.flatMap { it.tintKeys },
            elements.flatMap { it.tintBackgroundKeys }.toSet(),
            values,
            backgrounds,
            peerTints,
        )
    }
}

internal class StudioChromeDefaults(
    val keys: List<String>,
    private val backgroundKeys: Set<String>,
    val values: Map<String, UiOverrideValue>,
    private val backgrounds: Map<String, Color>,
    val peerTints: Map<ChromeTarget, Color>,
) {
    /** Update the stock-color cache only for background writes that survived settlement. */
    fun accept(prepared: PreparedOverride) {
        val target = prepared.observation.target
        val key = prepared.observation.key
        if (key !in backgroundKeys || !target.isCurrent()) return
        if (readRawUiDefault(target.defaults, key) !== prepared.planned) return
        val tint = backgrounds[key]
        if (tint == null) {
            ChromeBaseColors.forgetPluginTint(key)
        } else if (tint === prepared.planned) {
            ChromeBaseColors.rememberPluginTint(key, tint)
        }
    }
}
