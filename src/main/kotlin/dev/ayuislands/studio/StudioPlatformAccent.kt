package dev.ayuislands.studio

import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentDetectorLookup
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentHexPolicy
import dev.ayuislands.accent.AccentResolutionChainBuilder
import dev.ayuislands.accent.AccentResolutionRequest
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.SystemAccentProvider
import dev.ayuislands.accent.accentUiPolicy
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioPlatformTargets.OpenProject
import dev.ayuislands.studio.session.StudioAccentContinuationPolicy
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentObservation
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioTargets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.awt.Color

/** Resolves one Accent input from the proposed authority and the current platform surfaces. */
internal class StudioPlatformAccent(
    private val targets: StudioPlatformTargets,
    private val ioDispatcher: CoroutineDispatcher,
    private val observeEntitlement: () -> LicenseEntitlement,
) {
    @RequiresEdt
    suspend fun observe(plan: AcceptancePlan.Commit): StudioAccentObservation {
        val theme = AyuVariant.currentThemeName()
        val confirmed = entitlement(plan)
        val licensed = confirmed == LicenseEntitlement.LICENSED
        val project = accentProject(plan)
        val settings = appearanceSettings(plan.document, plan.target)
        val context = AccentContext.detect { settings.externalThemeEnhancementsEnabled }
        val input =
            context?.let { currentContext ->
                val selected = color(plan.document, project, currentContext, licensed)
                val accent = checkNotNull(selected) { "Invalid configured Accent color" }
                paletteInput(currentContext, settings, accent, licensed)
            }
        return StudioAccentObservation(input) {
            val focusMatches = plan.trigger != AcceptanceTrigger.USER_APPLY || targets.isFocused(project?.project)
            focusMatches && AyuVariant.currentThemeName() == theme && entitlement(plan) == confirmed
        }
    }

    private fun entitlement(plan: AcceptancePlan.Commit): LicenseEntitlement =
        plan.confirmedEntitlementChange() ?: observeEntitlement().takeUnless { it == LicenseEntitlement.UNKNOWN }
            ?: plan.document.runtime.confirmedEntitlement()

    @RequiresEdt
    private suspend fun accentProject(plan: AcceptancePlan.Commit): OpenProject? =
        when (val target = plan.target) {
            is StudioTarget.Project -> {
                val selected = targets.openProjectTargets().singleOrNull { it.target == target }
                check(selected != null && targets.matchesLifetime(selected.project, plan.lease.targetGeneration)) {
                    "Accent project is unavailable"
                }
                selected
            }

            StudioTarget.Global -> null
        }

    suspend fun color(
        document: StudioDocument,
        project: OpenProject?,
        context: AccentContext,
        licensed: Boolean,
    ): AccentHex? {
        val target = project?.effectiveTarget(document) ?: StudioTarget.Global
        val retained = StudioAccentContinuationPolicy.retainedColor(document, target, context.variant)
        return retained ?: resolveColor(document, target, context, project?.project, licensed)
    }

    private suspend fun resolveColor(
        document: StudioDocument,
        target: StudioTarget,
        context: AccentContext,
        project: Project?,
        licensed: Boolean,
    ): AccentHex? {
        val settings = appearanceSettings(document, target)

        suspend fun mappedAccent(policy: AccentHexPolicy) =
            withContext(ioDispatcher) {
                val request =
                    AccentResolutionRequest(
                        view = StudioMappingsSnapshot(document.shared.mappings, emptyList()),
                        lookup = AccentDetectorLookup.WarmingLookup,
                        policy = policy,
                        isLicensed = { licensed },
                    )
                AccentResolutionChainBuilder.overrideWinner(project, request)
            }
        return when (context) {
            is AccentContext.Ayu -> {
                val mapped = mappedAccent(AccentHexPolicy.LENIENT)
                if (mapped == null) {
                    ayuFallback(document, target, settings, context.ayuVariant)
                } else {
                    AccentHex.of(mapped.hex)
                }
            }

            AccentContext.External -> {
                val accent =
                    AccentResolver.resolveExternal(settings.externalThemeAccentSource, settings.externalThemeAccent) {
                        mappedAccent(AccentHexPolicy.STRICT)
                    }
                AccentHex.require(accent.hex)
            }
        }
    }

    private suspend fun ayuFallback(
        document: StudioDocument,
        target: StudioTarget,
        settings: AyuSettingsView,
        variant: AyuVariant,
    ): AccentHex {
        val current = checkNotNull(StudioTargets.current(document, target))
        if (settings.effectiveFollowSystemAccent()) {
            val accent = withContext(ioDispatcher) { AccentHex.of(SystemAccentProvider.resolve()) }
            return accent ?: StudioAccentEditing.sample(current.appearance, variant)
        }
        val output = document.runtime.rotation?.output
        val rotated = output?.takeIf { it.owner == RuntimeOwner(target, current.revision) && it.variant == variant }
        return AccentHex.of(rotated?.hex) ?: StudioAccentEditing.sample(current.appearance, variant)
    }
}

private fun paletteInput(
    context: AccentContext,
    settings: AyuSettingsView,
    accent: AccentHex,
    licensed: Boolean,
): AccentUiInput {
    val tabMode = if (licensed) GlowTabMode.fromName(settings.glowTabMode.orEmpty()) else GlowTabMode.MINIMAL
    val policy =
        accentUiPolicy(
            external = context == AccentContext.External,
            overrideEnabled = settings.externalThemeAccentOverrideEnabled,
            chromeAllowed = licensed && settings.externalThemeChromeTintEnabled,
            tabMode = tabMode,
        )
    return AccentUiInput(
        accent = accent.toColor(),
        neutral = context.variant?.let { Color.decode(it.neutralGray) },
        tabMode = tabMode,
        foregroundOnDark = JBColor.WHITE.rgb,
        policy = policy,
    )
}

internal fun appearanceSettings(
    document: StudioDocument,
    target: StudioTarget,
): AyuSettingsView = checkNotNull(StudioLegacyProjection.project(document, target)).settings
