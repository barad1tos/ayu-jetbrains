package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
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
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.StudioAccentContinuation
import dev.ayuislands.studio.model.StudioAcceptedInput
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AyuSettingsView
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioPlatformTargets.OpenProject
import dev.ayuislands.studio.session.LANGUAGE_FALLBACK_ACCENT
import dev.ayuislands.studio.session.StudioAccentContextChanged
import dev.ayuislands.studio.session.StudioAccentContinuationPolicy
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentObservation
import dev.ayuislands.studio.session.StudioAccentObservations
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioTargets
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Color
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference

/** Resolves one Accent input from the proposed authority and the current platform surfaces. */
internal class StudioPlatformAccent(
    private val targets: StudioPlatformTargets,
    private val ioDispatcher: CoroutineDispatcher,
    private val observeEntitlement: () -> LicenseEntitlement,
) : StudioAccentObservations {
    @Volatile
    private var acceptedProjectAccent: AcceptedProjectAccent? = null

    fun closingAccent(project: Project): StudioAccentContinuation? =
        acceptedProjectAccent?.takeIf { it.project.get() === project }?.accent

    @RequiresEdt
    override suspend fun observe(plan: AcceptancePlan.Commit): StudioAccentObservation {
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
        val selected = context?.let { palette(plan.document, project, licensed, captureInputs = true)(it) }
        val input =
            context?.let {
                val accent = checkNotNull(selected?.hex) { "Invalid configured Accent color" }
                paletteInput(it, settings, accent, licensed)
            }
        return StudioAccentObservation(input, publish = { publish(project, context, selected) }) {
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

    override suspend fun restore(
        document: StudioDocument,
        target: StudioTarget,
        purpose: RecoveryPurpose?,
    ) = withContext(Dispatchers.EDT) {
        val project = targets.openProjectTargets().singleOrNull { it.target == target }
        val context = AccentContext.detect { appearanceSettings(document, target).externalThemeEnhancementsEnabled }
        val entitlement =
            observeEntitlement().takeUnless { it == LicenseEntitlement.UNKNOWN }
                ?: document.runtime.confirmedEntitlement()
        val licensed = entitlement == LicenseEntitlement.LICENSED
        val selected = context?.let { palette(document, project, licensed, captureInputs = true)(it) }
        publish(project, context, selected)
    }

    @RequiresEdt
    private fun publish(
        project: OpenProject?,
        context: AccentContext?,
        selected: PaletteAccent?,
    ) {
        val mapped = selected?.mapping
        val hex = selected?.hex
        acceptedProjectAccent =
            if (project == null || mapped == null || hex == null) {
                null
            } else {
                AcceptedProjectAccent(
                    WeakReference(project.project),
                    StudioAccentContinuation(context?.variant, mapped.accent.copy(hex = hex.value), mapped.inputs),
                )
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
        val selected = palette(document, project, licensed, captureInputs = false)
        return { selected(it).hex }
    }

    private suspend fun palette(
        document: StudioDocument,
        project: OpenProject?,
        licensed: Boolean,
        captureInputs: Boolean,
    ): (AccentContext) -> PaletteAccent {
        val target = project?.effectiveTarget(document) ?: StudioTarget.Global
        val settings = appearanceSettings(document, target)
        val current = checkNotNull(StudioTargets.current(document, target))
        val mappings = mappingSource(document, project, licensed, captureInputs)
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
                    if (native.retained != null) {
                        PaletteAccent(native.retained)
                    } else {
                        val mapped = mappings(AccentHexPolicy.LENIENT)
                        PaletteAccent(AccentHex.of(mapped?.accent?.hex ?: native.fallback.value), mapped)
                    }
                }

                AccentContext.External -> {
                    if (retainedExternal != null) {
                        PaletteAccent(retainedExternal)
                    } else {
                        var mapped: MappedAccent? = null
                        val accent =
                            AccentResolver.resolveExternal(externalSource, externalFallback) {
                                mappings(AccentHexPolicy.STRICT).also { mapped = it }?.accent
                            }
                        PaletteAccent(AccentHex.of(accent.hex), mapped)
                    }
                }
            }
        }
    }

    private suspend fun mappingSource(
        document: StudioDocument,
        project: OpenProject?,
        licensed: Boolean,
        captureInputs: Boolean,
    ): (AccentHexPolicy) -> MappedAccent? {
        if (project == null || !licensed) return { null }
        val view = StudioMappingsSnapshot(document.shared.mappings, emptyList())
        val projectKey = project.target.key.value

        fun winner(
            policy: AccentHexPolicy,
            lookup: AccentDetectorLookup,
            record: ((StudioAcceptedInput) -> Unit)? = null,
        ): ResolvedAccent? {
            val mapping =
                if (record == null) view else StudioMappingsSnapshot(document.shared.mappings, emptyList(), record)
            val request = AccentResolutionRequest(mapping, lookup, policy, isLicensed = { true })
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
            val inputs = if (captureInputs) linkedMapOf<FieldAddress, StudioAcceptedInput>() else null
            val record = inputs?.let { seen -> { input: StudioAcceptedInput -> seen[input.address] = input } }
            winner(policy, cached, record)?.let { resolved ->
                val dependencies =
                    inputs?.values.orEmpty().filter { input ->
                        input.address.field.name != LANGUAGE_FALLBACK_ACCENT ||
                            resolved.source == AccentResolver.Source.LANGUAGE_FALLBACK_OVERRIDE
                    }
                MappedAccent(resolved, StudioList(dependencies))
            }
        }
    }

    private data class AcceptedProjectAccent(
        val project: WeakReference<Project>,
        val accent: StudioAccentContinuation,
    )

    private data class MappedAccent(
        val accent: ResolvedAccent,
        val inputs: StudioList<StudioAcceptedInput>,
    )

    private data class PaletteAccent(
        val hex: AccentHex?,
        val mapping: MappedAccent? = null,
    )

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
