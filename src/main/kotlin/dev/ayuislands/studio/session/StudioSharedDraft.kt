package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList

/** Shared controls edit the working projection while acceptance retains each field's confirmed conflict base. */
internal object StudioSharedDraft {
    fun project(
        accepted: StudioFields,
        pending: List<SharedIntent>,
    ): StudioFields {
        val edits = pending.filterIsInstance<SharedIntent.Field>().associate { it.after.key to it.after }
        return accepted.copy(records = StudioList(accepted.records.map { edits[it.key] ?: it }))
    }

    fun edit(
        accepted: StudioFields,
        pending: StudioList<SharedIntent>,
        change: (StudioFields) -> List<SharedIntent.Field>,
    ): StudioList<SharedIntent> {
        val requested = change(project(accepted, pending))
        if (requested.isEmpty()) return pending
        val confirmed = accepted.records.associateBy { it.key }
        val keys = requested.mapTo(hashSetOf()) { it.after.key }
        val retained = pending.filterNot { it is SharedIntent.Field && it.after.key in keys }
        val edited =
            requested.mapNotNull { intent ->
                val before = confirmed.getValue(intent.after.key)
                intent.takeIf { before.value != it.after.value }?.copy(before = before)
            }
        return StudioList(retained + edited)
    }
}
