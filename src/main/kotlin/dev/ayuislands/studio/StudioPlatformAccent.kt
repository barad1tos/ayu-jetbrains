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
import dev.ayuislands.accent.ResolvedAccent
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
                val selected = colors(plan.document, project, licensed)(currentContext)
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

    suspend fun colors(
        document: StudioDocument,
        project: OpenProject?,
        licensed: Boolean,
    ): (AccentContext) -> AccentHex? {
        val target = project?.effectiveTarget(document) ?: StudioTarget.Global
        val settings = appearanceSettings(document, target)
        val current = checkNotNull(StudioTargets.current(document, target))
        val mappings = observeMappings(document, project?.project, licensed)
        val followsSystem = settings.effectiveFollowSystemAccent()
        val systemColor =
            if (followsSystem && mappings.native == null) {
                withContext(ioDispatcher) { AccentHex.of(SystemAccentProvider.resolve()) }
            } else {
                null
            }
        val owner = RuntimeOwner(target, current.revision)
        val output = document.runtime.rotation?.output
        val rotation = output?.takeIf { !followsSystem && it.owner == owner }
        val mappedColor = AccentHex.of(mappings.native?.hex)
        val nativeColors =
            AyuVariant.entries.associateWith { variant ->
                val retained = StudioAccentContinuationPolicy.retainedColor(document, target, variant)
                when {
                    retained != null -> retained
                    mappings.native != null -> mappedColor
                    systemColor != null -> systemColor
                    else -> {
                        val rotated = rotation?.takeIf { it.variant == variant }
                        AccentHex.of(rotated?.hex) ?: StudioAccentEditing.sample(current.appearance, variant)
                    }
                }
            }
        val retainedExternal = StudioAccentContinuationPolicy.retainedColor(document, target, null)
        val externalSource = settings.externalThemeAccentSource
        val externalFallback = settings.externalThemeAccent
        return { context ->
            when (context) {
                is AccentContext.Ayu -> nativeColors.getValue(context.ayuVariant)
                AccentContext.External ->
                    retainedExternal ?: AccentHex.of(
                        AccentResolver.resolveExternal(externalSource, externalFallback) { mappings.external }.hex,
                    )
            }
        }
    }

    private suspend fun observeMappings(
        document: StudioDocument,
        project: Project?,
        licensed: Boolean,
    ): Mappings {
        if (project == null || !licensed) return Mappings(null, null)
        return withContext(ioDispatcher) {
            val view = StudioMappingsSnapshot(document.shared.mappings, emptyList())

            fun winner(policy: AccentHexPolicy): ResolvedAccent? {
                val request =
                    AccentResolutionRequest(
                        view = view,
                        lookup = AccentDetectorLookup.WarmingLookup,
                        policy = policy,
                        isLicensed = { true },
                    )
                return AccentResolutionChainBuilder.overrideWinner(project, request)
            }

            val native = winner(AccentHexPolicy.LENIENT)
            val external =
                if (native != null && AccentHex.of(native.hex) == null) winner(AccentHexPolicy.STRICT) else native
            Mappings(native, external)
        }
    }

    private data class Mappings(
        val native: ResolvedAccent?,
        val external: ResolvedAccent?,
    )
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
