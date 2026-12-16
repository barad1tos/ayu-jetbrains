package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.settings.AyuIslandsPreviewPanel
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.DraftIntent
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioAccentContinuationPolicy
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioElementEditing
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JLabel
import javax.swing.JPanel

internal data class StudioAccentView(
    val variant: AyuVariant,
    val draft: DraftRecord,
    val accepted: AppearanceSnapshot,
    val systemPolicy: SystemAccentPolicy,
    val isEditable: Boolean,
    val retainedAccent: AccentHex? = null,
    val acceptedSystemPolicy: SystemAccentPolicy = systemPolicy,
    val blockedElements: Set<AccentElementId> = emptySet(),
)

/** The Settings EDT owns this local sample. The host owns draft selection and acceptance. */
internal class StudioAccentSection(
    private val onDraftChanged: (DraftRecord) -> Unit,
    chooseCustom: ((AccentHex) -> AccentHex?)? = null,
    private val shuffleColor: (AyuVariant) -> AccentHex,
    val systemAppearanceAvailable: Boolean = SystemInfo.isMac,
    revealSystemRule: () -> Unit = {},
) {
    private val spacing = StudioUiTokens.spacing()
    private val sample = AyuIslandsPreviewPanel().apply { previewGlowEnabled = false }
    private val sampleView =
        sample.createComponent(leadingInset = 0).apply {
            accessibleContext.accessibleName = "Global accent sample"
        }
    private val previewColor = JLabel()
    private val systemNotice = JLabel("Following system accent").apply { isVisible = false }
    private val followSystem =
        JBCheckBox("Follow system accent color").apply {
            addActionListener { editSystemFollow(isSelected) }
        }
    private val ruleLink = ActionLink("") { revealSystemRule() }
    private val palette =
        StudioAccentPalette(
            onSelect = { color -> edit { color } },
            onCustom = {
                edit { view ->
                    val current = StudioAccentEditing.sample(view.draft.appearance, view.variant)
                    val pickAccent = chooseCustom ?: ::chooseProfileAccent
                    pickAccent(current)
                }
            },
            onShuffle = { edit { shuffleColor(it.variant) } },
        )
    private var rendered: StudioAccentView? = null
    private var mode = PreviewMode.CURRENT
    val content = StudioSectionContent(StudioSettingsSection.ACCENT, component(), ::preview)

    private fun chooseProfileAccent(current: AccentHex): AccentHex? =
        chooseStudioAccent(content.component, "Choose Accent Color", current)

    fun render(view: StudioAccentView) {
        rendered = view
        val followsSystem = StudioAccentPolicy.followsSystem(view.draft.appearance, view.systemPolicy)
        val selected = AccentHex.of(StudioAccentEditing.stored(view.draft.appearance, view.variant))
        palette.render(selected, view.isEditable && !followsSystem)
        followSystem.isSelected = StudioAccentPolicy.profileFollowsSystem(view.draft.appearance)
        followSystem.isEnabled = view.isEditable
        ruleLink.text = "System accent rule · ${view.systemPolicy.settingsLabel}"
        ruleLink.isVisible = view.systemPolicy != SystemAccentPolicy.BY_PROFILE
        preview(mode)
    }

    fun highlightElement(element: AccentElementId?) {
        sample.highlightedElement = element
        sample.updatePreview()
    }

    fun reset() {
        val before = rendered?.takeIf { it.isEditable } ?: return
        val answer =
            Messages.showYesNoDialog(
                "Reset this profile's accent for the current variant and turn off Follow system accent?",
                "Reset Accent",
                Messages.getWarningIcon(),
            )
        if (answer != Messages.YES) return
        val current = rendered?.takeIf { it.isEditable } ?: return
        if (!sameColorTarget(before, current)) return
        val next =
            StudioAccentEditing.reset(
                current.draft,
                current.variant,
                current.systemPolicy,
                current.retainedAccent,
            )
        if (next != current.draft) onDraftChanged(next)
    }

    private fun component(): JPanel =
        JPanel(BorderLayout(0, spacing.fieldGap)).apply {
            minimumSize = Dimension(0, 0)
            add(TitledSeparator("Accent Color"), BorderLayout.NORTH)
            add(
                JPanel(BorderLayout(0, spacing.fieldGap)).apply {
                    add(previewColor, BorderLayout.NORTH)
                    add(sampleView, BorderLayout.CENTER)
                    add(systemNotice, BorderLayout.SOUTH)
                },
                BorderLayout.CENTER,
            )
            add(paletteControls(), BorderLayout.SOUTH)
        }

    private fun paletteControls(): JPanel =
        JPanel(BorderLayout(0, spacing.fieldGap)).apply {
            add(palette, BorderLayout.NORTH)
            if (systemAppearanceAvailable) {
                add(
                    JPanel(BorderLayout(0, spacing.fieldGap)).apply {
                        add(followSystem, BorderLayout.NORTH)
                        add(ruleLink, BorderLayout.SOUTH)
                    },
                    BorderLayout.SOUTH,
                )
            }
        }

    private fun preview(selected: PreviewMode) {
        mode = selected
        val view = rendered ?: return
        val color = previewAccent(view, selected)
        systemNotice.isVisible =
            when (selected) {
                PreviewMode.CURRENT -> StudioAccentPolicy.followsSystem(view.accepted, view.acceptedSystemPolicy)
                PreviewMode.DRAFT -> StudioAccentPolicy.followsSystem(view.draft.appearance, view.systemPolicy)
            }
        sample.previewAccentHex = color.value
        val appearance = if (selected == PreviewMode.CURRENT) view.accepted else view.draft.appearance
        sample.previewToggles = StudioElementEditing.toggles(appearance)
        sample.previewConflicts = view.blockedElements
        previewColor.text = "Global accent sample · ${color.value}"
        sampleView.accessibleContext.accessibleDescription = previewColor.text
        sample.updatePreview()
    }

    private fun editSystemFollow(selected: Boolean) {
        val view = rendered ?: return
        if (!view.isEditable) return
        val draft = StudioAccentPolicy.editProfileFollow(view.draft, selected)
        if (draft != view.draft) onDraftChanged(draft)
    }

    private fun edit(pick: (StudioAccentView) -> AccentHex?) {
        val before = editableView() ?: return
        val color = pick(before) ?: return
        val current = editableView() ?: return
        if (!sameColorTarget(before, current)) return
        val next = StudioAccentEditing.choose(current.draft, current.variant, color, current.retainedAccent)
        if (next != current.draft) onDraftChanged(next)
    }

    private fun editableView(): StudioAccentView? =
        rendered?.takeIf { it.isEditable && !StudioAccentPolicy.followsSystem(it.draft.appearance, it.systemPolicy) }

    private fun sameColorTarget(
        before: StudioAccentView,
        current: StudioAccentView,
    ): Boolean {
        val sameDraft = before.draft.id == current.draft.id && before.variant == current.variant
        val sameSwatch =
            StudioAccentEditing.stored(before.draft.appearance, before.variant) ==
                StudioAccentEditing.stored(current.draft.appearance, current.variant)
        return sameDraft && before.retainedAccent == current.retainedAccent && sameSwatch
    }
}

/** Accent and Glow use the same local Current/Draft color. */
internal fun previewAccent(
    view: StudioAccentView,
    selected: PreviewMode,
): AccentHex {
    if (selected == PreviewMode.CURRENT) {
        return view.retainedAccent ?: StudioAccentEditing.sample(view.accepted, view.variant)
    }
    val draft = view.draft
    val retained = view.retainedAccent?.takeIf { view.acceptedSystemPolicy == view.systemPolicy }
    if (retained != null && draft.tracking.intent != DraftIntent.FULL_PROFILE) {
        val changesSource =
            StudioAccentContinuationPolicy.replacesAccent(
                view.accepted,
                draft.appearance,
                draft.tracking.reapply,
                view.variant,
                view.systemPolicy,
            )
        if (!changesSource) return retained
    }
    return StudioAccentEditing.sample(draft.appearance, view.variant)
}

internal fun globalAccent(
    appearance: AppearanceSnapshot,
    policy: SystemAccentPolicy,
    variant: AyuVariant,
): StudioGlobalAccent =
    StudioGlobalAccent(
        StudioAccentEditing.sample(appearance, variant),
        StudioAccentPolicy.followsSystem(appearance, policy),
    )
