package dev.ayuislands.studio.ui

import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.VcsSection
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.disclosure

/** Profile sections render the host's snapshots and submit edits through the same draft. */
internal class StudioProfileSections(
    replaceDraft: (DraftRecord) -> Unit,
    stageDraft: ((DraftRecord) -> DraftRecord) -> Unit,
    disclosure: (StudioDisclosure) -> StudioDisclosureBinding,
    onBadgeSeen: (String) -> Unit,
) {
    private val glow =
        StudioGlowSection(
            replaceDraft,
            onUnlock = { LicenseChecker.requestLicense("Unlock glow effects") },
            onBadgeSeen = onBadgeSeen,
        )
    private val vcs =
        StudioVcsSection(
            VcsSection.entries.associateWith { disclosure(it.disclosure) },
            stageDraft,
            unlock = { LicenseChecker.requestLicense("Unlock VCS color customization") },
        )

    val content = listOf(glow.content, vcs.content)

    fun visibleGlowBadges(): Set<String> = glow.visibleBadges()

    fun render(
        view: StudioAccentView,
        isLicensed: Boolean,
        pendingBadges: StudioList<String>,
    ) {
        glow.render(
            StudioGlowView(
                view.draft,
                view.accepted,
                previewAccent(view, PreviewMode.CURRENT).toColor(),
                previewAccent(view, PreviewMode.DRAFT).toColor(),
                view.isEditable,
                isLicensed,
                pendingBadges,
            ),
        )
        vcs.render(StudioVcsView(view.variant, view.accepted, view.draft.appearance, view.isEditable, isLicensed))
    }
}

internal fun DraftRecord.hasGlowOrVcsEdits(): Boolean {
    val fields = appearance.glow.records + appearance.vcs.records
    return tracking.touched.any { edit -> fields.any { it.key == edit.field } }
}
