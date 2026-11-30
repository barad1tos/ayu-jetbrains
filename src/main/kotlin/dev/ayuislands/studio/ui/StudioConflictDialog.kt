package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import dev.ayuislands.studio.model.ConflictChoice
import java.awt.BorderLayout
import java.awt.Component
import java.awt.GridLayout
import javax.swing.ButtonGroup
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JRadioButton
import javax.swing.ListSelectionModel

internal data class PersistedConflictRow(
    val name: String,
    val latest: String,
    val draft: String,
) {
    override fun toString(): String = name
}

internal typealias PersistedConflictPrompt = (Component, List<PersistedConflictRow>) -> List<ConflictChoice>?

internal fun askPersistedConflicts(
    parent: Component,
    rows: List<PersistedConflictRow>,
): List<ConflictChoice>? {
    val dialog = StudioConflictDialog(parent, rows)
    return if (dialog.showAndGet()) dialog.choices else null
}

internal class StudioConflictDialog(
    parent: Component,
    rows: List<PersistedConflictRow>,
) : DialogWrapper(parent, true) {
    private val settings =
        JBList(rows).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            visibleRowCount = rows.size.coerceAtMost(MAX_VISIBLE_CONFLICTS)
            accessibleContext.accessibleName = "Conflicting settings"
            selectedIndex = 0
        }
    private val selections = MutableList(rows.size) { ConflictChoice.KEEP_LATEST }
    private val keepLatest = JRadioButton("Keep latest")
    private val useMine = JRadioButton("Use my change")
    private val latestValue = valueArea("Latest saved value")
    private val draftValue = valueArea("Your draft value")
    val content: JComponent = reviewPanel()

    val choices: List<ConflictChoice>
        get() = selections.toList()

    init {
        title = "Review Settings Conflicts"
        setOKButtonText("Apply Choices")
        setCancelButtonText("Return to Settings")
        init()
        ButtonGroup().apply {
            add(keepLatest)
            add(useMine)
        }
        settings.addListSelectionListener { renderChoice() }
        keepLatest.addActionListener { choose(ConflictChoice.KEEP_LATEST) }
        useMine.addActionListener { choose(ConflictChoice.USE_MINE) }
        renderChoice()
    }

    override fun getPreferredFocusedComponent(): JComponent = settings

    override fun createCenterPanel(): JComponent = content

    private fun choose(choice: ConflictChoice) {
        val index = settings.selectedIndex
        if (index in selections.indices) selections[index] = choice
    }

    private fun renderChoice() {
        val row = settings.selectedValue
        latestValue.text = row?.latest.orEmpty()
        draftValue.text = row?.draft.orEmpty()
        val choice = selections.getOrNull(settings.selectedIndex)
        keepLatest.isSelected = choice == ConflictChoice.KEEP_LATEST
        useMine.isSelected = choice == ConflictChoice.USE_MINE
        isOKActionEnabled = row != null
    }

    private fun reviewPanel(): JComponent {
        val spacing = StudioUiTokens.spacing()
        val values =
            JPanel(GridLayout(0, 1, 0, spacing.fieldGap)).apply {
                add(choicePanel(keepLatest, latestValue))
                add(choicePanel(useMine, draftValue))
            }
        return JPanel(BorderLayout(0, spacing.fieldGap)).apply {
            add(JLabel("These settings changed while your draft was open."), BorderLayout.NORTH)
            add(JBScrollPane(settings), BorderLayout.CENTER)
            add(values, BorderLayout.SOUTH)
        }
    }
}

private fun valueArea(name: String): JBTextArea =
    JBTextArea(VALUE_ROWS, VALUE_COLUMNS).apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        accessibleContext.accessibleName = name
    }

private fun choicePanel(
    choice: JRadioButton,
    value: JBTextArea,
): JPanel =
    JPanel(BorderLayout()).apply {
        add(choice, BorderLayout.NORTH)
        add(JBScrollPane(value), BorderLayout.CENTER)
    }

private const val MAX_VISIBLE_CONFLICTS = 6
private const val VALUE_ROWS = 2
private const val VALUE_COLUMNS = 32
