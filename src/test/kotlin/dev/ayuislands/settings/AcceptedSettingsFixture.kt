package dev.ayuislands.settings

import dev.ayuislands.settings.mappings.AccentMappingsState
import dev.ayuislands.studio.migration.StudioFieldMapping
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.LegacyValues
import dev.ayuislands.studio.persistence.StudioLegacyFields
import dev.ayuislands.syntax.SyntaxIntensityBaseState

/** Projects a detached fixture into the same immutable shape read by production consumers. */
internal fun AyuIslandsState.acceptedTestView(): AyuSettingsView {
    val captured = StudioLegacyFields.capture(this, SyntaxIntensityBaseState(), AccentMappingsState(), emptyMap())
    return AyuSettingsView(
        LegacyValues(LegacyStore.SETTINGS, captured.records),
        StudioFieldMapping.appearance(captured),
        SystemAccentPolicy.BY_PROFILE,
    )
}
