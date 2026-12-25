package dev.ayuislands.settings.mappings

import dev.ayuislands.accent.AccentDetectorLookup
import dev.ayuislands.accent.AccentHexPolicy
import dev.ayuislands.accent.AccentResolutionRequest
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.studio.migration.StudioFieldMapping
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.StudioFieldOwner
import dev.ayuislands.studio.persistence.AccentMappingsView
import dev.ayuislands.studio.persistence.LegacyValues
import dev.ayuislands.studio.persistence.StudioLegacyFields
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.syntax.SyntaxIntensityBaseState

internal fun AccentMappingsState.acceptedView(): AccentMappingsView {
    val fields = StudioLegacyFields.capture(AyuIslandsState(), SyntaxIntensityBaseState(), this, emptyMap())
    return AccentMappingsView(LegacyValues(LegacyStore.MAPPINGS, fields.records))
}

internal fun AccentMappingsState.testResolutionRequest(
    lookup: AccentDetectorLookup,
    policy: AccentHexPolicy,
): AccentResolutionRequest {
    val fields = StudioLegacyFields.capture(AyuIslandsState(), SyntaxIntensityBaseState(), this, emptyMap())
    val mappings = StudioFieldMapping.select(fields, StudioFieldOwner.MAPPINGS)
    return AccentResolutionRequest(StudioMappingsSnapshot(mappings, emptyList()), lookup, policy)
}
