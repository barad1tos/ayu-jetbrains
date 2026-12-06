package dev.ayuislands.studio

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioPlatformTargets.OpenProject
import dev.ayuislands.studio.session.StudioGlowApplyLease
import dev.ayuislands.studio.session.StudioGlowApplyLease.Scope
import dev.ayuislands.studio.session.StudioGlowPlanning
import dev.ayuislands.studio.session.StudioTargets

internal suspend fun observeGlowTargets(
    plan: AcceptancePlan.Commit,
    targets: StudioPlatformTargets,
    accent: StudioPlatformAccent,
    observeEntitlement: () -> LicenseEntitlement,
): List<StudioGlowApplyLease.Target> {
    val projects = targets.openProjectTargets()
    val selected = selectGlowProjects(plan, targets, projects)
    if (selected.isEmpty()) return emptyList()
    val entitlement = plan.glowEntitlement(observeEntitlement)
    check(entitlement != LicenseEntitlement.UNKNOWN) { "Glow entitlement is unavailable" }
    val settings = appearanceSettings(plan.document, plan.target)
    val licensed = entitlement == LicenseEntitlement.LICENSED
    val context = if (licensed) AccentContext.detect(settings::allowsExternalGlow) else null
    val active = resolveActiveProject()
    val focused = projects.singleOrNull { it.project === active }
    val participants = if (focused in selected) projects else selected
    val paletteTargets = (selected + listOfNotNull(focused)).distinct()
    val colors = paletteTargets.associateWith { accent.colors(plan.document, it, licensed) }
    val focusPalette = colors[focused]
    val focusAccent = context?.let { focusPalette?.invoke(it) }
    return participants.mapNotNull { observed ->
        val manager =
            observed.project
                .takeUnless { it.isDisposed }
                ?.getServiceIfCreated(GlowOverlayManager::class.java)
                ?: return@mapNotNull null
        val selectedProject = observed in selected
        val panePalette = colors[observed]
        val paneAccent = context?.let { panePalette?.invoke(it) }
        StudioGlowApplyLease.Target(
            manager,
            StudioGlowPlanning.Accents(paneAccent?.toColor(), (focusAccent ?: paneAccent)?.toColor()),
            context != null,
            if (selectedProject) Scope.PANES_AND_FOCUS else Scope.FOCUS_ONLY,
            paneOwner = observed.effectiveTarget(plan.document),
            focusOwner = (focused ?: observed).effectiveTarget(plan.document),
            focusAccentSource = focusPalette ?: panePalette,
        )
    }
}

private fun selectGlowProjects(
    plan: AcceptancePlan.Commit,
    targets: StudioPlatformTargets,
    projects: List<OpenProject>,
): List<OpenProject> {
    if (plan.target is StudioTarget.Project) {
        val project = projects.singleOrNull { it.target == plan.target }?.project
        check(project != null && targets.matchesLifetime(project, plan.lease.targetGeneration)) {
            "Glow project is unavailable"
        }
    }
    return projects.filter {
        it.ownsGlow(plan.document, plan.target, plan.affectsAllProjects()) && !it.project.isDisposed
    }
}

internal fun OpenProject.ownsGlow(
    document: StudioDocument,
    selected: StudioTarget,
    includeOverrides: Boolean,
): Boolean = includeOverrides || selected == effectiveTarget(document)

internal fun OpenProject.effectiveTarget(document: StudioDocument): StudioTarget =
    target.takeIf { StudioTargets.current(document, it) != null } ?: StudioTarget.Global

internal fun AcceptancePlan.Commit.glowEntitlement(observe: () -> LicenseEntitlement): LicenseEntitlement =
    if (trigger == AcceptanceTrigger.ROTATION_STEP) {
        effectiveEntitlement(observe)
    } else {
        confirmedEntitlementChange() ?: observe()
    }
