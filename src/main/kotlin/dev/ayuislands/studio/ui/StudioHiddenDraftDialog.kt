package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.ProfileId
import java.awt.BorderLayout
import java.awt.Component
import javax.swing.DefaultComboBoxModel
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.ListSelectionModel

internal enum class HiddenDraftAction(
    private val caption: String,
) {
    EDIT("Edit draft"),
    UPDATE("Update profile"),
    CREATE("Create profile…"),
    DISCARD("Discard changes…"),
    ;

    override fun toString(): String = caption
}

internal data class HiddenDraftRow(
    val draft: DraftId,
    val name: String,
    val update: ProfileId?,
    val hasReapply: Boolean,
) {
    val actions: List<HiddenDraftAction>
        get() =
            if (hasReapply) {
                listOf(HiddenDraftAction.EDIT, HiddenDraftAction.DISCARD)
            } else {
                HiddenDraftAction.entries.filter { it != HiddenDraftAction.UPDATE || update != null }
            }

    override fun toString(): String = name
}

internal data class HiddenDraftChoice(
    val draft: DraftId,
    val action: HiddenDraftAction,
)

internal typealias HiddenDraftPrompt = (Component, List<HiddenDraftRow>) -> HiddenDraftChoice?

internal fun askHiddenDraft(
    parent: Component,
    rows: List<HiddenDraftRow>,
): HiddenDraftChoice? {
    val dialog = StudioHiddenDraftDialog(parent, rows)
    return if (dialog.showAndGet()) dialog.choice else null
}

internal class StudioHiddenDraftDialog(
    parent: Component,
    rows: List<HiddenDraftRow>,
) : DialogWrapper(parent, true) {
    private val drafts =
        JBList(rows).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            visibleRowCount = rows.size.coerceAtMost(MAX_VISIBLE_DRAFTS)
            accessibleContext.accessibleName = "Other drafts with changes"
            selectedIndex = 0
        }
    private val actions = ComboBox<HiddenDraftAction>()
    private val instruction = JLabel()
    val content: JComponent = reviewPanel()

    val choice: HiddenDraftChoice?
        get() {
            val draft = drafts.selectedValue ?: return null
            val action = actions.selectedItem as? HiddenDraftAction ?: return null
            return HiddenDraftChoice(draft.draft, action)
        }

    init {
        title = "Review Draft Changes"
        setOKButtonText("Continue")
        setCancelButtonText("Return to Settings")
        init()
        drafts.addListSelectionListener { renderActions() }
        renderActions()
    }

    override fun getPreferredFocusedComponent(): JComponent = drafts

    override fun createCenterPanel(): JComponent = content

    private fun reviewPanel(): JComponent {
        val spacing = StudioUiTokens.spacing()
        val choices =
            JPanel(BorderLayout(spacing.fieldGap, 0)).apply {
                add(JLabel("Action").apply { labelFor = actions }, BorderLayout.WEST)
                add(actions, BorderLayout.CENTER)
            }
        return JPanel(BorderLayout(0, spacing.fieldGap)).apply {
            add(instruction, BorderLayout.NORTH)
            add(JBScrollPane(drafts), BorderLayout.CENTER)
            add(choices, BorderLayout.SOUTH)
        }
    }

    private fun renderActions() {
        val draft = drafts.selectedValue
        actions.model = DefaultComboBoxModel(draft?.actions.orEmpty().toTypedArray())
        instruction.text =
            if (draft?.hasReapply == true) {
                "Choose Edit draft to return to the pending preset reapply."
            } else {
                "Choose what to do with a draft before applying your changes."
            }
        isOKActionEnabled = draft != null
    }
}

private const val MAX_VISIBLE_DRAFTS = 6
