package dev.ayuislands.studio.session

import dev.ayuislands.settings.VcsSection
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList

internal sealed interface StudioDisclosureSave {
    val confirmedExpansion: Boolean?

    data class Saved(
        override val confirmedExpansion: Boolean,
    ) : StudioDisclosureSave

    data class Failed(
        override val confirmedExpansion: Boolean?,
    ) : StudioDisclosureSave

    data object Pending : StudioDisclosureSave {
        override val confirmedExpansion: Boolean? = null
    }
}

/** User-owned disclosure flags, independent of appearance drafts. */
internal enum class StudioDisclosure(
    val title: String,
    private val fieldName: String,
) {
    SYSTEM("System", "systemGroupExpanded"),
    OVERRIDES("Overrides", "overridesGroupExpanded"),
    CHROME_TINTING("Chrome Tinting", "chromeTintingGroupExpanded"),
    ACCENT_ROTATION("Accent Rotation", "accentRotationGroupExpanded"),
    ACCENT_ELEMENTS("Accent Elements", "accentElementsGroupExpanded"),
    VCS_DIFF(VcsSection.DIFF.title, "vcsDiffSectionExpanded"),
    VCS_MERGE(VcsSection.MERGE.title, "vcsMergeSectionExpanded"),
    VCS_BLAME(VcsSection.BLAME.title, "vcsBlameSectionExpanded"),
    ;

    fun expanded(ui: StudioFields): Boolean = (field(ui).value as RawValue.BooleanValue).value

    fun edit(
        document: StudioDocument,
        expanded: Boolean,
        transactionId: String,
    ): StudioDocument {
        val ui = document.auxiliary.ui
        val before = field(ui)
        val value = RawValue.BooleanValue(expanded)
        if (before.value == value) return document
        val updated = StudioFieldEdits.edit(before, FieldPart.Value, FieldValue.Present(value))
        val records = ui.records.map { if (it.key == before.key) updated else it }
        val header = document.header.copy(revision = document.header.revision + 1, transactionId = transactionId)
        return document.copy(
            header = header,
            auxiliary = document.auxiliary.copy(ui = ui.copy(records = StudioList(records))),
        )
    }

    private fun field(ui: StudioFields): StudioField = ui.records.single { it.key.name == fieldName }
}

internal val VcsSection.disclosure: StudioDisclosure
    get() =
        when (this) {
            VcsSection.DIFF -> StudioDisclosure.VCS_DIFF
            VcsSection.MERGE -> StudioDisclosure.VCS_MERGE
            VcsSection.BLAME -> StudioDisclosure.VCS_BLAME
        }
