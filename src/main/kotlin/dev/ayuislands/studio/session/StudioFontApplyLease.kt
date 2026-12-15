package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.options.SchemeState
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.font.FontApplyOrigin
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontOwnershipStatus
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSchemeIdentity
import dev.ayuislands.font.FontSettings
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import dev.ayuislands.font.canonicalFontSchemeId
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.ConflictChoice
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.NativeSurfaceChange
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioRuntimeState
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/** Captures native Font changes and verifies their ownership before publishing them. */
internal class StudioFontApplyLease(
    private val delegate: StudioApplyLease,
    private val plan: AcceptancePlan.Commit,
    private val nativeContext: CoroutineContext,
    private val resolveFamily: suspend (FontSettings) -> String?,
    private val observeActive: () -> EditorColorsScheme?,
    private val observeSchemes: () -> FontSchemeCensus,
) : StudioApplyLease by delegate {
    private data class PreparedFont(
        val activeScheme: EditorColorsScheme?,
        val schemes: List<StudioFontSchemeChanges>,
    )

    private data class SelectedScheme(
        val target: StudioFontSchemeTarget,
        val enrollment: AbstractColorsScheme? = null,
    )

    private var prepared: PreparedFont? = null

    override suspend fun qualifies(): Boolean {
        if (!delegate.qualifies()) return false
        val activeScheme = prepared?.activeScheme ?: return true
        return withContext(nativeContext) { observeActive() === activeScheme }
    }

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.FONT) return delegate.capture(owner)
        val removal = plan.route.fontRemoval
        if (removal != null) return captureRelease(owner, removal.removal.family)
        val current = checkNotNull(StudioTargets.current(plan.document, plan.target))
        val font = StudioFontProjection.settings(current.appearance)
        val selection = plan.route.fontSelection
        if (selection != null) {
            val origin = if (font.enabled) FontApplyOrigin.EXPLICIT else FontApplyOrigin.ONE_SHOT
            return captureAvailablePreset(selection, origin)
        }
        if (!font.enabled) return if (isFontEdit) captureRelease(owner) else delegate.capture(owner)
        val origin = if (isFontEdit) FontApplyOrigin.EXPLICIT else FontApplyOrigin.AUTOMATIC
        return captureAvailablePreset(font.resolved, origin)
    }

    private suspend fun captureAvailablePreset(
        settings: FontSettings?,
        origin: FontApplyOrigin,
    ): StudioOwnerOperation? {
        if (settings == null && origin == FontApplyOrigin.AUTOMATIC) return null
        checkNotNull(settings) { "The accepted Font preset is unavailable" }
        val family = resolveFamily(settings)
        if (family.isNullOrBlank() && origin == FontApplyOrigin.AUTOMATIC) return null
        check(!family.isNullOrBlank()) { "The accepted Font family is unavailable" }
        return withContext(nativeContext) { capturePreset(settings.copy(fontFamily = family), origin) }
            ?.refreshFontSchemeOnSettlement(nativeContext)
    }

    override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState {
        val runtime = delegate.settledRuntime(candidate)
        val font = prepared ?: return runtime
        withContext(nativeContext) {
            val census = observeSchemes()
            for ((target, _, expectedFonts) in font.schemes) {
                val (id, scheme) = target
                check(census.uniqueScheme(id.toString()) === scheme) { "The Font scheme owner changed during Apply" }
                for ((surface, expected) in expectedFonts) {
                    check(surface.isAvailable(scheme) && surface.captureExact(scheme) == expected) {
                        "The managed Font preferences changed during Apply"
                    }
                }
            }
        }
        val records = font.schemes.flatMap { it.records.entries }.associate { it.key to it.value }
        return StudioFontOwnership(runtime).replace(records)
    }

    override suspend fun release(accepted: StudioDocument?) {
        delegate.release(accepted)
        val preservedManualPreferences =
            prepared?.schemes?.any(StudioFontSchemeChanges::preservedManualPreferences) == true
        prepared = null
        if (accepted != null && preservedManualPreferences) {
            FontSchemeIdentity.notifyChangedPreferencesPreserved()
        }
    }

    private suspend fun captureRelease(
        owner: EffectOwner,
        family: String? = null,
    ): StudioOwnerOperation? {
        val release =
            withContext(nativeContext) {
                captureStudioFontRelease(
                    StudioFontOwnership(plan.document.runtime),
                    UUID.fromString(plan.document.header.transactionId),
                    nativeContext,
                    observeSchemes,
                    family,
                )
            } ?: return delegate.capture(owner)
        prepared = PreparedFont(null, release.schemes)
        return release.operation?.refreshFontSchemeOnSettlement(nativeContext)
    }

    private val isFontEdit: Boolean
        get() = plan.trigger == AcceptanceTrigger.USER_APPLY && plan.route.themeChoice == null

    private fun capturePreset(
        settings: FontSettings,
        origin: FontApplyOrigin,
    ): StudioOwnerOperation? {
        val scheme = observeActive()
        if (scheme == null && origin == FontApplyOrigin.AUTOMATIC) return null
        checkNotNull(scheme) { "The active Font scheme is unavailable" }
        val ownership = StudioFontOwnership(plan.document.runtime)
        val selected = selectScheme(scheme, ownership, origin) ?: return null
        val target = selected.target
        val consoleOwner = StudioFontOwner(target.id, FontSurface.CONSOLE)
        val observeConsole = settings.applyToConsole || consoleOwner in ownership
        val currentPreferences = observeFontPreferences(scheme, observeConsole)
        if (currentPreferences.editor.inherited && origin == FontApplyOrigin.AUTOMATIC) return null
        val reacquire = reviewedFontOwners(target.id, settings, currentPreferences, ownership)
        val preset = ownership.planFontPreset(target.id, settings, currentPreferences, origin, reacquire)
        ownership.replace(preset.records)
        prepared = PreparedFont(scheme, listOf(preset.changesFor(target)))
        val operation = UUID.fromString(plan.document.header.transactionId)
        val fields =
            StudioFontFieldOperation.captureObserved(
                operation,
                target,
                preset.targets,
                nativeContext,
                observeSchemes,
            )
        val native =
            preset.editorOverride?.let {
                StudioFontInheritance
                    .capture(target, operation, it, nativeContext, observeSchemes)
                    .followedBy(fields)
            } ?: fields
        val enrollment = selected.enrollment ?: return native
        return StudioFontSchemeEnrollment(enrollment, target.id, operation, native, nativeContext, observeSchemes)
    }

    private fun reviewedFontOwners(
        scheme: UUID,
        settings: FontSettings,
        observations: StudioFontObservations,
        ownership: StudioFontOwnership,
    ): Set<String> {
        if (!isFontEdit || plan.route.fontSelection != null) return emptySet()
        val reviewed = plan.native.filter { it.change.owner == EffectOwner.FONT }
        val current = studioFontConflicts(scheme, settings, observations, ownership)
        check(reviewed.map { it.change } == current) { "The native Font preferences changed after preflight" }
        return reviewed.filter { it.choice == ConflictChoice.USE_MINE }.mapTo(linkedSetOf()) { it.change.identity }
    }

    private fun StudioFontPresetPlan.changesFor(target: StudioFontSchemeTarget): StudioFontSchemeChanges {
        val expected =
            buildMap {
                for ((owner, record) in records) {
                    when (record?.status) {
                        FontOwnershipStatus.OWNED, FontOwnershipStatus.ONE_SHOT -> put(owner.surface, record.applied)
                        else -> Unit
                    }
                }
                restoredConsole?.let { put(FontSurface.CONSOLE, it) }
            }
        return StudioFontSchemeChanges(target, records, expected, preservedManualPreferences)
    }

    private fun selectScheme(
        scheme: EditorColorsScheme,
        ownership: StudioFontOwnership,
        origin: FontApplyOrigin,
    ): SelectedScheme? {
        val census = observeSchemes()
        val metadata = scheme.metaProperties[FONT_OWNERSHIP_ID_KEY]
        ownedSchemeId(scheme, census)?.let { return SelectedScheme(StudioFontSchemeTarget(it, scheme)) }
        if (origin == FontApplyOrigin.AUTOMATIC) return null
        check(metadata == null) { "The active Font scheme has no unique owner" }
        check(scheme is AbstractColorsScheme && census.observed(scheme)) { "The active Font scheme is unavailable" }
        check(scheme.schemeState != SchemeState.NON_PERSISTENT) { "The active scheme cannot store Font ownership" }
        val id = UUID.randomUUID()
        check(id.toString() !in census && FontSurface.entries.none { StudioFontOwner(id, it) in ownership }) {
            "The new Font scheme identity is already in use"
        }
        return SelectedScheme(StudioFontSchemeTarget(id, scheme), scheme)
    }
}

/** Observe existing ownership without enrolling a scheme or changing its preferences. */
internal fun observeStudioFontConflicts(
    scheme: EditorColorsScheme,
    census: FontSchemeCensus,
    settings: FontSettings,
    ownership: StudioFontOwnership,
): List<NativeSurfaceChange> {
    val id = ownedSchemeId(scheme, census) ?: return emptyList()
    val observations = observeFontPreferences(scheme, settings.applyToConsole)
    return studioFontConflicts(id, settings, observations, ownership)
}

private fun ownedSchemeId(
    scheme: EditorColorsScheme,
    census: FontSchemeCensus,
): UUID? {
    val id = canonicalFontSchemeId(scheme.metaProperties[FONT_OWNERSHIP_ID_KEY]) ?: return null
    return if (census.uniqueScheme(id) === scheme) UUID.fromString(id) else null
}

private fun observeFontPreferences(
    scheme: EditorColorsScheme,
    observeConsole: Boolean,
): StudioFontObservations {
    val editor = FontSurface.EDITOR
    val console = FontSurface.CONSOLE
    val editorPreferences = editor.captureExact(scheme) as? FontSnapshot.Explicit
    val baseline =
        editorPreferences?.let { StudioFontBaseline(it.preferences) }
            ?: StudioFontBaseline(FontData.captureExact(editor.preferences(scheme)), inherited = true)
    val consoleSnapshot = if (observeConsole && console.isAvailable(scheme)) console.captureExact(scheme) else null
    return StudioFontObservations(baseline, consoleSnapshot)
}

/** Uses the same scheme census for native Font capture and restart recovery. */
internal fun StudioApplyLeases.withFont(
    nativeContext: CoroutineContext,
    resolveFamily: suspend (FontSettings) -> String?,
    observeActive: () -> EditorColorsScheme?,
    observeSchemes: () -> FontSchemeCensus,
    observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() },
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.FONT,
        acquireOwner = { plan, acquireDelegate ->
            StudioFontApplyLease(
                acquireDelegate(),
                plan,
                nativeContext,
                resolveFamily,
                observeActive,
                observeSchemes,
            )
        },
        reattach = { journal, receipts ->
            val operation = checkNotNull(journal.applyRecoveryId())
            StudioFontRecovery
                .reattach(operation, receipts, observeProcess().getOrNull(), nativeContext, observeSchemes)
                ?.refreshFontSchemeOnSettlement(nativeContext)
        },
    )
