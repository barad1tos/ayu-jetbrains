package dev.ayuislands.studio

import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioPlatformTargets.OpenProject
import dev.ayuislands.studio.session.StudioGlowApplyLease
import dev.ayuislands.studio.session.StudioGlowApplyLease.Scope
import dev.ayuislands.studio.session.StudioGlowPlanning
import dev.ayuislands.studio.session.StudioTargets
import java.awt.Color

internal suspend fun observeGlowTargets(
    plan: AcceptancePlan.Commit,
    targets: StudioPlatformTargets,
    observeEntitlement: () -> LicenseEntitlement,
): List<StudioGlowApplyLease.Target> {
    val projects = targets.openProjectTargets()
    val selected = selectGlowProjects(plan, targets, projects)
    if (selected.isEmpty()) return emptyList()
    val entitlement = plan.confirmedEntitlementChange() ?: observeEntitlement()
    check(entitlement != LicenseEntitlement.UNKNOWN) { "Glow entitlement is unavailable" }
    val settings = glowSettings(plan.document, plan.target)
    val context = AccentContext.detect(settings::allowsExternalGlow)
    val available = entitlement == LicenseEntitlement.LICENSED && context != null
    return LicenseChecker.withConfirmedEntitlement(entitlement) {
        val active = resolveActiveProject()
        val focused = projects.singleOrNull { it.project === active }
        val focusSelected = focused in selected
        val focusAccent = focused?.glowAccent(context)
        projects.mapNotNull { observed ->
            val project = observed.project
            if (project.isDisposed) return@mapNotNull null
            val manager = project.getServiceIfCreated(GlowOverlayManager::class.java) ?: return@mapNotNull null
            val selectedProject = observed in selected
            if (!selectedProject && !focusSelected) return@mapNotNull null
            val paneAccent = observed.paneAccent(selectedProject, focused, focusAccent, context)
            StudioGlowApplyLease.Target(
                manager,
                StudioGlowPlanning.Accents(paneAccent, focusAccent ?: paneAccent),
                available,
                if (selectedProject) Scope.PANES_AND_FOCUS else Scope.FOCUS_ONLY,
                paneOwner = observed.effectiveTarget(plan.document),
                focusOwner = (focused ?: observed).effectiveTarget(plan.document),
            )
        }
    }
}

private fun OpenProject.paneAccent(
    selected: Boolean,
    focused: OpenProject?,
    focusAccent: Color?,
    context: AccentContext?,
): Color? =
    when {
        this == focused -> focusAccent
        selected -> glowAccent(context)
        else -> null
    }

private fun OpenProject.glowAccent(context: AccentContext?): Color? =
    context?.let { AccentHex.of(AccentResolver.resolve(project, it))?.toColor() }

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
