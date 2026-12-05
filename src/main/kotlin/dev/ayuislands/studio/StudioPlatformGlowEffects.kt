package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.glow.GlowRuntimeInput
import dev.ayuislands.glow.focusAppearance
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioGlowApplyLease
import dev.ayuislands.studio.session.StudioGlowApplyLease.Scope
import dev.ayuislands.studio.session.StudioGlowPlanning
import dev.ayuislands.studio.session.StudioGlowPublication
import dev.ayuislands.studio.session.StudioGlowQualification
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.withGlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun StudioApplyLeases.withPlatformGlowEffects(
    targets: StudioPlatformTargets,
    observeEntitlement: () -> LicenseEntitlement,
): StudioApplyLeases =
    withGlow(
        nativeContext = Dispatchers.EDT,
        observeTargets = { plan -> observeGlowTargets(plan, targets, observeEntitlement) },
        refresh = { manager, accepted -> if (accepted == null) manager.updateGlow() },
        publication =
            StudioGlowPublication(
                qualify = { plan -> qualifyGlow(plan, targets, observeEntitlement) },
                restore = { document, target ->
                    val entitlement = liveGlowEntitlement(document.runtime.confirmedEntitlement(), observeEntitlement)
                    publishGlow(document, target, targets, entitlement)
                },
            ),
    )

private suspend fun qualifyGlow(
    plan: AcceptancePlan.Commit,
    targets: StudioPlatformTargets,
    observeEntitlement: () -> LicenseEntitlement,
): StudioGlowQualification {
    val hasNativeTargets =
        plan.target is StudioTarget.Project ||
            targets.openProjectTargets().any { it.ownsGlow(plan.document, plan.target) }
    val confirmedChange = plan.confirmedEntitlementChange()
    val entitlement = { confirmedChange ?: observeEntitlement() }
    val initial = entitlement()
    return StudioGlowQualification(
        hasNativeTargets = hasNativeTargets,
        isCurrent = { !hasNativeTargets || initial != LicenseEntitlement.UNKNOWN && entitlement() == initial },
        publish = { document, captured ->
            val publishedEntitlement =
                if (confirmedChange != null) entitlement else liveGlowEntitlement(initial, observeEntitlement)
            withContext(Dispatchers.EDT) {
                retainGlowFocus(document, plan, captured, publishedEntitlement)
            }
            publishGlow(document, plan.target, targets, publishedEntitlement)
        },
    )
}

private fun retainGlowFocus(
    document: StudioDocument,
    plan: AcceptancePlan.Commit,
    captured: List<StudioGlowApplyLease.Target>,
    entitlement: () -> LicenseEntitlement,
) {
    val settings = checkNotNull(StudioLegacyProjection.project(document, plan.target)).settings
    val glow = settings.glowSettings()
    val externalAllowed = settings.allowsExternalGlow()
    for ((manager, accents, available) in captured) {
        val accent = accents.focus ?: manager.acceptedFocusSource()?.color ?: continue
        if (StudioGlowPlanning.focusEdit(plan.route.glow, glow, accent, available) == null) continue
        val focus = glow.focusAppearance(accent)
        manager.acceptedFocusSource = {
            val context = AccentContext.detect { externalAllowed }
            if (!focus.enabled || context == null || entitlement() != LicenseEntitlement.LICENSED) {
                focus.copy(enabled = false)
            } else {
                val currentAccent =
                    resolveActiveProject()?.let { project ->
                        LicenseChecker.withConfirmedEntitlement(LicenseEntitlement.LICENSED) {
                            AccentHex.of(AccentResolver.resolve(project, context))?.toColor()
                        }
                    }
                focus.copy(color = currentAccent ?: focus.color)
            }
        }
    }
}

private suspend fun observeGlowTargets(
    plan: AcceptancePlan.Commit,
    targets: StudioPlatformTargets,
    observeEntitlement: () -> LicenseEntitlement,
): List<StudioGlowApplyLease.Target> {
    val projects = targets.openProjectTargets()
    val selected = selectGlowProjects(plan, targets, projects)
    if (selected.isEmpty()) return emptyList()
    val entitlement = plan.confirmedEntitlementChange() ?: observeEntitlement()
    check(entitlement != LicenseEntitlement.UNKNOWN) { "Glow entitlement is unavailable" }
    val settings = checkNotNull(StudioLegacyProjection.project(plan.document, plan.target)).settings
    val context = AccentContext.detect(settings::allowsExternalGlow)
    val available = entitlement == LicenseEntitlement.LICENSED && context != null
    return LicenseChecker.withConfirmedEntitlement(entitlement) {
        val focused = resolveActiveProject()?.takeIf { project -> selected.any { it.project === project } }
        val focusAccent = focused?.let { project -> context?.let { AccentHex.of(AccentResolver.resolve(project, it)) } }
        projects.mapNotNull { observed ->
            val project = observed.project
            if (project.isDisposed) return@mapNotNull null
            val manager = project.getServiceIfCreated(GlowOverlayManager::class.java) ?: return@mapNotNull null
            val selectedProject = observed in selected
            if (!selectedProject && focused == null) return@mapNotNull null
            val paneAccent =
                if (project === focused) {
                    focusAccent
                } else {
                    context?.takeIf { selectedProject }?.let { AccentHex.of(AccentResolver.resolve(project, it)) }
                }
            StudioGlowApplyLease.Target(
                manager,
                StudioGlowPlanning.Accents(paneAccent?.toColor(), (focusAccent ?: paneAccent)?.toColor()),
                available,
                if (selectedProject) Scope.PANES_AND_FOCUS else Scope.FOCUS_ONLY,
            )
        }
    }
}

private fun selectGlowProjects(
    plan: AcceptancePlan.Commit,
    targets: StudioPlatformTargets,
    projects: List<StudioPlatformTargets.OpenProject>,
): List<StudioPlatformTargets.OpenProject> {
    val selected = projects.filter { it.ownsGlow(plan.document, plan.target) && !it.project.isDisposed }
    if (plan.target is StudioTarget.Project) {
        val project = selected.singleOrNull()?.project
        check(project != null && targets.matchesLifetime(project, plan.lease.targetGeneration)) {
            "Glow project is unavailable"
        }
    }
    return selected
}

private suspend fun publishGlow(
    document: StudioDocument,
    target: StudioTarget,
    targets: StudioPlatformTargets,
    observeEntitlement: () -> LicenseEntitlement,
) {
    val projects = targets.openProjectTargets().filter { it.ownsGlow(document, target) }
    if (projects.isEmpty()) return
    val settings = checkNotNull(StudioLegacyProjection.project(document, target)).settings
    val glow = settings.glowSettings()
    val externalAllowed = settings.allowsExternalGlow()
    val input = GlowRuntimeInput(glow, externalAllowed) { observeEntitlement() == LicenseEntitlement.LICENSED }
    withContext(Dispatchers.EDT) {
        val entitlement = observeEntitlement()
        if (entitlement == LicenseEntitlement.UNKNOWN) return@withContext
        val licensed = entitlement == LicenseEntitlement.LICENSED
        val context = AccentContext.detect { externalAllowed }
        LicenseChecker.withConfirmedEntitlement(entitlement) {
            for ((project) in projects) {
                if (project.isDisposed) continue
                val manager =
                    if (licensed && glow.enabled && context != null) {
                        GlowOverlayManager.getInstance(project)
                    } else {
                        project.getServiceIfCreated(GlowOverlayManager::class.java) ?: continue
                    }
                manager.acceptedGlowSource = { input }
                manager.updateGlow()
            }
        }
    }
}

private fun liveGlowEntitlement(
    confirmed: LicenseEntitlement,
    observe: () -> LicenseEntitlement,
): () -> LicenseEntitlement = { observe().takeUnless { it == LicenseEntitlement.UNKNOWN } ?: confirmed }

private fun AcceptancePlan.Commit.confirmedEntitlementChange(): LicenseEntitlement? =
    document.runtime.confirmedEntitlement().takeIf { trigger == AcceptanceTrigger.ENTITLEMENT_CHANGE }

private fun AyuSettingsView.allowsExternalGlow(): Boolean = externalThemeEnhancementsEnabled && externalThemeGlowEnabled

private fun StudioPlatformTargets.OpenProject.ownsGlow(
    document: StudioDocument,
    selected: StudioTarget,
): Boolean =
    when (selected) {
        StudioTarget.Global -> StudioTargets.current(document, target) == null
        is StudioTarget.Project -> target == selected
    }
