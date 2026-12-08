package dev.ayuislands.studio

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioAcceptedInput
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinRow
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.LANGUAGE_FALLBACK_ACCENT
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioOverrideEdits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioOverridePinsTest {
    @Test
    fun `successive project edits keep the accepted baseline and append exact rows in order`() {
        val defaults = catalogTestDocument().shared.mappings
        val accepted = seed(defaults, "projectAccents", "/work/old" to "future-color")
        val policy = SharedIntent.SystemPolicy(SystemAccentPolicy.BY_PROFILE, SystemAccentPolicy.FORCE_OFF)
        val add = StudioOverrideEdit.PutProject("/work/one", "<html>One</html>", AccentHex.require("#FFA659"))
        val other = StudioOverrideEdit.PutProject("/work/two", "Two", AccentHex.require("#5CCFE6"))
        val recolor = StudioOverrideEdit.Put(StudioPinKind.PROJECT, other.key, AccentHex.require("#DFBFFF"))
        val first = StudioOverrideEdits.edit(accepted, StudioList(listOf(policy)), add)
        val second = StudioOverrideEdits.edit(accepted, first, other)
        val pending = StudioOverrideEdits.edit(accepted, second, recolor)

        assertEquals(policy, pending.first())
        val pins = pending.filterIsInstance<SharedIntent.Field>().single { it.before.key.name == "projectAccents" }
        assertEquals(accepted.records.single { it.key == pins.before.key }, pins.before)
        assertEquals(
            listOf(
                StudioPinRow("/work/old", null, "future-color"),
                StudioPinRow("/work/one", "<html>One</html>", "#FFA659"),
                StudioPinRow("/work/two", "Two", "#DFBFFF"),
            ),
            StudioMappingsSnapshot(accepted, pending).rows(StudioPinKind.PROJECT),
        )
        assertEquals(
            listOf(StudioPinRow("/work/old", null, "future-color")),
            StudioMappingsSnapshot(accepted, empty()).rows(StudioPinKind.PROJECT),
        )
    }

    @Test
    fun `remove and revert change only the requested raw map entries`() {
        val defaults = catalogTestDocument().shared.mappings
        val pinned = seed(defaults, "projectAccents", "/work/old" to "#FFCD66")
        val named = seed(pinned, "projectDisplayNames", "/work/old" to "Old")
        val accepted = seed(named, "languageAccents", "future language" to "#dfbfff")
        val remove = StudioOverrideEdit.Remove(StudioPinKind.PROJECT, "/work/old")
        val pending = StudioOverrideEdits.edit(accepted, empty(), remove)
        assertEquals(
            listOf("projectAccents", "projectDisplayNames"),
            pending.map { assertIs<SharedIntent.Field>(it).before.key.name },
        )
        assertEquals(emptyList(), StudioMappingsSnapshot(accepted, pending).rows(StudioPinKind.PROJECT))
        assertEquals(
            listOf(StudioPinRow("future language", null, "#dfbfff")),
            StudioMappingsSnapshot(accepted, pending).rows(StudioPinKind.LANGUAGE),
        )

        val reverse = StudioOverrideEdit.PutProject("/work/old", "Old", AccentHex.require("#FFCD66"))
        assertEquals(empty(), StudioOverrideEdits.edit(accepted, pending, reverse))
    }

    @Test
    fun `a blank saved language fallback is ignored while its exact stored value is recorded`() {
        val defaults = catalogTestDocument().shared.mappings
        val original = defaults.records.single { it.key.name == LANGUAGE_FALLBACK_ACCENT }
        val raw = FieldValue.Present(RawValue.Text("  "))
        val accepted = StudioFieldEdits.edit(original, FieldPart.Value, raw)
        val fields = defaults.copy(records = StudioList(defaults.records.map { if (it == original) accepted else it }))
        val dependencies = mutableListOf<StudioAcceptedInput>()
        val mappings = StudioMappingsSnapshot(fields, empty(), dependencies::add)

        assertNull(mappings.languageFallbackAccent)
        val observed = dependencies.single()
        assertEquals(accepted.key, observed.address.field)
        assertEquals(raw, observed.value)
    }

    @Test
    fun `project rules keep blank forced entries and stage only the selected key`() {
        val defaults = catalogTestDocument().shared.mappings
        val blank = seed(defaults, "forcedProjectLanguages", "/work/old" to "  ")
        val accepted = seed(blank, "projectFallbackAccents", "/work/old" to "future-color")
        val project = "/work/new"
        val initial = StudioMappingsSnapshot(accepted, empty())
        assertTrue(initial.hasForcedLanguageEntry("/work/old"))
        assertNull(initial.forcedLanguageId("/work/old"))

        val forced = StudioOverrideEdits.edit(accepted, empty(), StudioOverrideEdit.ForceLanguage(project, "kotlin"))
        val fallback = StudioOverrideEdit.FallbackAccent(project, AccentHex.require("#73D0FF"))
        val pending = StudioOverrideEdits.edit(accepted, forced, fallback)
        val draft = StudioMappingsSnapshot(accepted, pending)
        assertEquals("kotlin", draft.forcedLanguageId(project))
        assertEquals("#73D0FF", draft.projectFallbackAccent(project))
        assertEquals("future-color", draft.projectFallbackAccent("/work/old"))
        assertTrue(draft.hasForcedLanguageEntry("/work/old"))
        assertFalse(initial.hasForcedLanguageEntry(project))
        assertFalse(initial.hasProjectFallbackCandidate(project))

        val cleared = StudioOverrideEdits.edit(accepted, pending, StudioOverrideEdit.ForceLanguage(project, null))
        val write = assertIs<SharedIntent.Field>(cleared.single())
        assertEquals(accepted.records.single { it.key.name == "projectFallbackAccents" }, write.before)
        val entries = assertIs<RawValue.OrderedMap>(write.after.value).entries
        assertEquals(listOf("/work/old", project), entries.map { it.key })
    }

    private fun empty(): StudioList<SharedIntent> = StudioList(emptyList())

    private fun seed(
        fields: StudioFields,
        name: String,
        entry: Pair<String, String>,
    ): StudioFields =
        fields.copy(
            records =
                StudioList(
                    fields.records.map { field ->
                        if (field.key.name == name) {
                            StudioFieldEdits.edit(
                                field,
                                FieldPart.MapEntry(entry.first),
                                FieldValue.Present(RawValue.Text(entry.second)),
                            )
                        } else {
                            field
                        }
                    },
                ),
        )
}
