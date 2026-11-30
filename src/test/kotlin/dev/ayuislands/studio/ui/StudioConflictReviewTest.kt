package dev.ayuislands.studio.ui

import dev.ayuislands.studio.model.AcceptanceChoices
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ConflictChoice
import dev.ayuislands.studio.model.ExtensionConflict
import dev.ayuislands.studio.model.ExtensionResolution
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldConflict
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldResolution
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.OpaqueRecord
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioBytes
import dev.ayuislands.studio.model.StudioDomain
import dev.ayuislands.studio.model.StudioList
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertEquals

class StudioConflictReviewTest {
    @Test
    fun `review keeps map address order and extension payload separate from display text`() {
        val map = LegacyFieldKey(LegacyStore.MAPPINGS, "projectAccents")
        val path = "/work/ayu"
        val sibling = "/work/other"
        val projectColor =
            FieldConflict(
                FieldAddress(map, FieldPart.MapEntry(path)),
                FieldValue.Present(RawValue.Text("#FFCD66")),
                FieldValue.Absent,
                FieldValue.Present(RawValue.Text("#5CCFE6")),
            )
        val ordering =
            FieldConflict(
                FieldAddress(map, FieldPart.MapOrder),
                order(path, sibling, "/work/third"),
                order(sibling, path, "/work/third"),
                order(path, "/work/third", sibling),
            )
        val latest = OpaqueRecord("future-glow", StudioBytes(byteArrayOf(3, -1)))
        val requested = OpaqueRecord("waveform-data", StudioBytes(byteArrayOf(4, 0)))
        val extension =
            ExtensionConflict(
                StudioDomain.GLOW,
                StudioList(emptyList()),
                StudioList(listOf(latest)),
                StudioList(listOf(requested)),
            )
        val items =
            listOf(
                AcceptanceReview.Field(projectColor),
                AcceptanceReview.Field(ordering),
                AcceptanceReview.Extensions(extension),
            )
        val dialogs =
            StudioReviewDialogs(
                JPanel(),
                chooseDraft = { _, _ -> error("No hidden draft was reported") },
                nameProfile = { _, _, _, _ -> error("No profile name was requested") },
                chooseConflicts = { _, rows ->
                    assertEquals(
                        listOf(
                            PersistedConflictRow("Project accents · $path", "Not set", "#5CCFE6"),
                            PersistedConflictRow(
                                "Project accents order",
                                "$sibling, $path, /work/third",
                                "$path, /work/third, $sibling",
                            ),
                            PersistedConflictRow("Additional glow settings", latest.key, requested.key),
                        ),
                        rows,
                    )
                    listOf(ConflictChoice.USE_MINE, ConflictChoice.KEEP_LATEST, ConflictChoice.KEEP_LATEST)
                },
            )
        val choices = resolvePersistedConflicts(dialogs, items, AcceptanceChoices())
        assertEquals(
            AcceptanceChoices(
                fields =
                    StudioList(
                        listOf(
                            FieldResolution(projectColor, ConflictChoice.USE_MINE),
                            FieldResolution(ordering, ConflictChoice.KEEP_LATEST),
                        ),
                    ),
                extensions = StudioList(listOf(ExtensionResolution(extension, ConflictChoice.KEEP_LATEST))),
            ),
            choices,
        )
    }

    private fun order(vararg projects: String): FieldValue =
        FieldValue.Present(RawValue.OrderedList(StudioList(projects.map { RawValue.Text(it) })))
}
