package dev.ayuislands.studio.session

import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPinEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinRow

/** Builds the ordered pin view and preserves the accepted record as each edit's conflict base. */
internal object StudioOverridePins {
    fun rows(
        accepted: StudioFields,
        pending: List<SharedIntent>,
        kind: StudioPinKind,
    ): List<StudioPinRow> {
        val names =
            if (kind == StudioPinKind.PROJECT) {
                entries(accepted.field(PROJECT_NAMES), pending).associate { it.key to it.text() }
            } else {
                emptyMap()
            }
        return entries(accepted.field(kind.fieldName), pending).map { StudioPinRow(it.key, names[it.key], it.text()) }
    }

    fun edit(
        accepted: StudioFields,
        pending: StudioList<SharedIntent>,
        edit: StudioPinEdit,
    ): StudioList<SharedIntent> =
        StudioList(
            when (edit) {
                is StudioPinEdit.Put ->
                    change(accepted.field(edit.kind.fieldName), pending, edit.key, edit.color.value)
                is StudioPinEdit.PutProject -> {
                    val field = accepted.field(StudioPinKind.PROJECT.fieldName)
                    val colored = change(field, pending, edit.key, edit.color.value)
                    change(accepted.field(PROJECT_NAMES), colored, edit.key, edit.name)
                }
                is StudioPinEdit.Remove -> {
                    val removed = change(accepted.field(edit.kind.fieldName), pending, edit.key, null)
                    if (edit.kind == StudioPinKind.PROJECT) {
                        change(accepted.field(PROJECT_NAMES), removed, edit.key, null)
                    } else {
                        removed
                    }
                }
            },
        )

    private fun change(
        before: StudioField,
        pending: List<SharedIntent>,
        key: String,
        value: String?,
    ): List<SharedIntent> {
        val position = pending.indexOfFirst { it is SharedIntent.Field && it.before.key == before.key }
        val current = (pending.getOrNull(position) as? SharedIntent.Field)?.after ?: before
        val requested = value?.let { FieldValue.Present(RawValue.Text(it)) } ?: FieldValue.Absent
        val updated = StudioFieldEdits.edit(current, FieldPart.MapEntry(key), requested)
        val replacement = SharedIntent.Field(before, updated)
        return when {
            updated.value == before.value -> pending.filterIndexed { index, _ -> index != position }
            position < 0 -> pending + replacement
            else -> pending.mapIndexed { index, intent -> if (index == position) replacement else intent }
        }
    }

    private fun entries(
        field: StudioField,
        pending: List<SharedIntent>,
    ): List<RawValue.Entry> {
        val staged = pending.filterIsInstance<SharedIntent.Field>().firstOrNull { it.before.key == field.key }
        return ((staged?.after ?: field).value as RawValue.OrderedMap).entries
    }

    private fun StudioFields.field(name: String): StudioField = records.single { it.key.name == name }

    private fun RawValue.Entry.text(): String = (value as RawValue.Text).value

    private const val PROJECT_NAMES = "projectDisplayNames"
}
