package dev.ayuislands.font

import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.settings.AyuIslandsState

/** Applies the shared Font ownership decisions to an IDE scheme and the legacy snapshot store. */
internal class FontOwnership(
    private val scheme: EditorColorsScheme,
    private val state: AyuIslandsState,
    private val identities: FontSchemeIdentity,
) {
    fun apply(
        settings: FontSettings,
        origin: FontApplyOrigin,
    ): Boolean {
        val family =
            if (settings.preset.isCurated) {
                FontDetector.resolveFamily(
                    settings.preset,
                ) ?: settings.preset.fontFamily
            } else {
                settings.fontFamily
            }
        // Read both surfaces before an editor write can affect inherited console preferences.
        val targets =
            FontSurface.entries
                .filter { it.isAvailable(scheme) }
                .associateWith { surface ->
                    resolveTarget(surface, settings, family)
                }
        val id = identities.resolve(scheme, origin) ?: return false
        var changed = false
        for (surface in targets.keys) {
            val surfaceChanged =
                if (surface == FontSurface.CONSOLE && !settings.applyToConsole) {
                    restoreSurface(surface, FontSchemeIdentity.key(id, surface))
                } else {
                    applySurface(
                        surface,
                        FontSchemeIdentity.key(id, surface),
                        targets.getValue(surface),
                        origin,
                    )
                }
            changed = surfaceChanged || changed
        }
        return changed
    }

    private fun resolveTarget(
        surface: FontSurface,
        settings: FontSettings,
        family: String,
    ): FontSnapshot {
        // Preserve live inheritance; applying the editor already updates the console.
        if (surface == FontSurface.CONSOLE && scheme.isUseEditorFontPreferencesInConsole) {
            return FontSnapshot.Inherited
        }
        val current = FontData.capture(surface.preferences(scheme))
        return FontSnapshot.Explicit(FontOwnershipPolicy.targetPreferences(surface, current, settings, family))
    }

    fun restore(family: String? = null): Boolean {
        val id = identities.resolve(scheme) ?: return false
        var changed = false
        // Restore explicit console ownership first; later editor restoration can affect inherited
        // values.
        for (surface in FontSurface.entries.reversed().filter { it.isAvailable(scheme) }) {
            changed =
                restoreSurface(
                    surface,
                    FontSchemeIdentity.key(id, surface),
                    family,
                ) ||
                changed
        }
        return changed
    }

    private fun applySurface(
        surface: FontSurface,
        key: String,
        target: FontSnapshot,
        origin: FontApplyOrigin,
    ): Boolean {
        val raw = state.fontOwnershipSnapshots[key]
        val existing = raw?.let(FontOwnershipCodec::decode)
        if (existing == null && (raw != null || origin == FontApplyOrigin.AUTOMATIC)) {
            identities.hasUnconfirmedIdentity = true
            return false
        }
        val decision = FontOwnershipPolicy.apply(existing, surface.capture(scheme), target, origin)
        return applyDecision(surface, key, decision)
    }

    private fun restoreSurface(
        surface: FontSurface,
        key: String,
        family: String? = null,
    ): Boolean {
        val raw = state.fontOwnershipSnapshots[key] ?: return false
        val record =
            FontOwnershipCodec.decode(raw)
                ?: run {
                    identities.hasUnconfirmedIdentity = true
                    return false
                }
        val decision =
            when (val plan = FontOwnershipPolicy.prepareRestore(record, family)) {
                FontRestorePlan.Skip -> return false
                is FontRestorePlan.Release -> plan.decision
                is FontRestorePlan.CheckCurrent -> plan.decide(surface.capture(scheme))
            }
        return applyDecision(surface, key, decision)
    }

    private fun applyDecision(
        surface: FontSurface,
        key: String,
        decision: FontOwnershipDecision,
    ): Boolean =
        when (decision) {
            FontOwnershipDecision.Unchanged -> false
            is FontOwnershipDecision.Retain -> {
                state.fontOwnershipSnapshots[key] = FontOwnershipCodec.encode(decision.record)
                if (decision.changedManagedPreferences) identities.hasChangedPreferences = true
                false
            }
            is FontOwnershipDecision.Write -> {
                val changed = writeOwned(surface, key, decision.target, decision.record)
                if (decision.releaseAfterWrite) state.fontOwnershipSnapshots.remove(key)
                changed
            }
        }

    private fun writeOwned(
        surface: FontSurface,
        key: String,
        target: FontSnapshot,
        record: FontOwnershipRecord,
    ): Boolean {
        state.fontOwnershipVersion = VERSION
        // Preserve the baseline before writing. Record actual partial writes for safe retry after a
        // failure.
        state.fontOwnershipSnapshots[key] = FontOwnershipCodec.encode(record)
        if (surface.capture(scheme) == target) return false
        try {
            surface.write(scheme, target)
        } finally {
            state.fontOwnershipSnapshots[key] =
                FontOwnershipCodec.encode(record.copy(applied = surface.capture(scheme)))
        }
        return true
    }

    companion object {
        const val VERSION = 2
    }
}

internal enum class FontOwnershipStatus {
    OWNED,
    ONE_SHOT,
    SUSPENDED,
    RELEASED,
}

internal enum class FontApplyOrigin {
    EXPLICIT,
    ONE_SHOT,
    AUTOMATIC,
}

internal data class FontOwnershipRecord(
    val status: FontOwnershipStatus,
    val baseline: FontSnapshot,
    val applied: FontSnapshot,
)
