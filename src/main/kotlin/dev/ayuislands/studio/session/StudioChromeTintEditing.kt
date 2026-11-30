package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioList

/** Edits individual Chrome Tinting preferences independently of capability masks. */
internal object StudioChromeTintEditing {
    const val ENABLED_FIELD = "chromeTintingEnabled"
    private const val INTENSITY_FIELD = "chromeTintIntensity"
    private val surfaceFields =
        mapOf(
            AccentElementId.STATUS_BAR to "chromeStatusBar",
            AccentElementId.MAIN_TOOLBAR to "chromeMainToolbar",
            AccentElementId.TOOL_WINDOW_STRIPE to "chromeToolWindowStripe",
            AccentElementId.NAV_BAR to "chromeNavBar",
            AccentElementId.PANEL_BORDER to "chromePanelBorder",
        )
    private val editableFields = surfaceFields.values.toSet() + setOf(ENABLED_FIELD, INTENSITY_FIELD)

    val surfaces = StudioList(surfaceFields.keys)

    fun enabled(appearance: AppearanceSnapshot): Boolean =
        field(appearance, ENABLED_FIELD).value == RawValue.BooleanValue(true)

    fun selected(
        appearance: AppearanceSnapshot,
        surface: AccentElementId,
    ): Boolean = field(appearance, surfaceFields.getValue(surface)).value == RawValue.BooleanValue(true)

    fun hasSelectedSurface(appearance: AppearanceSnapshot): Boolean =
        appearance.accent.records.any {
            it.key.name in surfaceFields.values && it.value == RawValue.BooleanValue(true)
        }

    fun intensity(appearance: AppearanceSnapshot): Int =
        (field(appearance, INTENSITY_FIELD).value as RawValue.Integer).value

    fun hasEdits(draft: DraftRecord): Boolean = draft.tracking.touched.any { it.field.name in editableFields }

    fun setEnabled(
        draft: DraftRecord,
        enabled: Boolean,
    ): DraftRecord = edit(draft, ENABLED_FIELD, RawValue.BooleanValue(enabled))

    fun select(
        draft: DraftRecord,
        surface: AccentElementId,
        checked: Boolean,
    ): DraftRecord = edit(draft, surfaceFields.getValue(surface), RawValue.BooleanValue(checked))

    fun setIntensity(
        draft: DraftRecord,
        percent: Int,
    ): DraftRecord = edit(draft, INTENSITY_FIELD, RawValue.Integer(percent))

    private fun edit(
        draft: DraftRecord,
        name: String,
        value: RawValue,
    ): DraftRecord {
        val stored = field(draft.appearance, name)
        if (stored.value == value) return draft
        return StudioDraftPolicy.edit(draft, FieldAddress(stored.key), FieldValue.Present(value))
    }

    private fun field(
        appearance: AppearanceSnapshot,
        name: String,
    ): StudioField = appearance.accent.records.single { it.key.name == name }
}
