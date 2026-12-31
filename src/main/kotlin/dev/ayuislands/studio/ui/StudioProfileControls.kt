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
import java.awt.GridBagLayout
import java.awt.event.ActionEvent
import java.awt.event.ItemEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JPopupMenu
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
    private val profileBadge = newFeatureBadgeLabel(true).apply { isVisible = false }
    val comparison: StudioPreviewComparison = StudioPreviewComparison(::selectPreview)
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
        layout = BorderLayout()
        val heading =
            JPanel(BorderLayout(spacing.fieldGap, 0)).apply {
                isOpaque = false
                add(JLabel("Profile").apply { labelFor = picker }, BorderLayout.CENTER)
                add(profileBadge, BorderLayout.EAST)
            }
        val profile =
            JPanel(BorderLayout(spacing.fieldGap, 0)).apply {
                isOpaque = false
                add(heading, BorderLayout.WEST)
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
        add(identity?.let { StudioProfileHeader(it, profile) } ?: profile, BorderLayout.CENTER)
        picker.renderer = ProfileRenderer()
        picker.addItemListener { event ->
            if (!isRendering && event.stateChange == ItemEvent.SELECTED) selected()
        }
    }

    fun render(view: StudioProfileView) {
        isRendering = true
        try {
            rendered = view
            val items = view.rows.map(::ProfileItem)
            val selected = items.singleOrNull { it.row.choice == view.selected }
            picker.prototypeDisplayValue = items.firstOrNull()
            picker.model = DefaultComboBoxModel(items.toTypedArray())
            picker.selectedItem = selected
            picker.isEnabled = view.rows.any { it.isEnabled }
            menuButton?.isEnabled = picker.isEnabled
            comparison.render(view, selected?.row?.let(::displayName))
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
        comparison.badge.isVisible = "settings-draft-preview" in pending
        badgesInitialized = true
    }

    private fun selected() {
        val item = picker.selectedItem as? ProfileItem ?: return
        val view = rendered ?: return
        if (!picker.isEnabled || !item.row.isEnabled) {
            render(view)
            return
        }
        describeSelection()
        val choice = item.row.choice
        if (choice != view.selected) select(choice)
    }

    private fun selectPreview(mode: PreviewMode) {
        val shownMode = rendered?.takeIf { it.isPreviewEnabled }?.preview ?: return
        if (!isRendering && mode != shownMode) preview(mode)
    }

    private fun describeSelection() {
        val row = (picker.selectedItem as? ProfileItem)?.row
        val description = row?.let(::profileDescription) ?: "Profile"
        picker.accessibleContext.accessibleName = description
        // The fixed prefix keeps Swing from treating profile names as HTML in tooltips.
        picker.toolTipText = description
    }
}

/** Wraps the profile controls as a group so they keep their focus order. */
private class StudioProfileHeader(
    private val identity: JComponent,
    private val profile: JComponent,
) : JPanel(null) {
    private val spacing = StudioUiTokens.spacing()
    private var lastHeight = 0

    init {
        isOpaque = false
        add(identity)
        add(profile)
    }

    override fun getPreferredSize(): Dimension {
        val identitySize = fitIdentity()
        val profileSize = profile.preferredSize
        val preferredWidth = identity.preferredSize.width + spacing.pairedGap + desiredWidth(profileSize)
        val height =
            if (width > 0 && !fitsInline(identitySize.width)) {
                identitySize.height + spacing.fieldGap + profileSize.height
            } else {
                maxOf(identitySize.height, profileSize.height)
            }
        return Dimension(preferredWidth, height)
    }

    override fun doLayout() {
        val identitySize = fitIdentity()
        val profileSize = profile.preferredSize
        val stacked = !fitsInline(identitySize.width)
        if (stacked) {
            identity.setBounds(0, 0, identitySize.width, identitySize.height)
            profile.setBounds(0, identitySize.height + spacing.fieldGap, width, profileSize.height)
        } else {
            val profileWidth = minOf(width - identitySize.width - spacing.pairedGap, desiredWidth(profileSize))
            val rowHeight = maxOf(identitySize.height, profileSize.height)
            identity.setBounds(0, (rowHeight - identitySize.height) / 2, identitySize.width, identitySize.height)
            profile.setBounds(
                width - profileWidth,
                (rowHeight - profileSize.height) / 2,
                profileWidth,
                profileSize.height,
            )
        }
        val nextHeight = maxOf(identity.y + identity.height, profile.y + profile.height)
        if (lastHeight != nextHeight) {
            lastHeight = nextHeight
            revalidate()
        }
    }

    // Stack just the version before moving the whole profile group to a separate row.
    private fun fitIdentity(): Dimension {
        val inline = identity.preferredSize
        if (width <= 0 || fitsInline(inline.width)) return inline
        val compact = identity.minimumSize
        return if (fitsInline(compact.width) || width < inline.width) compact else inline
    }

    private fun fitsInline(identityWidth: Int): Boolean = width >= identityWidth + spacing.pairedGap + minProfileWidth()

    private fun desiredWidth(preferred: Dimension): Int = maxOf(preferred.width, minProfileWidth())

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
        // A native popup renderer can add vertical padding after its first use.
        val height = maxOf(native.height, JBUI.scale(MINIMUM_HEIGHT))
        val chrome = height + insets.left + insets.right
        val name = getFontMetrics(font).charWidth('m') * columns
        return Dimension(name + chrome, height)
    }

    private companion object {
        const val MINIMUM_NAME_COLUMNS = 8
        const val PREFERRED_NAME_COLUMNS = 12
        const val MINIMUM_HEIGHT = 32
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
        toolTipText = profileDescription(row)
        if (index < 0) {
            appendWithClipping(displayName(row), DefaultFragmentTextClipper.INSTANCE)
            return
        }
        append(displayName(row))
        row.label.qualifier?.let { append(" · $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
        if (row.isCurrent) append(" · Current", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        for (change in row.pending) append(" · ${pendingName(change)}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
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
