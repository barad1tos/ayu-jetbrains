package dev.ayuislands.studio

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPinEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinRow
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioOverridePins
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class StudioOverridePinsTest {
    @Test
    fun `successive project edits keep the accepted baseline and append exact rows in order`() {
        val defaults = catalogTestDocument().shared.mappings
        val accepted = seed(defaults, "projectAccents", "/work/old" to "future-color")
        val policy = SharedIntent.SystemPolicy(SystemAccentPolicy.BY_PROFILE, SystemAccentPolicy.FORCE_OFF)
        val add = StudioPinEdit.PutProject("/work/one", "<html>One</html>", AccentHex.require("#FFA659"))
        val other = StudioPinEdit.PutProject("/work/two", "Two", AccentHex.require("#5CCFE6"))
        val recolor = StudioPinEdit.Put(StudioPinKind.PROJECT, other.key, AccentHex.require("#DFBFFF"))
        val first = StudioOverridePins.edit(accepted, StudioList(listOf(policy)), add)
        val second = StudioOverridePins.edit(accepted, first, other)
        val pending = StudioOverridePins.edit(accepted, second, recolor)

        assertEquals(policy, pending.first())
        val pins = pending.filterIsInstance<SharedIntent.Field>().single { it.before.key.name == "projectAccents" }
        assertEquals(accepted.records.single { it.key == pins.before.key }, pins.before)
        assertEquals(
            listOf(
                StudioPinRow("/work/old", null, "future-color"),
                StudioPinRow("/work/one", "<html>One</html>", "#FFA659"),
                StudioPinRow("/work/two", "Two", "#DFBFFF"),
            ),
            StudioOverridePins.rows(accepted, pending, StudioPinKind.PROJECT),
        )
        assertEquals(
            listOf(StudioPinRow("/work/old", null, "future-color")),
            StudioOverridePins.rows(accepted, empty(), StudioPinKind.PROJECT),
        )
    }

    @Test
    fun `remove and revert change only the requested raw map entries`() {
        val defaults = catalogTestDocument().shared.mappings
        val pinned = seed(defaults, "projectAccents", "/work/old" to "#FFCD66")
        val named = seed(pinned, "projectDisplayNames", "/work/old" to "Old")
        val accepted = seed(named, "languageAccents", "future language" to "#dfbfff")
        val remove = StudioPinEdit.Remove(StudioPinKind.PROJECT, "/work/old")
        val pending = StudioOverridePins.edit(accepted, empty(), remove)
        assertEquals(
            listOf("projectAccents", "projectDisplayNames"),
            pending.map { assertIs<SharedIntent.Field>(it).before.key.name },
        )
        assertEquals(emptyList(), StudioOverridePins.rows(accepted, pending, StudioPinKind.PROJECT))
        assertEquals(
            listOf(StudioPinRow("future language", null, "#dfbfff")),
            StudioOverridePins.rows(accepted, pending, StudioPinKind.LANGUAGE),
        )

        val reverse = StudioPinEdit.PutProject("/work/old", "Old", AccentHex.require("#FFCD66"))
        assertEquals(empty(), StudioOverridePins.edit(accepted, pending, reverse))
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
