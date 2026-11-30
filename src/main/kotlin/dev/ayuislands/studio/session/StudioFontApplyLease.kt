package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.font.FontOwnershipStatus
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSchemeIdentity
import dev.ayuislands.font.FontSettings
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import dev.ayuislands.font.canonicalFontSchemeId
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioRuntimeState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

/** Applies an enabled preset to the explicit preferences of the already identified active scheme. */
internal class StudioFontApplyLease(
    private val delegate: StudioApplyLease,
    private val plan: AcceptancePlan.Commit,
    private val nativeDispatcher: CoroutineDispatcher,
    private val resolveFamily: suspend (FontSettings) -> String?,
    private val observeActive: () -> EditorColorsScheme,
    private val observeSchemes: () -> FontSchemeCensus,
) : StudioApplyLease by delegate {
    private data class PreparedPreset(
        val scheme: EditorColorsScheme,
        val schemeId: UUID,
        val preset: StudioFontPresetPlan,
    )

    private var prepared: PreparedPreset? = null

    override suspend fun qualifies(): Boolean {
        if (!delegate.qualifies()) return false
        val font = prepared ?: return true
        return withContext(nativeDispatcher) { observeActive() === font.scheme }
    }

    override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
        if (owner != EffectOwner.FONT) return delegate.capture(owner)
        val current = checkNotNull(StudioTargets.current(plan.document, plan.target))
        val font = StudioFontProjection.settings(current.appearance)
        if (!font.enabled) return delegate.capture(owner)
        val settings = checkNotNull(font.resolved) { "The accepted Font preset is unavailable" }
        val family = resolveFamily(settings)
        check(!family.isNullOrBlank()) { "The accepted Font family is unavailable" }
        return withContext(nativeDispatcher) {
            val scheme = observeActive()
            val id = canonicalFontSchemeId(scheme.metaProperties[FONT_OWNERSHIP_ID_KEY])
            check(id != null && observeSchemes().uniqueScheme(id) === scheme) {
                "The active Font scheme has no unique owner"
            }
            val schemeId = UUID.fromString(id)
            val ownership = StudioFontOwnership(plan.document.runtime)
            val currentPreferences = readExplicitPreferences(scheme, settings)
            val preset = planStudioFontPreset(schemeId, settings, family, currentPreferences, ownership)
            ownership.replace(preset.records)
            prepared = PreparedPreset(scheme, schemeId, preset)
            if (preset.targets.isEmpty()) return@withContext null
            StudioFontFieldOperation.capture(
                UUID.fromString(plan.document.header.transactionId),
                schemeId,
                preset.targets,
                nativeDispatcher,
                observeSchemes,
            )
        }
    }

    override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState {
        val runtime = delegate.settledRuntime(candidate)
        val font = prepared ?: return runtime
        withContext(nativeDispatcher) {
            val scheme = font.scheme
            check(observeSchemes().uniqueScheme(font.schemeId.toString()) === scheme) {
                "The Font scheme owner changed during Apply"
            }
            for ((owner, record) in font.preset.records) {
                if (record.status != FontOwnershipStatus.OWNED) continue
                val surface = owner.surface
                check(surface.isAvailable(scheme) && surface.captureExact(scheme) == record.applied) {
                    "The managed Font preferences changed during Apply"
                }
            }
        }
        return StudioFontOwnership(runtime).replace(font.preset.records)
    }

    override suspend fun release(accepted: StudioDocument?) {
        delegate.release(accepted)
        val preservedManualPreferences = prepared?.preset?.preservedManualPreferences == true
        prepared = null
        if (accepted != null && preservedManualPreferences) {
            FontSchemeIdentity.notifyChangedPreferencesPreserved()
        }
    }

    private fun readExplicitPreferences(
        scheme: EditorColorsScheme,
        settings: FontSettings,
    ): Map<FontSurface, FontSnapshot.Explicit> =
        buildMap {
            val editor = FontSurface.EDITOR
            val console = FontSurface.CONSOLE
            val editorPreferences = editor.captureExact(scheme) as? FontSnapshot.Explicit
            put(editor, checkNotNull(editorPreferences) { "The active Font scheme inherits editor preferences" })
            if (settings.applyToConsole && console.isAvailable(scheme)) {
                val consolePreferences = console.captureExact(scheme) as? FontSnapshot.Explicit
                if (consolePreferences != null) put(console, consolePreferences)
            }
        }
}
