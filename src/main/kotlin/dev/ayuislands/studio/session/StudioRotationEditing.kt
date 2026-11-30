package dev.ayuislands.studio.session

import dev.ayuislands.rotation.AccentRotationMode
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue

/** Edits rotation preferences in the draft while the acceptance planner owns its schedule. */
internal object StudioRotationEditing {
    const val ENABLED_FIELD = "accentRotationEnabled"
    const val MODE_FIELD = "accentRotationMode"
    const val INTERVAL_FIELD = "accentRotationIntervalHours"
    private val fields = setOf(ENABLED_FIELD, MODE_FIELD, INTERVAL_FIELD)

    fun hasEdits(draft: DraftRecord): Boolean = draft.tracking.touched.any { it.field.name in fields }

    fun setEnabled(
        draft: DraftRecord,
        enabled: Boolean,
    ): DraftRecord {
        val origin =
            if (enabled) {
                RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE
            } else {
                RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT
            }
        return edit(draft, ENABLED_FIELD, RawValue.BooleanValue(enabled), origin)
    }

    fun setMode(
        draft: DraftRecord,
        mode: AccentRotationMode,
    ): DraftRecord = edit(draft, MODE_FIELD, RawValue.Text(mode.name))

    fun setInterval(
        draft: DraftRecord,
        hours: Int,
    ): DraftRecord = edit(draft, INTERVAL_FIELD, RawValue.Integer(hours))

    private fun edit(
        draft: DraftRecord,
        fieldName: String,
        value: RawValue,
        origin: RotationAcceptanceOrigin = RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT,
    ): DraftRecord {
        val field =
            draft.appearance.accent.records
                .single { it.key.name == fieldName }
        if (field.value == value) return draft
        return StudioDraftPolicy.edit(draft, FieldAddress(field.key), FieldValue.Present(value), origin)
    }
}
