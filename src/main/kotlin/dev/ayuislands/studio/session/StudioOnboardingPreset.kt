package dev.ayuislands.studio.session

import dev.ayuislands.font.FontPreset
import dev.ayuislands.glow.GlowPreset
import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioFontEdit
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.TargetObservation
import java.util.UUID

/** Uses the preset card's section choices with the current appearance as its base. */
internal fun onboardingPresetRequest(
    document: StudioDocument,
    target: TargetObservation,
    operation: UUID,
    glow: GlowPreset,
    font: FontPreset,
): ApplyRequest? {
    val session =
        StudioSessionRecords.current(document, target.target, operation.toString(), DraftId("onboarding"))
            ?: return null
    val base = session.work.drafts.single()
    val glowEnabled = StudioGlowEditing.edit(base, StudioGlowEdit.Enable(true))
    val glowSelected = StudioGlowEditing.edit(glowEnabled, StudioGlowEdit.Preset(glow))
    val fontEnabled = StudioFontEditing.edit(glowSelected, StudioFontEdit.Enable(true))
    val fontSelected = StudioFontEditing.edit(fontEnabled, StudioFontEdit.Preset(font))
    val draft = StudioFontEditing.edit(fontSelected, StudioFontEdit.Reapply)
    val work = session.work.copy(drafts = StudioList(listOf(draft)))
    return ApplyRequest(session.copy(generation = 1, work = work), target.generation, ApplyOrigin.ONBOARDING)
}
