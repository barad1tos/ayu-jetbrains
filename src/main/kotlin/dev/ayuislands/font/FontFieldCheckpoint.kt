package dev.ayuislands.font

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.FontPreferences

internal enum class FontFieldRollback { SKIPPED, RESTORED, FOREIGN }

/** One EDT-confined attempt to change an explicit group on the same native font owner. */
internal class FontFieldCheckpoint private constructor(
    private val scheme: EditorColorsScheme,
    private val surface: FontSurface,
    private val owner: FontPreferences,
    val change: FontFieldChange,
) {
    private var stage: Stage = Stage.Prepared

    val hasAttemptedWrite: Boolean get() = stage == Stage.Applied || stage is Stage.Writing

    fun apply() {
        check(stage == Stage.Prepared) { "Font field write already started" }
        check(surface.writeField(scheme, owner, change, ::recordStep)) { "Prepared font field write was not applied" }
        stage = Stage.Applied
    }

    /** Restore only the last observed or attempted value still owned by this operation. */
    fun restore(): FontFieldRollback =
        when (val observed = stage) {
            Stage.Prepared -> finish(FontFieldRollback.SKIPPED)
            is Stage.Finished -> observed.result
            Stage.Applied -> restore(FontWriteStep(change.target, change.target))
            is Stage.Writing -> restore(observed.step)
        }

    private fun restore(step: FontWriteStep): FontFieldRollback {
        if (surface.explicitOwner(scheme) !== owner) return finish(FontFieldRollback.FOREIGN)
        val actual = FontData.captureExact(owner)
        val field = change.field
        if (field.matches(actual, change.before)) return finish(FontFieldRollback.RESTORED)
        if (!field.matches(actual, step.before) && !field.matches(actual, step.target)) {
            return finish(FontFieldRollback.FOREIGN)
        }
        val rollback = change.copy(before = actual, target = change.before)
        check(surface.writeField(scheme, owner, rollback, ::recordStep)) { "Font field rollback was not applied" }
        return finish(FontFieldRollback.RESTORED)
    }

    private fun recordStep(step: FontWriteStep) {
        stage = Stage.Writing(step)
    }

    private fun finish(result: FontFieldRollback): FontFieldRollback {
        stage = Stage.Finished(result)
        return result
    }

    private sealed interface Stage {
        data object Prepared : Stage

        data class Writing(
            val step: FontWriteStep,
        ) : Stage

        data object Applied : Stage

        data class Finished(
            val result: FontFieldRollback,
        ) : Stage
    }

    companion object {
        fun capture(
            scheme: EditorColorsScheme,
            surface: FontSurface,
            field: FontPreferenceField,
            target: FontData,
        ): FontFieldCheckpoint? {
            val owner = checkNotNull(surface.explicitOwner(scheme)) { "Explicit font preference owner is unavailable" }
            val before = FontData.captureExact(owner)
            if (field.matches(before, target)) return null
            return FontFieldCheckpoint(scheme, surface, owner, FontFieldChange(field, before, target))
        }
    }
}
