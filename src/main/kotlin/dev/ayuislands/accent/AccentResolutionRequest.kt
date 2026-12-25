package dev.ayuislands.accent

import dev.ayuislands.licensing.LicenseChecker

/**
 * Inputs for the accent ladder: mappings, detector lookups, hex validation,
 * and access to premium overrides. Ladder order is fixed inside
 * [AccentResolutionChainBuilder]; a request only selects the projection.
 */
internal class AccentResolutionRequest(
    val view: AccentMappingsView,
    val lookup: AccentDetectorLookup,
    val policy: AccentHexPolicy,
    val isLicensed: () -> Boolean = LicenseChecker::isLicensedOrGrace,
)
