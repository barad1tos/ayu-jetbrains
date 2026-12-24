package dev.ayuislands.studio.ui

import com.intellij.util.ui.WrapLayout
import java.awt.FlowLayout
import javax.swing.ButtonGroup
import javax.swing.JPanel
import javax.swing.JToggleButton

/** Render a single choice with stable Swing buttons and explicit per-choice availability. */
internal class StudioChoiceButtons<T>(
    choices: List<T>,
    wrap: Boolean,
    createButton: (T) -> JToggleButton,
) : JPanel(if (wrap) WrapLayout(FlowLayout.LEADING, 0, 0) else FlowLayout(FlowLayout.LEADING, 0, 0)) {
    constructor(
        choices: List<T>,
        label: (T) -> String,
        wrap: Boolean = false,
        onSelect: (T) -> Unit,
    ) : this(choices, wrap, { choice ->
        JToggleButton(label(choice)).apply { addActionListener { onSelect(choice) } }
    })

    private val group = ButtonGroup()
    private val buttons = choices.associateWith(createButton)

    init {
        isOpaque = false
        for (button in buttons.values) {
            group.add(button)
            add(button)
        }
    }

    override fun getBaseline(
        width: Int,
        height: Int,
    ): Int {
        val first = buttons.values.firstOrNull() ?: return super.getBaseline(width, height)
        val size = first.preferredSize
        return first.getBaseline(size.width, size.height)
    }

    fun describeGroup(title: String) {
        getAccessibleContext().accessibleName = title
        buttons.values.forEach { it.accessibleContext.accessibleDescription = title }
    }

    fun focusChoice() {
        val target = buttons.values.firstOrNull { it.isSelected } ?: buttons.values.firstOrNull { it.isEnabled }
        target?.requestFocusInWindow()
    }

    fun render(
        selected: T?,
        editable: Boolean,
    ) = render(selected, available = { editable })

    fun render(
        selected: T?,
        available: (T) -> Boolean,
        tooltip: (T) -> String? = { null },
    ) {
        if (selected == null) group.clearSelection() else buttons.getValue(selected).isSelected = true
        for (choice in buttons.keys) {
            val button = buttons.getValue(choice)
            button.isEnabled = available(choice)
            button.toolTipText = tooltip(choice)
        }
    }
}
