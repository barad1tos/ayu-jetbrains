package dev.ayuislands.studio.session

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.ApplyCandidate
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyPreflight
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftIntent
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FontAvailability
import dev.ayuislands.studio.model.GlowAvailability
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.LimitationReason
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioGlowSelection
import dev.ayuislands.studio.model.StudioIntegrationSelection
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StudioLegacyProjection

internal object StudioApplyPreflight {
    fun fontObservationTarget(
        request: ApplyRequest,
        latest: StudioDocument,
        context: ApplyContext,
        effects: EffectObservation,
    ): AppearanceSnapshot? {
        val candidate = StudioApplyCandidate.plan(request, latest, context) as? ApplyCandidate.Ready ?: return null
        val target = context.observation.target
        val requested = StudioEffectPolicy.route(latest, candidate, target, request.themeChoice)
        val limitations = effects.limitations.filter { it.owner in requested.owners }
        return fontAppearance(candidate, allowedRoute(requested, limitations), target.target)
    }

    fun plan(
        request: ApplyRequest,
        latest: StudioDocument,
        context: ApplyContext,
        effects: EffectObservation,
    ): ApplyPreflight =
        when (val candidate = StudioApplyCandidate.plan(request, latest, context)) {
            is ApplyCandidate.Blocked -> ApplyPreflight.Blocked(candidate.reason)
            is ApplyCandidate.Review -> ApplyPreflight.Review(candidate.items)
            is ApplyCandidate.Ready -> preflight(request, latest, context, effects, candidate)
        }

    private fun preflight(
        request: ApplyRequest,
        latest: StudioDocument,
        context: ApplyContext,
        effects: EffectObservation,
        candidate: ApplyCandidate.Ready,
    ): ApplyPreflight {
        val target = context.observation.target
        val requested = StudioEffectPolicy.route(latest, candidate, target, request.themeChoice)
        val limitations = effects.limitations.filter { it.owner in requested.owners }
        val route = allowedRoute(requested, limitations)
        if (request.themeChoice != null && EffectOwner.SYSTEM !in route.owners) {
            return ApplyPreflight.Blocked(AcceptanceBlock.INVALID_REQUEST)
        }
        val appearance = fontAppearance(candidate, route, target.target)
        val font = appearance?.font
        if (font != null && (effects.font == null || StudioAcceptanceMerge.changed(effects.font.requested, font))) {
            return ApplyPreflight.Blocked(AcceptanceBlock.FONT_REFRESH)
        }
        val observed = effects.native.filter { it.owner in route.owners }
        val approved = observed.associateWith { change -> request.choices.native.singleOrNull { it.change == change } }
        val review = approved.filterValues { it == null }.keys.map(AcceptanceReview::Native)
        if (review.isNotEmpty()) return ApplyPreflight.Review(StudioList(review))

        if (font != null) {
            fontRequirement(requireNotNull(effects.font).availability)?.let { return ApplyPreflight.Blocked(it) }
        }
        if (effects.rotationAvailability == null && rotationObservationRequired(latest, candidate, target)) {
            return ApplyPreflight.Blocked(AcceptanceBlock.ROTATION_REFRESH)
        }

        val glowAvailability =
            effects.rotationAvailability
                ?.current
                ?.takeIf { EffectOwner.GLOW in route.owners }
                ?.let { GlowAvailability(it.entitlement, isExternalTheme = it.variant == null) }
        val glowAdvisory = glowLimitation(candidate, route, target.target, glowAvailability, limitations)
        return ApplyPreflight.Ready(
            candidate = candidate,
            route =
                if (request.origin == ApplyOrigin.ONBOARDING && appearance != null) {
                    route.copy(fontSelection = StudioFontProjection.settings(appearance).forApply(request.origin))
                } else {
                    route
                },
            limitations = StudioList(limitations + listOfNotNull(glowAdvisory)),
            native = StudioList(approved.values.filterNotNull()),
            lease =
                AcceptanceLease(
                    latest.header.revision,
                    target.generation,
                    effects.capabilityRevision,
                    glowAvailability,
                ),
            rotationAvailability = effects.rotationAvailability,
        )
    }

    private fun glowLimitation(
        candidate: ApplyCandidate.Ready,
        route: StudioEffectRoute,
        target: StudioTarget,
        availability: GlowAvailability?,
        limitations: List<EffectLimitation>,
    ): EffectLimitation? {
        if (availability == null || limitations.any { it.owner == EffectOwner.GLOW }) return null
        val settings = requireNotNull(StudioLegacyProjection.project(candidate.document, target)).settings
        if (!settings.glowEnabled) return null
        val isExternalTheme =
            route.themeChoice?.let { AyuVariant.fromThemeName(it.selected) == null } ?: availability.isExternalTheme
        val reason =
            when (availability.entitlement) {
                LicenseEntitlement.UNLICENSED -> LimitationReason.PRO_REQUIRED
                LicenseEntitlement.LICENSED ->
                    LimitationReason.EXTERNAL_THEME.takeIf { isExternalTheme && !settings.allowsExternalGlow() }
                LicenseEntitlement.UNKNOWN -> null
            }
        return reason?.let { EffectLimitation(EffectOwner.GLOW, it, blocksEffect = false) }
    }

    private fun rotationObservationRequired(
        latest: StudioDocument,
        candidate: ApplyCandidate.Ready,
        target: TargetObservation,
    ): Boolean {
        if (target.presence != TargetPresence.ACTIVE) return false
        val previous = requireNotNull(StudioTargets.current(latest, target.target))
        val proposed = requireNotNull(StudioTargets.current(candidate.document, target.target))
        val before = StudioAccentPolicy.rotationPreferences(previous.appearance, latest.shared.systemAccentPolicy)
        val policy = candidate.document.shared.systemAccentPolicy
        val after = StudioAccentPolicy.rotationPreferences(proposed.appearance, policy)
        return (before.intent.enabled || after.intent.enabled) &&
            (before != after || candidate.draft.tracking.intent == DraftIntent.FULL_PROFILE)
    }

    fun allowedRoute(
        requested: StudioEffectRoute,
        limitations: List<EffectLimitation>,
    ): StudioEffectRoute {
        val blocked = limitations.filter { it.blocksEffect }.map { it.owner }.toSet()
        val glow = allowedGlow(requested.glow, blocked)
        val owners = requested.owners.filter { it !in blocked && (it != EffectOwner.GLOW || requiresGlow(glow)) }
        return requested.copy(
            owners = StudioList(owners),
            workspace = if (EffectOwner.WORKSPACE in owners) requested.workspace else StudioList(emptyList()),
            integrations = if (EffectOwner.ACCENT in owners) requested.integrations else StudioIntegrationSelection(),
            glow = glow,
            syncAppearance = EffectOwner.SYSTEM in owners && requested.syncAppearance,
            accentGeometryOnly = EffectOwner.ACCENT in owners && requested.accentGeometryOnly,
        )
    }

    private fun allowedGlow(
        selection: StudioGlowSelection,
        blocked: Set<EffectOwner>,
    ): StudioGlowSelection {
        val reclassify = EffectOwner.ACCENT !in blocked && selection.shouldReclassifyLanguage
        if (EffectOwner.GLOW in blocked) return StudioGlowSelection(shouldReclassifyLanguage = reclassify)
        return selection.copy(
            dependencies =
                StudioList(
                    selection.dependencies.filter {
                        it != GlowDependency.ACCENT ||
                            EffectOwner.ACCENT !in blocked
                    },
                ),
            shouldReclassifyLanguage = reclassify,
            affectsPeerAccents = EffectOwner.ACCENT !in blocked && selection.affectsPeerAccents,
        )
    }

    private fun requiresGlow(selection: StudioGlowSelection): Boolean =
        selection.fields.isNotEmpty() || selection.dependencies.isNotEmpty()

    private fun fontAppearance(
        candidate: ApplyCandidate.Ready,
        route: StudioEffectRoute,
        target: StudioTarget,
    ): AppearanceSnapshot? {
        if (EffectOwner.FONT !in route.owners || route.themeChoice != null) return null
        val appearance = requireNotNull(StudioTargets.current(candidate.document, target)).appearance
        val font = appearance.font
        val enabled = font.records.single { field -> field.key == StudioFontFields.enabled }.value
        return appearance.takeIf { enabled == RawValue.BooleanValue(true) }
    }

    private fun fontRequirement(availability: FontAvailability): AcceptanceBlock? =
        when (availability) {
            FontAvailability.AVAILABLE -> null
            FontAvailability.MISSING_CURATED -> AcceptanceBlock.FONT_INSTALL
            FontAvailability.MISSING_CUSTOM -> AcceptanceBlock.FONT_SELECT
            FontAvailability.CORRUPTED -> AcceptanceBlock.FONT_REINSTALL
            FontAvailability.RESTART_REQUIRED -> AcceptanceBlock.FONT_RESTART
            FontAvailability.UNCONFIRMED -> AcceptanceBlock.FONT_REFRESH
        }
}
