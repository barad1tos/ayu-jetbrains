package dev.ayuislands.studio.ui

import dev.ayuislands.font.FontData
import dev.ayuislands.studio.model.AcceptanceChoices
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ConflictChoice
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.ExtensionResolution
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldResolution
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.NativeResolution
import dev.ayuislands.studio.model.OpaqueRecord
import dev.ayuislands.studio.model.PolicyResolution
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.session.StudioFontValueCodec

internal fun resolveSettingConflicts(
    dialogs: StudioReviewDialogs,
    items: List<AcceptanceReview>,
    previous: AcceptanceChoices,
): AcceptanceChoices? {
    val conflicts = items.mapNotNull { review -> conflictRow(review)?.let { review to it } }
    if (conflicts.isEmpty()) return null
    val decisions = dialogs.chooseConflicts(dialogs.parent, conflicts.map { it.second }) ?: return null
    if (decisions.size != conflicts.size) return null
    return conflicts.zip(decisions).fold(previous) { choices, (entry, decision) ->
        withResolution(choices, entry.first, decision)
    }
}

private fun withResolution(
    choices: AcceptanceChoices,
    review: AcceptanceReview,
    decision: ConflictChoice,
): AcceptanceChoices =
    when (review) {
        is AcceptanceReview.Field -> {
            val retained = choices.fields.filterNot { it.conflict.address == review.conflict.address }
            choices.copy(fields = StudioList(retained + FieldResolution(review.conflict, decision)))
        }
        is AcceptanceReview.Policy -> choices.copy(policy = PolicyResolution(review.conflict, decision))
        is AcceptanceReview.Extensions -> {
            val retained = choices.extensions.filterNot { it.conflict.domain == review.conflict.domain }
            choices.copy(extensions = StudioList(retained + ExtensionResolution(review.conflict, decision)))
        }
        is AcceptanceReview.Native -> {
            val change = review.change
            val retained =
                choices.native.filterNot {
                    it.change.owner == change.owner &&
                        it.change.identity == change.identity
                }
            choices.copy(native = StudioList(retained + NativeResolution(change, decision)))
        }
        else -> choices
    }

private fun conflictRow(review: AcceptanceReview): PersistedConflictRow? =
    when (review) {
        is AcceptanceReview.Field -> {
            val conflict = review.conflict
            PersistedConflictRow(
                conflict.address.displayName(),
                conflict.latest.displayValue(),
                conflict.mine.displayValue(),
            )
        }
        is AcceptanceReview.Policy -> {
            val conflict = review.conflict
            PersistedConflictRow("System accent rule", conflict.latest.settingsLabel, conflict.mine.settingsLabel)
        }
        is AcceptanceReview.Extensions -> {
            val conflict = review.conflict
            val section = conflict.domain.name.lowercase()
            PersistedConflictRow(
                "Additional $section settings",
                extensionKeys(conflict.latest),
                extensionKeys(conflict.mine),
            )
        }
        is AcceptanceReview.Native -> {
            val change = review.change
            PersistedConflictRow(
                change.label,
                change.actual.displayNativeValue(change.owner),
                change.requested.displayNativeValue(change.owner),
            )
        }
        else -> null
    }

private fun FieldAddress.displayName(): String {
    val readable = displayFieldName(field.name)
    return when (val target = part) {
        FieldPart.Value -> readable
        is FieldPart.MapEntry -> "$readable · ${target.key}"
        FieldPart.MapOrder -> "$readable order"
    }
}

internal fun displayFieldName(name: String): String =
    WORD_BOUNDARY.replace(name, " ").lowercase().replaceFirstChar { it.uppercaseChar() }

private fun FieldValue.displayValue(): String =
    when (this) {
        FieldValue.Absent -> "Not set"
        is FieldValue.Present -> value.displayValue()
    }

private fun FieldValue.displayNativeValue(owner: EffectOwner): String {
    if (owner != EffectOwner.FONT || this !is FieldValue.Present) return displayValue()
    if (value == RawValue.Null) return "Inherited IDE font"
    return StudioFontValueCodec.decode(NativeValue.Present(value)).displayPreferences()
}

private fun FontData.displayPreferences(): String =
    buildString {
        appendLine(effectiveFamilies.joinToString(", "))
        appendLine(families.joinToString(", ") { family -> "${family.name} · ${family.size ?: templateSize} pt" })
        appendLine("Line spacing · $lineSpacing×")
        appendLine("Ligatures · ${if (ligatures) "On" else "Off"}")
        append("Weight · ${regularSubFamily ?: "Default"} / ${boldSubFamily ?: "Default bold"}")
    }

internal fun RawValue.displayValue(): String =
    when (this) {
        RawValue.Null -> "None"
        is RawValue.Text -> value
        is RawValue.BooleanValue -> if (value) "On" else "Off"
        is RawValue.Integer -> value.toString()
        is RawValue.LongValue -> value.toString()
        is RawValue.FloatBits -> Float.fromBits(bits).toString()
        is RawValue.OrderedMap -> entries.joinToString("\n") { "${it.key} · ${it.value.displayValue()}" }
        is RawValue.OrderedSet -> values.joinToString(", ")
        is RawValue.OrderedList -> values.joinToString(", ", transform = RawValue::displayValue)
        is RawValue.Bytes -> "Stored data"
    }

private fun extensionKeys(records: List<OpaqueRecord>): String =
    records.joinToString("\n") { it.key }.ifEmpty { "No additional settings" }

private val WORD_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])")
