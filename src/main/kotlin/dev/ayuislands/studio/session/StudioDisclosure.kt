package dev.ayuislands.studio.session

import dev.ayuislands.settings.VcsSection
import dev.ayuislands.studio.fields.editUiBoolean
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields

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
    ): StudioDocument = document.editUiBoolean(fieldName, expanded, transactionId)

    private fun field(ui: StudioFields): StudioField = ui.records.single { it.key.name == fieldName }
}

internal val VcsSection.disclosure: StudioDisclosure
    get() =
        when (this) {
            VcsSection.DIFF -> StudioDisclosure.VCS_DIFF
            VcsSection.MERGE -> StudioDisclosure.VCS_MERGE
            VcsSection.BLAME -> StudioDisclosure.VCS_BLAME
        }
