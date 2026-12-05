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
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioGlowApplyLease
import dev.ayuislands.studio.session.StudioGlowPlanning
import dev.ayuislands.studio.session.StudioGlowPublication
import dev.ayuislands.studio.session.StudioGlowQualification
import dev.ayuislands.studio.session.glowSelection
import dev.ayuislands.studio.session.withGlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Color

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
                restore = { document, target, purpose ->
                    val confirmed = document.runtime.confirmedEntitlement()
                    val entitlementRecovery =
                        purpose is RecoveryPurpose.NativeChange && purpose.change == StudioNativeChange.Appearance
                    val entitlement =
                        if (entitlementRecovery) {
                            { confirmed }
                        } else {
                            liveGlowEntitlement(confirmed, observeEntitlement)
                        }
                    publishGlow(document, target, targets, entitlement, includeOverrides = true)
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
            targets.openProjectTargets().any { it.ownsGlow(plan.document, plan.target, plan.affectsAllProjects()) }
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
                for (target in captured) {
                    retainGlowFocus(document, plan, target, publishedEntitlement)
                }
            }
            publishGlow(
                document,
                plan.target,
                targets,
                publishedEntitlement,
                includeOverrides = plan.affectsAllProjects(),
            )
        },
    )
}

private fun retainGlowFocus(
    document: StudioDocument,
    plan: AcceptancePlan.Commit,
    target: StudioGlowApplyLease.Target,
    entitlement: () -> LicenseEntitlement,
) {
    val manager = target.manager
    val owner = target.focusOwner ?: plan.target
    val settings = glowSettings(document, owner)
    val glow = settings.glowSettings()
    val accent = target.accents.focus ?: manager.acceptedFocusSource()?.color ?: return
    if (StudioGlowPlanning.focusEdit(plan.glowSelection(owner), glow, accent, target.available) == null) return
    manager.retainFocus(settings, accent, entitlement)
}

private fun GlowOverlayManager.retainFocus(
    settings: AyuSettingsView,
    accent: Color,
    entitlement: () -> LicenseEntitlement,
) {
    val externalAllowed = settings.allowsExternalGlow()
    val focus = settings.glowSettings().focusAppearance(accent)
    acceptedFocusSource = {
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

private suspend fun publishGlow(
    document: StudioDocument,
    target: StudioTarget,
    targets: StudioPlatformTargets,
    observeEntitlement: () -> LicenseEntitlement,
    includeOverrides: Boolean,
) {
    withContext(Dispatchers.EDT) {
        val openProjects = targets.openProjectTargets()
        val published = openProjects.filter { it.ownsGlow(document, target, includeOverrides) }
        val entitlement = observeEntitlement()
        if (entitlement == LicenseEntitlement.UNKNOWN) return@withContext
        val active = resolveActiveProject()
        val focused = openProjects.singleOrNull { it.project === active }
        LicenseChecker.withConfirmedEntitlement(entitlement) {
            for (observed in published) {
                val project = observed.project
                if (project.isDisposed) continue
                val settings = glowSettings(document, observed.effectiveTarget(document))
                val input =
                    GlowRuntimeInput(settings.glowSettings(), settings.allowsExternalGlow()) {
                        observeEntitlement() == LicenseEntitlement.LICENSED
                    }
                val manager = GlowOverlayManager.getInstance(project)
                manager.acceptedGlowSource = { input }
                if (includeOverrides || manager.acceptedFocusSource() == null) {
                    val focusProject = focused ?: observed
                    val focusSettings = glowSettings(document, focusProject.effectiveTarget(document))
                    val accent =
                        AccentContext.detect(focusSettings::allowsExternalGlow)?.let { context ->
                            AccentHex.of(AccentResolver.resolve(focusProject.project, context))?.toColor()
                        }
                    if (accent != null) manager.retainFocus(focusSettings, accent, observeEntitlement)
                }
                manager.updateGlow()
            }
        }
    }
}

private fun liveGlowEntitlement(
    confirmed: LicenseEntitlement,
    observe: () -> LicenseEntitlement,
): () -> LicenseEntitlement = { observe().takeUnless { it == LicenseEntitlement.UNKNOWN } ?: confirmed }

internal fun AcceptancePlan.Commit.confirmedEntitlementChange(): LicenseEntitlement? =
    document.runtime.confirmedEntitlement().takeIf { trigger == AcceptanceTrigger.ENTITLEMENT_CHANGE }

internal fun AcceptancePlan.Commit.affectsAllProjects(): Boolean =
    trigger == AcceptanceTrigger.ENTITLEMENT_CHANGE ||
        (target == StudioTarget.Global && GlowDependency.AVAILABILITY in route.glow.dependencies)

internal fun glowSettings(
    document: StudioDocument,
    target: StudioTarget,
): AyuSettingsView = checkNotNull(StudioLegacyProjection.project(document, target)).settings

internal fun AyuSettingsView.allowsExternalGlow(): Boolean =
    externalThemeEnhancementsEnabled && externalThemeGlowEnabled
