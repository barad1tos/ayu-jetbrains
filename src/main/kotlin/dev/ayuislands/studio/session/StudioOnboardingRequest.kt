package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.ApplyOrigin
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.StudioApplyCommand
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioFontEdit
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOnboardingChoice
import java.util.UUID

/** Applies the clicked choice to the appearance accepted when the command reaches the queue. */
internal fun onboardingRequest(
    document: StudioDocument,
    operation: UUID,
    command: StudioApplyCommand.Onboarding,
): ApplyRequest? {
    val target = command.target
    val session =
        StudioSessionRecords.current(document, target.target, operation.toString(), DraftId("onboarding"))
            ?: return null
    val work = session.work
    val choice = command.choice
    val requested = (choice as? StudioOnboardingChoice.Theme)?.selection
    val theme = requested?.takeUnless { it.source == it.selected }
    val changed =
        when (choice) {
            is StudioOnboardingChoice.Preset -> {
                val draft = applyPreset(work.drafts.single(), choice)
                work.copy(drafts = StudioList(listOf(draft)))
            }
            is StudioOnboardingChoice.Theme -> {
                val edit = theme?.let { StudioThemeEditing.rememberSelection(document.shared.system, it.selected) }
                if (edit == null) work else work.copy(shared = StudioList(listOf(edit)))
            }
            is StudioOnboardingChoice.Accent -> {
                val retained = StudioAccentContinuationPolicy.retainedColor(document, target.target, choice.variant)
                val draft = StudioAccentEditing.choose(work.drafts.single(), choice.variant, choice.color, retained)
                work.copy(drafts = StudioList(listOf(draft)))
            }
        }
    return ApplyRequest(
        session.copy(generation = 1, work = changed),
        target.generation,
        ApplyOrigin.ONBOARDING,
        themeChoice = theme,
    )
}

private fun applyPreset(
    draft: DraftRecord,
    choice: StudioOnboardingChoice.Preset,
): DraftRecord {
    val glowEnabled = StudioGlowEditing.edit(draft, StudioGlowEdit.Enable(true))
    val glowSelected = StudioGlowEditing.edit(glowEnabled, StudioGlowEdit.Preset(choice.glow))
    val fontEnabled = StudioFontEditing.edit(glowSelected, StudioFontEdit.Enable(true))
    val fontSelected = StudioFontEditing.edit(fontEnabled, StudioFontEdit.Preset(choice.font))
    return StudioFontEditing.edit(fontSelected, StudioFontEdit.Reapply)
}
