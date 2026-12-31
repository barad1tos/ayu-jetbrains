package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.settings.AyuIslandsPreviewPanel
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.DraftId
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
    val isSourceEdited: Boolean = false,
)

/** The Settings EDT owns this local sample. The host owns draft selection and acceptance. */
internal class StudioAccentSection(
    private val onDraftChanged: (DraftRecord) -> Unit,
    chooseCustom: ((AccentHex) -> AccentHex?)? = null,
    private val shuffleColor: (AyuVariant) -> AccentHex,
    systemAppearanceAvailable: Boolean = SystemInfo.isMac,
    revealSystemRule: () -> Unit = {},
) {
    private val spacing = StudioUiTokens.spacing()
    private val sample = AyuIslandsPreviewPanel().apply { previewGlowEnabled = false }
    private val sampleView =
        sample.createComponent(leadingInset = 0).apply {
            accessibleContext.accessibleName = "Global accent sample"
        }
    private val previewColor = accentCaption("Global accent sample")
    private val fallback = accentCaption("")
    private val shuffle = accentAction("Shuffle") { edit(RecentAccent.GENERATED) { shuffleColor(it.variant) } }
    private val reset = accentAction("Reset to default", ::resetAccent)
    private val sampleColumn = studioPreviewColumn(sampleView)
    private val systemNotice = JLabel("Following system accent").apply { isVisible = false }
    val followSystem =
        if (systemAppearanceAvailable) {
            JBCheckBox("Follow system accent color").apply {
                addActionListener { editSystemFollow(isSelected) }
            }
        } else {
            null
        }
    private val ruleLink = accentAction("", revealSystemRule).apply { font = JBUI.Fonts.smallFont() }
    private val recent = StudioRecentColors { color -> edit { color } }
    private val sourceRow =
        JPanel(BorderLayout()).apply {
            isOpaque = false
            isVisible = false
        }
    private val details =
        JPanel(VerticalLayout(spacing.fieldGap)).apply {
            add(fallback)
            add(recent.component)
            add(systemNotice)
            if (followSystem != null) add(ruleLink, VerticalLayout.BOTTOM)
        }
    private val palette =
        StudioAccentPalette(
            onSelect = { color -> edit { color } },
            onCustom = {
                edit(RecentAccent.CUSTOM) { (variant, draft) ->
                    val current = StudioAccentEditing.sample(draft.appearance, variant)
                    val pickAccent = chooseCustom ?: ::chooseProfileAccent
                    pickAccent(current)
                }
            },
            heading = GlobalAccentHeading(shuffle, reset),
        )
    private var rendered: StudioAccentView? = null
    private var mode = PreviewMode.CURRENT
    val frame =
        StudioAccentFrame().apply {
            add(sourceRow)
            add(palette)
            add(details)
            sampleColumn.add(previewColor, BorderLayout.SOUTH)
            add(sampleColumn)
        }
    val content = StudioSectionContent(StudioSettingsSection.ACCENT, frame, ::preview, sampleColumn)

    private fun chooseProfileAccent(current: AccentHex): AccentHex? =
        chooseStudioAccent(content.component, "Choose Accent Color", current)

    fun render(view: StudioAccentView) {
        rendered = view
        val followsSystem = StudioAccentPolicy.followsSystem(view.draft.appearance, view.systemPolicy)
        val selected = AccentHex.of(StudioAccentEditing.stored(view.draft.appearance, view.variant))
        val sampleColor = selected ?: StudioAccentEditing.sample(view.draft.appearance, view.variant)
        val editable = view.isEditable && !followsSystem
        palette.render(selected, editable, sampleColor)
        recent.render(view, editable)
        shuffle.isEnabled = editable
        reset.isEnabled = view.isEditable
        fallback.isVisible = selected == null
        fallback.text = if (selected == null) "Default · ${sampleColor.value.uppercase()}" else ""
        followSystem?.isSelected = StudioAccentPolicy.profileFollowsSystem(view.draft.appearance)
        followSystem?.isEnabled = view.isEditable
        ruleLink.text = "System accent rule · ${view.systemPolicy.settingsLabel}"
        ruleLink.isVisible = view.systemPolicy != SystemAccentPolicy.BY_PROFILE
        preview(mode)
    }

    fun highlightElement(element: AccentElementId?) {
        sample.highlightedElement = element
        sample.updatePreview()
    }

    private fun resetAccent() {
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
        recent.clear(current)
        if (next != current.draft) onDraftChanged(next) else render(current)
    }

    fun discardHistory(draft: DraftId) = recent.discard(draft)

    fun showSource(source: StudioAccentSource) {
        sourceRow.add(source)
        sourceRow.isVisible = true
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
        sample.previewAccentHex = color.value.uppercase()
        val appearance = if (selected == PreviewMode.CURRENT) view.accepted else view.draft.appearance
        sample.previewToggles = StudioElementEditing.toggles(appearance)
        sample.previewConflicts = view.blockedElements
        val description = "${previewColor.text} · ${sample.previewAccentHex}"
        previewColor.accessibleContext.accessibleName = description
        sampleView.accessibleContext.accessibleDescription = description
        sample.updatePreview()
    }

    private fun editSystemFollow(selected: Boolean) {
        rendered?.run {
            if (!isEditable) return
            val updated = StudioAccentPolicy.editProfileFollow(draft, selected)
            if (updated != draft) onDraftChanged(updated)
        }
    }

    private fun edit(
        origin: RecentAccent? = null,
        pick: (StudioAccentView) -> AccentHex?,
    ) {
        val before = editableView() ?: return
        val color = pick(before) ?: return
        val current = editableView() ?: return
        if (!sameColorTarget(before, current)) return
        val next = StudioAccentEditing.choose(current.draft, current.variant, color, current.retainedAccent)
        if (origin != null) {
            recent.remember(current, origin, color)
            if (next == current.draft) recent.render(current, editable = true)
        }
        if (next != current.draft) onDraftChanged(next)
    }

    private fun editableView(): StudioAccentView? =
        rendered?.run {
            takeIf { isEditable && !StudioAccentPolicy.followsSystem(draft.appearance, systemPolicy) }
        }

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
): AccentHex =
    with(view) {
        if (selected == PreviewMode.CURRENT) {
            return@with retainedAccent ?: StudioAccentEditing.sample(accepted, variant)
        }
        retainedDraftAccent() ?: StudioAccentEditing.sample(draft.appearance, variant)
    }

internal fun StudioAccentView.retainedDraftAccent(): AccentHex? {
    val retained = retainedAccent ?: return null
    if (isSourceEdited || acceptedSystemPolicy != systemPolicy || draft.tracking.intent == DraftIntent.FULL_PROFILE) {
        return null
    }
    val replaced =
        StudioAccentContinuationPolicy.replacesAccent(
            accepted,
            draft.appearance,
            draft.tracking.reapply,
            variant,
            systemPolicy,
        )
    return retained.takeUnless { replaced }
}

internal fun globalAccent(
    appearance: AppearanceSnapshot,
    policy: SystemAccentPolicy,
    variant: AyuVariant,
    retained: AccentHex? = null,
): StudioGlobalAccent =
    StudioGlobalAccent(
        StudioAccentEditing.sample(appearance, variant),
        StudioAccentPolicy.followsSystem(appearance, policy),
        retained,
    )
