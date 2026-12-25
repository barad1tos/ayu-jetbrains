package dev.ayuislands.studio

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.AccentChangedTopic
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentDetectorLookup
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentHexPolicy
import dev.ayuislands.accent.AccentOverrideTrace
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.accent.AccentResolutionChainBuilder
import dev.ayuislands.accent.AccentResolutionRequest
import dev.ayuislands.accent.AccentResolutionStep
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentResolver.Source
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AccentUiPolicy
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ExternalAccentSource
import dev.ayuislands.accent.ProjectLanguageDetector
import dev.ayuislands.accent.ProjectLanguageVerdict
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.StepOutcome
import dev.ayuislands.accent.SystemAccentProvider
import dev.ayuislands.accent.accentUiPolicy
import dev.ayuislands.accent.color.ProjectIconAccentExtractor
import dev.ayuislands.accent.conflict.ConflictRegistry
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.settings.AyuIslandsState.Companion.DEFAULT_TAB_UNDERLINE_HEIGHT
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.StudioAccentContinuation
import dev.ayuislands.studio.model.StudioAcceptedInput
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProjectKey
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
import dev.ayuislands.studio.session.StudioAccentEffects
import dev.ayuislands.studio.session.StudioAccentElement
import dev.ayuislands.studio.session.StudioAccentObservation
import dev.ayuislands.studio.session.StudioAccentObservations
import dev.ayuislands.studio.session.StudioAccentSelection
import dev.ayuislands.studio.session.StudioChromeTint
import dev.ayuislands.studio.session.StudioElementEditing
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.canPinStudioProjectIcon
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Color
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/** Resolves one Accent input from the proposed authority and the current platform surfaces. */
internal class StudioPlatformAccent(
    private val targets: StudioPlatformTargets,
    private val ioDispatcher: CoroutineDispatcher,
    private val publishBracketScope: (Color?) -> Unit,
    private val observeEntitlement: () -> LicenseEntitlement,
) : StudioAccentObservations {
    private val publishedAccent = AtomicReference<PublishedAccent?>()

    fun closingAccent(project: Project): StudioAccentContinuation? = publishedFor(project)?.continuation

    fun acceptedAccentChain(
        project: Project?,
        context: AccentContext,
    ): AccentResolutionChain? = publishedFor(project)?.takeIf { it.context == context }?.chain

    fun continuePublishedAccent(project: Project) {
        publishedAccent.updateAndGet { published ->
            if (published?.project?.get() === project) published.copy(project = null) else published
        }
    }

    private fun publishedFor(project: Project?): PublishedAccent? {
        val published = publishedAccent.get() ?: return null
        val owner = published.project
        val matches = if (project == null) owner == null else owner?.get() === project
        return published.takeIf { matches }
    }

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
        val isCurrent = { matchesObservation(plan, project, theme, confirmed) }
        val geometryOnly = plan.route.accentGeometryOnly
        if (geometryOnly && !licensed) return StudioAccentObservation(null, isCurrent = isCurrent)

        val tabMode = if (licensed) GlowTabMode.fromName(settings.glowTabMode.orEmpty()) else GlowTabMode.MINIMAL
        val policy =
            context?.let {
                accentUiPolicy(
                    external = it == AccentContext.External,
                    overrideEnabled = settings.externalThemeAccentOverrideEnabled,
                    chromeAllowed = licensed && settings.externalThemeChromeTintEnabled,
                    tabMode = tabMode,
                )
            }
        val height = resolveUnderlineHeight(plan, policy, licensed)
        if (geometryOnly) return StudioAccentObservation(null, underlineHeight = height, isCurrent = isCurrent)

        val selected = context?.let { palette(plan.document, project, licensed, captureInputs = true)(it) }
        val input =
            context?.let {
                val accent = checkNotNull(selected?.hex) { "Invalid configured Accent color" }
                AccentUiInput(
                    accent = accent.toColor(),
                    neutral = it.variant?.let { variant -> Color.decode(variant.neutralGray) },
                    tabMode = tabMode,
                    foregroundOnDark = JBColor.WHITE.rgb,
                    policy = checkNotNull(policy),
                )
            }
        val effects = accentEffects(context?.variant, settings, licensed)
        return StudioAccentObservation(
            input,
            publish = { publish(project, context, selected, effects?.bracketScopeEnabled == true) },
            underlineHeight = height,
            effects = effects,
            chromeTint = StudioChromeTint(settings, context, licensed),
            isCurrent = isCurrent,
        )
    }

    @RequiresEdt
    private fun matchesObservation(
        plan: AcceptancePlan.Commit,
        project: OpenProject?,
        theme: String,
        confirmed: LicenseEntitlement,
    ): Boolean {
        val focusMatches =
            when (plan.trigger) {
                AcceptanceTrigger.USER_APPLY, AcceptanceTrigger.ROTATION_STEP -> targets.isFocused(project?.project)
                else -> true
            }
        return focusMatches &&
            AyuVariant.currentThemeName() == theme &&
            plan.effectiveEntitlement(observeEntitlement) == confirmed
    }

    override suspend fun restore(
        document: StudioDocument,
        target: StudioTarget,
        purpose: RecoveryPurpose?,
    ) = withContext(Dispatchers.EDT) {
        val project = targets.openProjectTargets().singleOrNull { it.target == target }
        val settings = appearanceSettings(document, target)
        val context = AccentContext.detect { settings.externalThemeEnhancementsEnabled }
        val licensed = isLicensed(document)
        val selected = context?.let { palette(document, project, licensed, captureInputs = true)(it) }
        val effects = accentEffects(context?.variant, settings, licensed)
        publish(project, context, selected, effects?.bracketScopeEnabled == true)
    }

    suspend fun close(): Unit =
        withContext(Dispatchers.EDT) {
            publishBracketScope(null)
        }

    @RequiresEdt
    private fun publish(
        project: OpenProject?,
        context: AccentContext?,
        selected: PaletteAccent?,
        bracketScopeEnabled: Boolean,
    ) {
        val color = selected?.hex
        val chain = selected?.chain()
        val published =
            if (chain == null || context == null) {
                null
            } else {
                PublishedAccent(
                    project?.project?.let(::WeakReference),
                    context,
                    chain,
                    selected.continuation(context),
                )
            }
        publishedAccent.set(published)
        val scopeColor = color?.takeIf { bracketScopeEnabled }
        publishBracketScope(scopeColor?.toColor())
        if (published != null && color != null) {
            runCatchingPreservingCancellation {
                ApplicationManager
                    .getApplication()
                    .messageBus
                    .syncPublisher(AccentChangedTopic.TOPIC)
                    .accentChanged(project?.project, color, published.chain.winner.source)
            }.onFailure { logger<StudioPlatformAccent>().warn("Could not refresh accepted accent subscribers", it) }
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

    suspend fun projectIconAccent(
        document: StudioDocument,
        project: StudioProjectKey,
    ): AccentHex? {
        if (!canPinStudioProjectIcon(document, project) || !isIconAccentLicensed(document)) {
            return null
        }
        return withContext(ioDispatcher) {
            ProjectIconAccentExtractor.projectIconFile(project.value)?.let(ProjectIconAccentExtractor::extract)
        }
    }

    suspend fun isIconAccentLicensed(document: StudioDocument): Boolean =
        withContext(Dispatchers.EDT) { isLicensed(document) }

    /** A trace of the same palette that supplies native colors for this confirmed document. */
    suspend fun chains(
        document: StudioDocument,
        project: OpenProject?,
        licensed: Boolean = isLicensed(document),
    ): (AccentContext) -> AccentResolutionChain? {
        val target = project?.target ?: StudioTarget.Global
        if (StudioTargets.current(document, target) == null) return { null }
        val externalEnabled = appearanceSettings(document, target).externalThemeEnhancementsEnabled
        val selected = palette(document, project, licensed, captureInputs = false)
        return { context ->
            if (context == AccentContext.External && !externalEnabled) {
                null
            } else {
                selected(context).chain()
            }
        }
    }

    private fun isLicensed(document: StudioDocument): Boolean {
        val entitlement =
            observeEntitlement().takeUnless { it == LicenseEntitlement.UNKNOWN }
                ?: document.runtime.confirmedEntitlement()
        return entitlement == LicenseEntitlement.LICENSED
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
                val retained = StudioAccentContinuationPolicy.retainedAccent(document, target, variant)
                val rotated = AccentHex.of(rotation?.takeIf { it.variant == variant }?.hex)
                NativeColors(retained, nativeFallback(current.appearance, variant, systemColor, rotated))
            }
        val retainedExternal = StudioAccentContinuationPolicy.retainedAccent(document, target, null)
        val externalSource = settings.externalThemeAccentSource
        val externalFallback = settings.externalThemeAccent
        return { context ->
            when (context) {
                is AccentContext.Ayu -> {
                    val native = nativeColors.getValue(context.ayuVariant)
                    if (native.retained != null) {
                        PaletteAccent(native.retained.step("Retained from the previous project"))
                    } else {
                        val mapped = mappings(AccentHexPolicy.LENIENT)
                        PaletteAccent(mapped.trace.winner ?: native.fallback, mapped)
                    }
                }

                AccentContext.External -> externalPalette(retainedExternal, externalSource, externalFallback, mappings)
            }
        }
    }

    private fun externalPalette(
        retained: ResolvedAccent?,
        source: String?,
        fallback: String?,
        mappings: (AccentHexPolicy) -> MappedAccent,
    ): PaletteAccent {
        if (retained != null) return PaletteAccent(retained.step("Retained from the previous project"))
        var mapped: MappedAccent? = null
        val accent =
            AccentResolver.resolveExternal(source, fallback) {
                mappings(AccentHexPolicy.STRICT).also { mapped = it }.accent
            }
        val manual = ExternalAccentSource.fromName(source) == ExternalAccentSource.MANUAL
        return PaletteAccent(
            mapped?.trace?.winner ?: accent.step(externalDetail(accent.source, manual)),
            mapped,
            if (manual) emptyList() else externalFallbackSteps(accent.source),
        )
    }

    private suspend fun mappingSource(
        document: StudioDocument,
        project: OpenProject?,
        licensed: Boolean,
        captureInputs: Boolean,
    ): (AccentHexPolicy) -> MappedAccent {
        val view = StudioMappingsSnapshot(document.shared.mappings, emptyList())
        if (project == null || !licensed) {
            val request =
                AccentResolutionRequest(view, AccentDetectorLookup.CacheOnlyLookup, AccentHexPolicy.STRICT) { licensed }
            val trace =
                AccentResolutionChainBuilder.traceOverrides(project?.project, request, project?.target?.key?.value)
            return { MappedAccent(trace, StudioList(emptyList())) }
        }
        val projectKey = project.target.key.value

        fun request(
            policy: AccentHexPolicy,
            lookup: AccentDetectorLookup,
            record: ((StudioAcceptedInput) -> Unit)? = null,
        ): AccentResolutionRequest {
            val mapping =
                if (record == null) view else StudioMappingsSnapshot(document.shared.mappings, emptyList(), record)
            return AccentResolutionRequest(mapping, lookup, policy, isLicensed = { true })
        }

        val initialVerdict =
            withContext(ioDispatcher) {
                val warming =
                    AccentDetectorLookup.SnapshotLookup(shouldReadFallbackEarly = true) {
                        ProjectLanguageDetector.verdict(it, warmCache = true)
                    }
                val native =
                    AccentResolutionChainBuilder.overrideWinner(
                        project.project,
                        request(AccentHexPolicy.LENIENT, warming),
                        projectKey,
                    )
                if (native != null && AccentHex.of(native.hex) == null) {
                    AccentResolutionChainBuilder.overrideWinner(
                        project.project,
                        request(AccentHexPolicy.STRICT, warming),
                        projectKey,
                    )
                }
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
            val resolutionRequest = request(policy, cached, record)
            val trace = AccentResolutionChainBuilder.traceOverrides(project.project, resolutionRequest, projectKey)
            val dependencies =
                inputs?.values.orEmpty().filter { input ->
                    input.address.field.name != LANGUAGE_FALLBACK_ACCENT ||
                        trace.winner?.source == Source.LANGUAGE_FALLBACK_OVERRIDE
                }
            MappedAccent(trace, StudioList(dependencies))
        }
    }

    private data class PublishedAccent(
        val project: WeakReference<Project>?,
        val context: AccentContext,
        val chain: AccentResolutionChain,
        val continuation: StudioAccentContinuation?,
    )

    private data class MappedAccent(
        val trace: AccentOverrideTrace,
        val inputs: StudioList<StudioAcceptedInput>,
    ) {
        val accent: ResolvedAccent?
            get() = trace.winner?.let { winner -> winner.hex?.let { ResolvedAccent(winner.source, it) } }
    }

    private data class PaletteAccent(
        val winner: AccentResolutionStep,
        val mapping: MappedAccent? = null,
        val fallbacks: List<AccentResolutionStep> = emptyList(),
    ) {
        val hex = AccentHex.of(winner.hex)

        fun continuation(context: AccentContext?): StudioAccentContinuation? {
            val captured = mapping ?: return null
            val resolved = captured.accent ?: return null
            val color = hex ?: return null
            return StudioAccentContinuation(context?.variant, resolved.copy(hex = color.value), captured.inputs)
        }

        fun chain(): AccentResolutionChain? {
            if (hex == null) return null
            val trace = mapping?.trace
            val considered = trace?.steps.orEmpty()
            val steps =
                if (winner in considered) {
                    considered
                } else {
                    buildList {
                        addAll(considered)
                        addAll(fallbacks)
                        add(winner)
                    }
                }
            return AccentResolutionChain(steps, winner, trace?.verdict)
        }
    }

    private data class NativeColors(
        val retained: ResolvedAccent?,
        val fallback: AccentResolutionStep,
    )
}

private fun nativeFallback(
    appearance: AppearanceSnapshot,
    variant: AyuVariant,
    systemColor: AccentHex?,
    rotated: AccentHex?,
): AccentResolutionStep =
    when {
        systemColor != null -> winningStep(Source.GLOBAL, systemColor.value, "System accent color")
        rotated != null -> winningStep(Source.GLOBAL, rotated.value, "Scheduled accent rotation")
        else ->
            winningStep(
                Source.GLOBAL,
                StudioAccentEditing.sample(appearance, variant).value,
                "Default accent for ${variant.name.lowercase()}",
            )
    }

private fun ResolvedAccent.step(detail: String): AccentResolutionStep = winningStep(source, hex, detail)

private fun winningStep(
    source: Source,
    hex: String,
    detail: String,
): AccentResolutionStep = AccentResolutionStep(source, hex, StepOutcome.WON, detail)

private fun externalDetail(
    source: Source,
    manual: Boolean,
): String =
    when (source) {
        Source.MATERIAL_THEME -> "Material Theme accent found"
        Source.IDE_ACCENT -> "IDE accent found"
        else -> if (manual) "Manual accent selection" else "Stored external accent"
    }

private fun externalFallbackSteps(winner: Source): List<AccentResolutionStep> =
    when (winner) {
        Source.IDE_ACCENT -> listOf(missingMaterialAccent)
        Source.EXTERNAL_ACCENT -> listOf(missingMaterialAccent, missingIdeAccent)
        else -> emptyList()
    }

private val missingMaterialAccent =
    AccentResolutionStep(Source.MATERIAL_THEME, null, StepOutcome.NOT_SET, "No Material Theme accent")
private val missingIdeAccent = AccentResolutionStep(Source.IDE_ACCENT, null, StepOutcome.NOT_SET, "No IDE accent")

private fun accentEffects(
    variant: AyuVariant?,
    settings: AyuSettingsView,
    licensed: Boolean,
): StudioAccentEffects? {
    if (variant == null) return null
    val enabled =
        mapOf(
            StudioAccentElement.BRACKET_MATCH to settings.bracketMatch,
            StudioAccentElement.INLAY_HINTS to settings.inlayHints,
            StudioAccentElement.CARET_ROW to settings.caretRow,
            StudioAccentElement.MATCHING_TAG to settings.matchingTag,
            StudioAccentElement.PROGRESS_BAR to settings.progressBar,
            StudioAccentElement.SCROLLBAR to settings.scrollbar,
            StudioAccentElement.LINKS to settings.links,
            StudioAccentElement.SEARCH_RESULTS to settings.searchResults,
        )
    val selections =
        enabled.mapValues { entry ->
            accentSelection(
                licensed = licensed,
                selected = entry.value,
                hasConflict = ConflictRegistry.getConflictFor(entry.key.id) != null,
                forceOverride = entry.key.id.name in settings.forceOverrides,
            )
        }
    val bracketMatch = selections.getValue(StudioAccentElement.BRACKET_MATCH) == StudioAccentSelection.APPLY
    return StudioAccentEffects(
        variant = variant,
        selections = Collections.unmodifiableMap(selections),
        bracketScopeEnabled = bracketMatch && licensed && settings.bracketScopeEnabled,
    )
}

private fun accentSelection(
    licensed: Boolean,
    selected: Boolean,
    hasConflict: Boolean,
    forceOverride: Boolean,
): StudioAccentSelection =
    when {
        licensed && !selected -> StudioAccentSelection.REARM
        !hasConflict || (licensed && forceOverride) -> StudioAccentSelection.APPLY
        else -> StudioAccentSelection.RESTORE
    }

private fun resolveUnderlineHeight(
    plan: AcceptancePlan.Commit,
    policy: AccentUiPolicy?,
    licensed: Boolean,
): Int? =
    when {
        policy?.overrideTabGeometry != true -> null
        !licensed -> DEFAULT_TAB_UNDERLINE_HEIGHT
        else -> {
            val appearance = checkNotNull(StudioTargets.current(plan.document, plan.target)).appearance
            StudioElementEditing.resolveUnderlineHeight(appearance)
        }
    }

internal fun appearanceSettings(
    document: StudioDocument,
    target: StudioTarget,
): AyuSettingsView = checkNotNull(StudioLegacyProjection.project(document, target)).settings

internal fun AcceptancePlan.Commit.effectiveEntitlement(observe: () -> LicenseEntitlement): LicenseEntitlement =
    confirmedEntitlementChange() ?: observe().takeUnless { it == LicenseEntitlement.UNKNOWN }
        ?: document.runtime.confirmedEntitlement()
