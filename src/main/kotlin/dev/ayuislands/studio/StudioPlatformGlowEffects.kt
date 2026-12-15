package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.glow.GlowRuntimeInput
import dev.ayuislands.glow.focusAppearance
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.GlowAvailability
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.RecoveryPurpose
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
    accent: StudioPlatformAccent,
    observeEntitlement: () -> LicenseEntitlement,
): StudioApplyLeases =
    withGlow(
        nativeContext = Dispatchers.EDT,
        observeTargets = { plan -> observeGlowTargets(plan, targets, accent, observeEntitlement) },
        refresh = { manager, accepted -> if (accepted == null) manager.updateGlow() },
        publication =
            StudioGlowPublication(
                qualify = { plan -> qualifyGlow(plan, targets, accent, observeEntitlement) },
                restore = { document, _, purpose ->
                    val confirmed = document.runtime.confirmedEntitlement()
                    val entitlementRecovery =
                        purpose is RecoveryPurpose.NativeChange && purpose.change == StudioNativeChange.Appearance
                    val entitlement =
                        if (entitlementRecovery) {
                            { confirmed }
                        } else {
                            liveGlowEntitlement(confirmed, observeEntitlement)
                        }
                    publishGlow(document, null, targets, accent, entitlement)
                },
            ),
    )

private suspend fun qualifyGlow(
    plan: AcceptancePlan.Commit,
    targets: StudioPlatformTargets,
    accent: StudioPlatformAccent,
    observeEntitlement: () -> LicenseEntitlement,
): StudioGlowQualification {
    val hasNativeTargets =
        plan.target is StudioTarget.Project ||
            targets.openProjectTargets().any { it.ownsGlow(plan.document, plan.target, plan.affectsAllProjects()) }
    val confirmedChange = plan.confirmedEntitlementChange()
    val entitlement = { plan.glowEntitlement(observeEntitlement) }
    val initial = entitlement()
    val expected = plan.lease.glowAvailability
    val matchesAdmission = expected == null || expected == GlowAvailability(initial, AyuVariant.detect() == null)
    val checksTheme = expected != null && plan.route.themeChoice == null && !plan.route.syncAppearance
    val checksEntitlement = expected != null || hasNativeTargets
    return StudioGlowQualification(
        hasNativeTargets = hasNativeTargets,
        isCurrent = {
            matchesAdmission &&
                (!hasNativeTargets || initial != LicenseEntitlement.UNKNOWN) &&
                (!checksEntitlement || entitlement() == initial) &&
                (!checksTheme || expected.isExternalTheme == (AyuVariant.detect() == null))
        },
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
                plan.target.takeUnless { plan.affectsAllProjects() },
                targets,
                accent,
                publishedEntitlement,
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
    val settings = appearanceSettings(document, owner)
    val glow = settings.glowSettings()
    val accent = target.accents.focus ?: manager.acceptedFocusSource()?.color ?: return
    if (StudioGlowPlanning.focusEdit(plan.glowSelection(owner), glow, accent, target.available) == null) return
    manager.retainFocus(settings, accent, target.focusAccentSource, entitlement)
}

private fun GlowOverlayManager.retainFocus(
    settings: AyuSettingsView,
    accent: Color?,
    accentSource: ((AccentContext) -> AccentHex?)?,
    entitlement: () -> LicenseEntitlement,
) {
    val externalAllowed = settings.allowsExternalGlow()
    val glow = settings.glowSettings()
    acceptedFocusSource = {
        val context = AccentContext.detect { externalAllowed }
        val refreshed = context?.let { activeGlowAccent(it) ?: accentSource?.invoke(it) }?.toColor()
        (refreshed ?: accent)?.let { color ->
            val focus = glow.focusAppearance(color)
            focus.copy(enabled = focus.enabled && context != null && entitlement() == LicenseEntitlement.LICENSED)
        }
    }
}

private fun activeGlowAccent(context: AccentContext): AccentHex? =
    resolveActiveProject()
        ?.getServiceIfCreated(GlowOverlayManager::class.java)
        ?.acceptedGlowSource
        ?.invoke()
        ?.accent
        ?.invoke(context)

private suspend fun publishGlow(
    document: StudioDocument,
    selectedTarget: StudioTarget?,
    targets: StudioPlatformTargets,
    accent: StudioPlatformAccent,
    observeEntitlement: () -> LicenseEntitlement,
) {
    withContext(Dispatchers.EDT) {
        val openProjects = targets.openProjectTargets()
        val published = openProjects.filter { selectedTarget == null || it.effectiveTarget(document) == selectedTarget }
        val entitlement = observeEntitlement()
        if (entitlement == LicenseEntitlement.UNKNOWN) return@withContext
        val active = resolveActiveProject()
        val focused = openProjects.singleOrNull { it.project === active }
        val licensed = entitlement == LicenseEntitlement.LICENSED
        val participants = (published + listOfNotNull(focused)).distinct()
        val palettes = participants.associateWith { accent.colors(document, it, licensed) }
        for (observed in published) {
            val project = observed.project
            if (project.isDisposed) continue
            val settings = appearanceSettings(document, observed.effectiveTarget(document))
            val palette = palettes.getValue(observed)
            val input =
                GlowRuntimeInput(settings.glowSettings(), settings.allowsExternalGlow(), palette) {
                    observeEntitlement() == LicenseEntitlement.LICENSED
                }
            val manager = GlowOverlayManager.getInstance(project)
            manager.acceptedGlowSource = { input }
            if (selectedTarget == null || manager.acceptedFocusSource() == null) {
                val focusProject = focused ?: observed
                val focusSettings = appearanceSettings(document, focusProject.effectiveTarget(document))
                val focusPalette = palettes.getValue(focusProject)
                val focusContext = AccentContext.detect(focusSettings::allowsExternalGlow)
                val focusColor = focusContext?.let(focusPalette)?.toColor() ?: manager.acceptedFocusSource()?.color
                manager.retainFocus(focusSettings, focusColor, focusPalette, observeEntitlement)
            }
            manager.updateGlow()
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
        GlowDependency.AVAILABILITY in route.glow.dependencies ||
        route.glow.affectsPeerAccents
