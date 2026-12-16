package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentMappingsView
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioAcceptedInput
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinKind.LANGUAGE
import dev.ayuislands.studio.model.StudioPinKind.PROJECT
import dev.ayuislands.studio.model.StudioPinRow

private const val PROJECT_NAMES = "projectDisplayNames"
private const val PROJECT_FALLBACKS = "projectFallbackAccents"
private const val FORCED_LANGUAGES = "forcedProjectLanguages"
internal const val LANGUAGE_FALLBACK_ACCENT = "languageFallbackAccent"

/** Retains each accepted field as its edit's conflict base. */
internal object StudioOverrideEdits {
    fun edit(
        accepted: StudioFields,
        pending: StudioList<SharedIntent>,
        edit: StudioOverrideEdit,
    ): StudioList<SharedIntent> =
        StudioList(
            when (edit) {
                is StudioOverrideEdit.Put ->
                    change(accepted.field(edit.kind.fieldName), pending, edit.key, edit.color.value)
                is StudioOverrideEdit.PutProject -> {
                    val colored = change(accepted.field(PROJECT.fieldName), pending, edit.key, edit.color.value)
                    change(accepted.field(PROJECT_NAMES), colored, edit.key, edit.name)
                }
                is StudioOverrideEdit.Remove -> {
                    val edits = change(accepted.field(edit.kind.fieldName), pending, edit.key, null)
                    if (edit.kind == PROJECT) change(accepted.field(PROJECT_NAMES), edits, edit.key, null) else edits
                }
                is StudioOverrideEdit.ForceLanguage ->
                    change(accepted.field(FORCED_LANGUAGES), pending, edit.projectKey, edit.languageId)
                is StudioOverrideEdit.FallbackAccent ->
                    change(accepted.field(PROJECT_FALLBACKS), pending, edit.projectKey, edit.color?.value)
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

    private fun StudioFields.field(name: String): StudioField = records.single { it.key.name == name }
}

/** A read-only view of the same raw pending fields used by the tables and accent resolution. */
internal class StudioMappingsSnapshot(
    accepted: StudioFields,
    pending: List<SharedIntent>,
    private val recordInput: ((StudioAcceptedInput) -> Unit)? = null,
) : AccentMappingsView {
    private val values =
        run {
            val edits = pending.filterIsInstance<SharedIntent.Field>().associate { it.after.key to it.after.value }
            accepted.records.associate { it.key.name to it.copy(value = edits[it.key] ?: it.value) }
        }

    fun rows(kind: StudioPinKind): List<StudioPinRow> {
        val names =
            when (kind) {
                PROJECT -> entries(PROJECT_NAMES).associate { it.key to it.text() }
                LANGUAGE -> emptyMap()
            }
        return entries(kind.fieldName).map { StudioPinRow(it.key, names[it.key], it.text()) }
    }

    fun keys(kind: StudioPinKind): Set<String> = entries(kind.fieldName).mapTo(linkedSetOf(), RawValue.Entry::key)

    override fun projectAccent(projectKey: String): String? = mappedText(PROJECT.fieldName, projectKey)

    fun projectDisplayName(projectKey: String): String? = mappedText(PROJECT_NAMES, projectKey)

    override fun forcedLanguageId(projectKey: String): String? =
        mappedText(FORCED_LANGUAGES, projectKey)?.trim()?.takeIf { it.isNotEmpty() }

    override fun hasForcedLanguageEntry(projectKey: String): Boolean =
        entries(FORCED_LANGUAGES).any { it.key == projectKey }

    override fun languageAccent(languageId: String): String? = mappedText(LANGUAGE.fieldName, languageId)

    override val hasLanguageAccents: Boolean
        get() = entries(LANGUAGE.fieldName).isNotEmpty()

    override val languageFallbackAccent: String?
        get() {
            val value = values[LANGUAGE_FALLBACK_ACCENT]?.value
            record(LANGUAGE_FALLBACK_ACCENT, FieldPart.Value, value)
            return (value as? RawValue.Text)?.value?.trim()?.takeIf { it.isNotEmpty() }
        }

    override fun projectFallbackAccent(projectKey: String): String? = mappedText(PROJECT_FALLBACKS, projectKey)

    override fun hasProjectFallbackCandidate(projectKey: String): Boolean =
        entries(PROJECT_FALLBACKS).any { it.key == projectKey }

    private fun mappedText(
        name: String,
        key: String,
    ): String? {
        val entry = entries(name).lastOrNull { it.key == key }
        record(name, FieldPart.MapEntry(key), entry?.value)
        return entry?.text()
    }

    private fun record(
        name: String,
        part: FieldPart,
        raw: RawValue?,
    ) {
        val observe = recordInput ?: return
        val field = values[name] ?: return
        val value = raw?.let(FieldValue::Present) ?: FieldValue.Absent
        observe(StudioAcceptedInput(FieldAddress(field.key, part), value))
    }

    private fun entries(name: String): List<RawValue.Entry> =
        (values.getValue(name).value as RawValue.OrderedMap).entries

    private fun RawValue.Entry.text(): String = (value as RawValue.Text).value
}
