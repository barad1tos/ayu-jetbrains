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
) {
    companion object {
        /**
         * Read-only diagnostics walk over persisted state, backing
         * [AccentResolver.resolveChain]: cache-only detector reads and strict
         * hex validation, so the rendered trace never claims a win for a value
         * the applicator would reject.
         */
        fun diagnostics(): AccentResolutionRequest =
            AccentResolutionRequest(
                view = PersistedAccentMappingsView(),
                lookup = AccentDetectorLookup.CacheOnlyLookup,
                policy = AccentHexPolicy.STRICT,
            )

        /**
         * Live walk over persisted state, backing [AccentResolver.resolve] and
         * [AccentResolver.source]: the detector cache may be warmed because the
         * answer is applied to the UI. [policy] stays a parameter because the
         * native and external resolve paths judge invalid hex differently
         * ([AccentHexPolicy.LENIENT] vs [AccentHexPolicy.STRICT]).
         */
        fun liveResolve(policy: AccentHexPolicy): AccentResolutionRequest =
            AccentResolutionRequest(
                view = PersistedAccentMappingsView(),
                lookup = AccentDetectorLookup.WarmingLookup,
                policy = policy,
            )
    }
}
