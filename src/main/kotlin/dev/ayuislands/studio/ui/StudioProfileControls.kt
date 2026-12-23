package dev.ayuislands.studio.ui

import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.JBUI
import dev.ayuislands.settings.newFeatureBadgeLabel
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.StudioProfileChange
import dev.ayuislands.studio.model.StudioProfileChoice
import dev.ayuislands.studio.model.StudioProfileRow
import dev.ayuislands.studio.model.StudioProfileView
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagLayout
import java.awt.event.ActionEvent
import java.awt.event.ItemEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.ButtonGroup
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JToggleButton
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.plaf.basic.ComboPopup

/** Native controls emit identities only; the host allocates new drafts and dispatches session intents. */
internal class StudioProfileControls(
    private val select: (StudioProfileChoice) -> Unit,
    private val preview: (PreviewMode) -> Unit,
    actions: JPopupMenu? = null,
    identity: JComponent? = null,
) : JPanel() {
    private val picker = ProfilePicker()
    private val current = JToggleButton("Current")
    private val draft = JToggleButton("Draft")
    private val profileBadge = newFeatureBadgeLabel(true).apply { isVisible = false }
    private val previewBadge = newFeatureBadgeLabel(true).apply { isVisible = false }
    private val menuButton =
        actions?.let { menu ->
            JButton("…").apply {
                accessibleContext.accessibleName = "Profile actions"
                toolTipText = "Profile actions"
                val side = JBUI.scale(PROFILE_ACTION_SIZE)
                preferredSize = Dimension(side, side)
                margin = JBUI.emptyInsets()
                componentPopupMenu = menu
                menu.invoker = this
                addActionListener { menu.show(this, 0, height) }
            }
        }
    private var badgesInitialized = false
    private var rendered: StudioProfileView? = null
    private var isRendering = false

    init {
        val spacing = StudioUiTokens.spacing()
        layout = BorderLayout(0, spacing.fieldGap)
        val modes = JPanel(FlowLayout(FlowLayout.LEADING, 0, 0))
        val selection = ButtonGroup()
        for (button in listOf(current, draft)) {
            selection.add(button)
            modes.add(button)
        }
        val profile =
            JPanel(BorderLayout(spacing.fieldGap, 0)).apply {
                isOpaque = false
                add(heading("Profile", picker, profileBadge), BorderLayout.WEST)
                add(picker, BorderLayout.CENTER)
                menuButton?.let { button ->
                    add(
                        JPanel(GridBagLayout()).apply {
                            isOpaque = false
                            add(button)
                        },
                        BorderLayout.EAST,
                    )
                }
            }
        add(identity?.let { StudioProfileHeader(it, profile) } ?: profile, BorderLayout.NORTH)
        add(
            JPanel(FlowLayout(FlowLayout.LEADING, 0, 0)).apply {
                isOpaque = false
                add(heading("Preview", current, previewBadge))
                add(modes)
            },
            BorderLayout.SOUTH,
        )
        picker.renderer = ProfileRenderer()
        picker.addItemListener { event ->
            if (!isRendering && event.stateChange == ItemEvent.SELECTED) selected()
        }
        current.addActionListener { selectPreview(PreviewMode.CURRENT) }
        draft.addActionListener { selectPreview(PreviewMode.DRAFT) }
    }

    fun render(view: StudioProfileView) {
        isRendering = true
        try {
            rendered = view
            val items = view.rows.map(::ProfileItem)
            picker.model = DefaultComboBoxModel(items.toTypedArray())
            picker.selectedItem = items.singleOrNull { it.row.choice == view.selected }
            picker.isEnabled = view.rows.any { it.isEnabled }
            menuButton?.isEnabled = picker.isEnabled
            current.isSelected = view.preview == PreviewMode.CURRENT
            draft.isSelected = view.preview == PreviewMode.DRAFT
            current.isEnabled = view.isPreviewEnabled
            draft.isEnabled = view.isPreviewEnabled
            describeSelection()
            picker.accessibleContext.accessibleDescription = "Current appearance: ${view.currentName}"
        } finally {
            isRendering = false
        }
    }

    /** Row indicators remain for this dialog after accepted metadata retires the navigation badges. */
    fun renderBadges(pending: Set<String>) {
        if (badgesInitialized) return
        profileBadge.isVisible = "work-profiles" in pending
        previewBadge.isVisible = "settings-draft-preview" in pending
        badgesInitialized = true
    }

    private fun heading(
        title: String,
        control: JComponent,
        badge: JLabel,
    ): JPanel =
        JPanel(FlowLayout(FlowLayout.LEADING, StudioUiTokens.spacing().fieldGap, 0)).apply {
            isOpaque = false
            add(JLabel(title).apply { labelFor = control })
            add(badge)
        }

    private fun selected() {
        val row = (picker.selectedItem as? ProfileItem)?.row ?: return
        val view = rendered ?: return
        if (!picker.isEnabled || !row.isEnabled) {
            render(view)
            return
        }
        describeSelection()
        if (row.choice != view.selected) select(row.choice)
    }

    private fun selectPreview(mode: PreviewMode) {
        val view = rendered ?: return
        if (!isRendering && view.isPreviewEnabled && mode != view.preview) preview.invoke(mode)
    }

    private fun describeSelection() {
        val row = (picker.selectedItem as? ProfileItem)?.row
        val description = row?.let(::profileDescription) ?: "Profile"
        picker.accessibleContext.accessibleName = description
        // The fixed prefix also keeps HTML-shaped user names literal in native tooltips.
        picker.toolTipText = description
    }
}

/** Reflows the entire profile group together, without moving focusable children between containers. */
private class StudioProfileHeader(
    private val identity: JComponent,
    private val profile: JComponent,
) : JPanel(null) {
    private val spacing = StudioUiTokens.spacing()
    private var lastStacked: Boolean? = null

    init {
        isOpaque = false
        add(identity)
        add(profile)
    }

    override fun getPreferredSize(): Dimension {
        val identitySize = identity.preferredSize
        val profileSize = profile.preferredSize
        val preferredWidth = identitySize.width + spacing.pairedGap + maxOf(profileSize.width, minProfileWidth())
        val height =
            if (width > 0 && !fitsInline(identitySize.width)) {
                identitySize.height + spacing.fieldGap + profileSize.height
            } else {
                maxOf(identitySize.height, profileSize.height)
            }
        return Dimension(preferredWidth, height)
    }

    override fun doLayout() {
        val identitySize = identity.preferredSize
        val profileSize = profile.preferredSize
        val stacked = !fitsInline(identitySize.width)
        if (stacked) {
            identity.setBounds(0, 0, identitySize.width, identitySize.height)
            profile.setBounds(0, identitySize.height + spacing.fieldGap, width, profileSize.height)
        } else {
            val profileWidth =
                minOf(width - identitySize.width - spacing.pairedGap, maxOf(minProfileWidth(), profileSize.width))
            val rowHeight = maxOf(identitySize.height, profileSize.height)
            identity.setBounds(0, (rowHeight - identitySize.height) / 2, identitySize.width, identitySize.height)
            profile.setBounds(
                width - profileWidth,
                (rowHeight - profileSize.height) / 2,
                profileWidth,
                profileSize.height,
            )
        }
        if (lastStacked != stacked) {
            lastStacked = stacked
            revalidate()
        }
    }

    private fun fitsInline(identityWidth: Int): Boolean = width >= identityWidth + spacing.pairedGap + minProfileWidth()

    private fun minProfileWidth(): Int = maxOf(JBUI.scale(MIN_PROFILE_WIDTH), profile.minimumSize.width)

    private companion object {
        const val MIN_PROFILE_WIDTH = 245
    }
}

private const val PROFILE_ACTION_SIZE = 29

/** Bound the visible name in native font columns; full names remain in the model and accessibility text. */
private class ProfilePicker : JComboBox<ProfileItem>() {
    init {
        for (keyCode in listOf(KeyEvent.VK_UP, KeyEvent.VK_DOWN, KeyEvent.VK_HOME, KeyEvent.VK_END)) {
            val stroke = KeyStroke.getKeyStroke(keyCode, 0)
            val command = "ayu.profile.$keyCode"
            getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(stroke, command)
            actionMap.put(
                command,
                object : AbstractAction() {
                    override fun actionPerformed(event: ActionEvent) = navigate(keyCode, event)
                },
            )
        }
    }

    private fun navigate(
        keyCode: Int,
        event: ActionEvent,
    ) {
        if (!isEnabled) return
        val popup = accessibleContext.getAccessibleChild(0) as? ComboPopup
        if (!isPopupVisible || popup == null) {
            val stroke = KeyStroke.getKeyStroke(keyCode, 0)
            val binding = SwingUtilities.getUIInputMap(this, WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)?.get(stroke) ?: return
            SwingUtilities.getUIActionMap(this)?.get(binding)?.actionPerformed(event)
            return
        }
        val from = popup.list.selectedIndex
        val candidates =
            when (keyCode) {
                KeyEvent.VK_UP -> from - 1 downTo 0
                KeyEvent.VK_DOWN -> from + 1 until itemCount
                KeyEvent.VK_HOME -> 0 until itemCount
                else -> itemCount - 1 downTo 0
            }
        val target = candidates.firstOrNull { getItemAt(it).row.isEnabled } ?: return
        popup.list.selectedIndex = target
        popup.list.ensureIndexIsVisible(target)
        // Preserve native preview-only navigation: Enter commits, Escape abandons the highlight.
        if (!UIManager.getBoolean("ComboBox.noActionOnKeyNavigation")) selectedIndex = target
    }

    override fun getMinimumSize(): Dimension = measuredSize(super.getMinimumSize(), MINIMUM_NAME_COLUMNS)

    override fun getPreferredSize(): Dimension = measuredSize(super.getPreferredSize(), PREFERRED_NAME_COLUMNS)

    private fun measuredSize(
        native: Dimension,
        columns: Int,
    ): Dimension {
        val chrome = native.height + insets.left + insets.right
        val name = getFontMetrics(font).charWidth('m') * columns
        return Dimension(minOf(native.width, name + chrome), native.height)
    }

    private companion object {
        const val MINIMUM_NAME_COLUMNS = 8
        const val PREFERRED_NAME_COLUMNS = 20
    }
}

/** Native search uses visible names; empty search text excludes unavailable rows without hiding them. */
private class ProfileItem(
    val row: StudioProfileRow,
) {
    override fun toString(): String = if (row.isEnabled) displayName(row) else ""
}

private class ProfileRenderer : ColoredListCellRenderer<ProfileItem>() {
    override fun getListCellRendererComponent(
        list: JList<out ProfileItem>,
        value: ProfileItem?,
        index: Int,
        selected: Boolean,
        hasFocus: Boolean,
    ): Component {
        isEnabled = value?.row?.isEnabled == true
        return super.getListCellRendererComponent(list, value, index, selected, hasFocus)
    }

    override fun customizeCellRenderer(
        list: JList<out ProfileItem>,
        value: ProfileItem?,
        index: Int,
        selected: Boolean,
        hasFocus: Boolean,
    ) {
        val row = value?.row ?: return
        append(displayName(row))
        row.label.qualifier?.let { append(" · $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
        if (row.isCurrent) append(" · Current", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        for (change in row.pending) append(" · ${pendingName(change)}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        toolTipText = profileDescription(row)
    }
}

private fun displayName(row: StudioProfileRow): String = row.label.pendingName ?: row.label.name

private fun profileDescription(row: StudioProfileRow): String =
    "Profile: ${displayName(row)}${row.label.qualifier?.let { " · $it" }.orEmpty()}"

private fun pendingName(change: StudioProfileChange): String =
    when (change) {
        StudioProfileChange.CREATE -> "Create pending"
        StudioProfileChange.RENAME -> "Rename pending"
        StudioProfileChange.UPDATE -> "Update pending"
        StudioProfileChange.DELETE -> "Delete pending"
    }
