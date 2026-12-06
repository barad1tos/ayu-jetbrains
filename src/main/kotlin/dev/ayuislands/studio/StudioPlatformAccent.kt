package dev.ayuislands.studio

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
import dev.ayuislands.accent.ProjectLanguageDetector
import dev.ayuislands.accent.ProjectLanguageVerdict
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
import dev.ayuislands.studio.session.StudioAccentContextChanged
import dev.ayuislands.studio.session.StudioAccentContinuationPolicy
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentObservation
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioTargets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.awt.Color
import java.util.concurrent.atomic.AtomicReference

/** Resolves one Accent input from the proposed authority and the current platform surfaces. */
internal class StudioPlatformAccent(
    private val targets: StudioPlatformTargets,
    private val ioDispatcher: CoroutineDispatcher,
    private val observeEntitlement: () -> LicenseEntitlement,
) {
    @RequiresEdt
    suspend fun observe(plan: AcceptancePlan.Commit): StudioAccentObservation {
        val theme = AyuVariant.currentThemeName()
        val confirmed = plan.effectiveEntitlement(observeEntitlement)
        val licensed = confirmed == LicenseEntitlement.LICENSED
        val project = accentProject(plan)
        val settings = appearanceSettings(plan.document, plan.target)
        val context = AccentContext.detect { settings.externalThemeEnhancementsEnabled }
        val rotation = plan.document.runtime.rotation
        val rotationVariant =
            if (plan.trigger == AcceptanceTrigger.ROTATION_STEP) {
                checkNotNull(rotation?.output).variant
            } else {
                plan.rotation?.candidate?.variant
            }
        if (rotationVariant != null && (!licensed || context?.variant != rotationVariant)) {
            return StudioAccentObservation(null) { false }
        }
        val input =
            context?.let { currentContext ->
                val selected = colors(plan.document, project, licensed)(currentContext)
                val accent = checkNotNull(selected) { "Invalid configured Accent color" }
                paletteInput(currentContext, settings, accent, licensed)
            }
        return StudioAccentObservation(input) {
            val focusMatches =
                when (plan.trigger) {
                    AcceptanceTrigger.USER_APPLY, AcceptanceTrigger.ROTATION_STEP -> targets.isFocused(project?.project)
                    else -> true
                }
            focusMatches &&
                AyuVariant.currentThemeName() == theme &&
                plan.effectiveEntitlement(observeEntitlement) == confirmed
        }
    }

    @RequiresEdt
    private suspend fun accentProject(plan: AcceptancePlan.Commit): OpenProject? =
        when (val target = plan.target) {
            is StudioTarget.Project -> {
                val selected = targets.openProjectTargets().singleOrNull { it.target == target }
                if (selected == null || !targets.matchesLifetime(selected.project, plan.lease.targetGeneration)) {
                    throw StudioAccentContextChanged("Accent project is unavailable")
                }
                selected
            }

            StudioTarget.Global -> {
                null
            }
        }

    suspend fun colors(
        document: StudioDocument,
        project: OpenProject?,
        licensed: Boolean,
    ): (AccentContext) -> AccentHex? {
        val target = project?.effectiveTarget(document) ?: StudioTarget.Global
        val settings = appearanceSettings(document, target)
        val current = checkNotNull(StudioTargets.current(document, target))
        val mappings = mappingSource(document, project, licensed)
        val followsSystem = settings.effectiveFollowSystemAccent()
        val systemColor =
            if (followsSystem) {
                withContext(ioDispatcher) { AccentHex.of(SystemAccentProvider.resolve()) }
            } else {
                null
            }
        val owner = RuntimeOwner(target, current.revision)
        val output = document.runtime.rotation?.output
        val rotation = output?.takeIf { !followsSystem && it.owner == owner }
        val nativeColors =
            AyuVariant.entries.associateWith { variant ->
                val retained = StudioAccentContinuationPolicy.retainedColor(document, target, variant)
                val rotated = rotation?.takeIf { it.variant == variant }
                val fallback =
                    systemColor ?: AccentHex.of(rotated?.hex)
                        ?: StudioAccentEditing.sample(current.appearance, variant)
                NativeColors(retained, fallback)
            }
        val retainedExternal = StudioAccentContinuationPolicy.retainedColor(document, target, null)
        val externalSource = settings.externalThemeAccentSource
        val externalFallback = settings.externalThemeAccent
        return { context ->
            when (context) {
                is AccentContext.Ayu -> {
                    val native = nativeColors.getValue(context.ayuVariant)
                    native.retained ?: AccentHex.of(mappings(AccentHexPolicy.LENIENT)?.hex ?: native.fallback.value)
                }

                AccentContext.External -> {
                    retainedExternal ?: AccentHex.of(
                        AccentResolver
                            .resolveExternal(externalSource, externalFallback) {
                                mappings(AccentHexPolicy.STRICT)
                            }.hex,
                    )
                }
            }
        }
    }

    private suspend fun mappingSource(
        document: StudioDocument,
        project: OpenProject?,
        licensed: Boolean,
    ): (AccentHexPolicy) -> ResolvedAccent? {
        if (project == null || !licensed) return { null }
        val view = StudioMappingsSnapshot(document.shared.mappings, emptyList())
        val projectKey = project.target.key.value

        fun winner(
            policy: AccentHexPolicy,
            lookup: AccentDetectorLookup,
        ): ResolvedAccent? {
            val request = AccentResolutionRequest(view, lookup, policy, isLicensed = { true })
            return AccentResolutionChainBuilder.overrideWinner(project.project, request, projectKey)
        }

        val initialVerdict =
            withContext(ioDispatcher) {
                val warming =
                    AccentDetectorLookup.SnapshotLookup(shouldReadFallbackEarly = true) {
                        ProjectLanguageDetector.verdict(it, warmCache = true)
                    }
                val native = winner(AccentHexPolicy.LENIENT, warming)
                if (native != null && AccentHex.of(native.hex) == null) winner(AccentHexPolicy.STRICT, warming)
                ProjectLanguageDetector.cachedVerdict(projectKey) ?: ProjectLanguageVerdict.Cold
            }
        // A scan can evict the cache before it has a replacement. Keep rendering the last completed verdict.
        val lastVerdict = AtomicReference(initialVerdict)
        return { policy ->
            val cached =
                AccentDetectorLookup.SnapshotLookup(shouldReadFallbackEarly = true) {
                    ProjectLanguageDetector.cachedVerdict(projectKey)?.also(lastVerdict::set) ?: lastVerdict.get()
                }
            winner(policy, cached)
        }
    }

    private data class NativeColors(
        val retained: AccentHex?,
        val fallback: AccentHex,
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

internal fun AcceptancePlan.Commit.effectiveEntitlement(observe: () -> LicenseEntitlement): LicenseEntitlement =
    confirmedEntitlementChange() ?: observe().takeUnless { it == LicenseEntitlement.UNKNOWN }
        ?: document.runtime.confirmedEntitlement()
