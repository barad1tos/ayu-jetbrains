package dev.ayuislands.studio.ui

import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.studio.model.DraftId
import java.awt.Dimension
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.SwingConstants
import javax.swing.UIManager

internal enum class RecentAccent(
    val label: String,
) {
    CUSTOM("Saved custom"),
    GENERATED("Last generated"),
}

/** History belongs to the open Settings view. Recalling a color never replaces either choice. */
internal class StudioRecentColors(
    onSelect: (AccentHex) -> Unit,
) {
    private data class Key(
        val draft: DraftId,
        val variant: AyuVariant,
    )

    private val history = mutableMapOf<Key, MutableMap<RecentAccent, AccentHex>>()
    private var visibleColors: Map<RecentAccent, AccentHex> = emptyMap()
    private val choices =
        RecentAccent.entries.associateWith { origin ->
            accentAction(origin.label) { visibleColors[origin]?.let(onSelect) }
        }

    private val actions =
        JPanel(VerticalLayout(ACTION_GAP, SwingConstants.LEFT)).apply {
            isOpaque = false
            isVisible = false
            border = JBUI.Borders.emptyBottom(ACTION_GAP)
            for (choice in choices.values) add(choice)
        }
    private val heading =
        JToggleButton("Recent colors", UIManager.getIcon("Tree.collapsedIcon")).apply {
            selectedIcon = UIManager.getIcon("Tree.expandedIcon")
            font = JBUI.Fonts.label()
            isOpaque = false
            isContentAreaFilled = false
            isBorderPainted = false
            margin = JBUI.emptyInsets()
            horizontalAlignment = SwingConstants.LEADING
            border = JBUI.Borders.empty(2, 0)
            addItemListener { actions.isVisible = isSelected }
        }
    val component =
        JPanel(VerticalLayout(ACTION_GAP, SwingConstants.LEFT)).apply {
            isOpaque = false
            isVisible = false
            minimumSize = Dimension()
            border =
                JBUI.Borders.compound(
                    JBUI.Borders.customLineTop(accentFrameLine()),
                    JBUI.Borders.emptyTop(HEADING_INSET),
                )
            add(heading)
            add(actions)
        }

    fun remember(
        view: StudioAccentView,
        origin: RecentAccent,
        color: AccentHex,
    ) {
        history.getOrPut(Key(view.draft.id, view.variant)) { mutableMapOf() }[origin] = color
    }

    fun discard(draft: DraftId) {
        history.keys.removeAll { it.draft == draft }
    }

    fun clear(view: StudioAccentView) {
        history.remove(Key(view.draft.id, view.variant))
    }

    fun render(
        view: StudioAccentView,
        editable: Boolean,
    ) {
        visibleColors = history[Key(view.draft.id, view.variant)].orEmpty()
        component.isVisible = visibleColors.isNotEmpty()
        for (origin in RecentAccent.entries) {
            val color = visibleColors[origin]
            val link = choices.getValue(origin)
            link.text = if (color == null) origin.label else "${origin.label} · ${color.value.uppercase()}"
            link.isVisible = color != null
            link.isEnabled = editable && color != null
        }
    }

    private companion object {
        const val ACTION_GAP = 8
        const val HEADING_INSET = 10
    }
}
