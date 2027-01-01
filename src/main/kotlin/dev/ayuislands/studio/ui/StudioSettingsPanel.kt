package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.ex.MultiLineLabel
import com.intellij.openapi.wm.BaseFocusWatcher
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.accent.toolbar.popup.AccentStripe
import dev.ayuislands.settings.BadgedTab
import dev.ayuislands.settings.SettingsBadges
import dev.ayuislands.settings.createScrollableTabContent
import dev.ayuislands.settings.renderSettingsGroupBadge
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.StudioProfileChoice
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.StudioSettingsView
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.Insets
import java.awt.event.ActionEvent
import java.awt.event.FocusEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JLayeredPane
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JViewport
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.border.AbstractBorder

/** An already-created native section; its preview binding consumes explicit local view inputs. */
internal class StudioSectionContent(
    val section: StudioSettingsSection,
    val component: JComponent,
    val preview: (PreviewMode) -> Unit,
    val comparisonHost: JPanel? = null,
)

internal enum class StudioCommunityLink(
    val title: String,
) {
    SHARE_SETUP("Share Your Setup"),
    REQUEST_FEATURE("Request a Feature"),
}

/** Keeps section and disclosure instances stable across renders. Section values and effects are host-owned. */
internal class StudioSettingsPanel(
    sections: List<StudioSectionContent>,
    version: String,
    selectProfile: (StudioProfileChoice) -> Unit,
    selectPreview: (PreviewMode) -> Unit,
    selectSection: (StudioSettingsSection) -> Unit,
    openCommunityLink: (StudioCommunityLink) -> Unit,
    profileActions: JPopupMenu? = null,
    variant: AyuVariant = AyuVariant.MIRAGE,
) : JPanel() {
    private val content = orderedContent(sections)
    private var rendered: StudioSettingsView? = null
    private val identity = StudioSettingsIdentity(version, variant) { rendered?.previewAccent?.toColor() }
    private val profiles = StudioProfileControls(selectProfile, selectPreview, profileActions, identity)
    private val tabs = StudioSettingsTabs { rendered?.acceptedAccent?.toColor() }
    private val defaultTabs = mutableListOf<Component?>()
    private var reviewTarget: String? = null
    private val badgeReview =
        ActionLink("Review new settings") {
            val index = reviewTarget?.let(tabs::indexOfTab) ?: -1
            if (index >= 0) {
                if (index == tabs.selectedIndex) {
                    selectSection(content[index].section)
                } else {
                    tabs.selectedIndex = index
                }
            }
        }.apply { isVisible = false }
    private val body = StudioSettingsBody(identity, profiles, badgeReview, tabs, communityMenu(openCommunityLink))
    private val spacing = StudioUiTokens.spacing()
    private val sharedCaption = JLabel("Shared across profiles")
    private val accentTitle = JLabel("Preview").apply { font = font.deriveFont(Font.BOLD) }
    private val comparison =
        JPanel(BorderLayout(spacing.groupGap, spacing.fieldGap)).apply {
            isOpaque = false
            add(sharedCaption, BorderLayout.NORTH)
            add(accentTitle, BorderLayout.WEST)
            add(profiles.comparison, BorderLayout.CENTER)
        }
    private val comparisonHosts = mutableListOf<JPanel>()
    private var appliedPreview: PreviewMode? = null
    private var isRendering = false
    private val stripe =
        AccentStripe { checkNotNull(rendered).previewAccent.value }.apply {
            isVisible = false
            val edge =
                JBColor.lazy { rendered?.let { headerInk(it.previewAccent.toColor(), background) } ?: foreground }
            border = BorderFactory.createMatteBorder(0, 0, 1, 0, edge)
        }

    init {
        layout = BorderLayout(0, spacing.groupGap)
        border = BorderFactory.createEmptyBorder(spacing.groupGap, spacing.groupGap, spacing.groupGap, spacing.groupGap)
        for (entry in content) {
            val page = studioPreviewColumn(entry.component)
            comparisonHosts.add(entry.comparisonHost ?: page)
            val scroll = createScrollableTabContent(page)
            page.border = StudioScrollInset(scroll)
            StudioTabFocus(scroll.viewport).install(page)
            defaultTabs.add(tabs.addSection(entry.section.title, scroll))
            if (entry.section == StudioSettingsSection.ACCENT) {
                // JBTabbedPane pads the scroll pane when it inserts the tab.
                scroll.border = BorderFactory.createEmptyBorder(spacing.groupGap, 0, spacing.fieldGap, 0)
            }
        }
        showComparison(tabs.selectedIndex)
        tabs.addChangeListener {
            val index = tabs.selectedIndex
            showComparison(index)
            if (!isRendering && rendered != null) selectSection(content[index].section)
        }
        add(stripe, BorderLayout.NORTH)
        add(body)
    }

    fun render(view: StudioSettingsView) {
        isRendering = true
        try {
            val mode = view.profiles.preview
            if (appliedPreview != mode) {
                // A partial refresh invalidates the prior mode as well as the attempted one.
                appliedPreview = null
                content.forEach { it.preview(mode) }
                appliedPreview = mode
            }
            profiles.render(view.profiles)
            profiles.renderBadges(view.pendingBadgeIds.toSet())
            renderTabBadges(view)
            tabs.selectedIndex = view.section.ordinal
            body.showStatus(statusText(view))
            rendered = view
            identity.repaint()
            tabs.repaint()
            stripe.isVisible = true
            stripe.repaint()
        } finally {
            isRendering = false
        }
    }

    private fun showComparison(index: Int) {
        sharedCaption.isVisible = content[index].section.isShared
        accentTitle.isVisible = content[index].section == StudioSettingsSection.ACCENT
        val host = comparisonHosts[index]
        if (comparison.parent !== host) {
            host.add(comparison, BorderLayout.NORTH)
            host.revalidate()
        }
    }

    private fun renderTabBadges(view: StudioSettingsView) {
        val anchors = SettingsBadges.studioRegistry.filter { it.tabTitle != null }
        val pending = anchors.filter { it.id in view.pendingBadgeIds }
        val pendingTabs = pending.map { it.tabTitle }.toSet()
        val accent = view.acceptedAccent.toColor()
        content.forEachIndexed { index, entry ->
            val title = entry.section.title
            val original = defaultTabs[index]
            val next = if (title in pendingTabs) BadgedTab(original, title, accent) else original
            tabs.setTabComponentAt(index, next)
        }
        for (anchor in anchors) {
            renderSettingsGroupBadge(tabs, anchor, accent, anchor in pending)
        }
        reviewTarget = pending.firstOrNull()?.tabTitle
        val availableSettings = pending.joinToString(", ") { it.title }
        badgeReview.toolTipText = availableSettings
        badgeReview.accessibleContext.accessibleDescription = availableSettings
        badgeReview.isVisible = reviewTarget != null
    }
}

/** Reserve only the part of the scrollbar that the platform draws over the settings column. */
private class StudioScrollInset(
    private val scroll: JScrollPane,
) : AbstractBorder() {
    override fun getBorderInsets(
        component: Component,
        insets: Insets,
    ): Insets {
        val bar = scroll.verticalScrollBar
        insets.set(0, 0, 0, 0)
        if (bar.isVisible && bar.width > 0) {
            val start = SwingUtilities.convertPoint(scroll, bar.x, 0, component).x
            if (start > 0) insets.right = (component.width - start).coerceIn(0, bar.width)
        }
        return insets
    }
}

/** Follow keyboard traversal through dynamic controls without moving the page on window activation. */
private class StudioTabFocus(
    private val viewport: JViewport,
) : BaseFocusWatcher() {
    override fun focusGained(event: FocusEvent) {
        if (event.isTemporary || event.cause !in traversalCauses) return
        val target = event.component
        viewport.scrollRectToVisible(SwingUtilities.convertRectangle(target.parent, target.bounds, viewport))
    }

    override fun focusLost(event: FocusEvent) = Unit
}

private val traversalCauses =
    setOf(
        FocusEvent.Cause.TRAVERSAL,
        FocusEvent.Cause.TRAVERSAL_FORWARD,
        FocusEvent.Cause.TRAVERSAL_BACKWARD,
        FocusEvent.Cause.TRAVERSAL_UP,
        FocusEvent.Cause.TRAVERSAL_DOWN,
    )

private fun orderedContent(sections: List<StudioSectionContent>): List<StudioSectionContent> {
    require(
        sections.size == StudioSettingsSection.entries.size &&
            sections.map { it.section }.toSet() == StudioSettingsSection.entries.toSet(),
    ) {
        "Studio settings require every section exactly once"
    }
    return StudioSettingsSection.entries.map { section -> sections.single { it.section == section } }
}

private const val NO_CHANGES = "No pending changes"

private fun statusText(view: StudioSettingsView): String =
    when (view.authority) {
        AuthorityStatus.READ_ONLY -> "Read-only settings"
        AuthorityStatus.RECOVERY ->
            if (view.acceptedCleanupPending) "Applied; cleanup needs attention" else "Recovery required"
        AuthorityStatus.READY -> if (view.profiles.hasPendingChanges) "Pending changes" else NO_CHANGES
    }

private fun communityMenu(open: (StudioCommunityLink) -> Unit): ActionLink =
    ActionLink("Community").apply {
        setDropDownLinkIcon()
        val nativeInk = foreground
        foreground =
            JBColor.lazy {
                headerInk(nativeInk, background ?: JBColor.background(), WcagForeground.TextTarget.PRIMARY_TEXT)
            }
        componentPopupMenu =
            JPopupMenu().apply {
                for (link in StudioCommunityLink.entries) {
                    add(JMenuItem(link.title).apply { addActionListener { open(link) } })
                }
            }
        addActionListener {
            val menu = componentPopupMenu
            menu.show(this, width - menu.preferredSize.width, height)
        }
        for (key in listOf(KeyEvent.VK_DOWN, KeyEvent.VK_ENTER)) {
            getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), "openCommunity")
        }
        actionMap.put(
            "openCommunity",
            object : AbstractAction() {
                override fun actionPerformed(event: ActionEvent) = doClick(0)
            },
        )
    }

/** Share unused header space without making Community an eighth tab or moving focus on resize. */
private class StudioSettingsBody(
    private val identity: StudioSettingsIdentity,
    private val profiles: StudioProfileControls,
    private val review: ActionLink,
    private val tabs: StudioSettingsTabs,
    private val community: ActionLink,
) : JLayeredPane() {
    private val spacing = StudioUiTokens.spacing()
    private val status = MultiLineLabel()
    private var statusMessage = ""

    init {
        add(profiles)
        add(review)
        add(tabs)
        setLayer(status, PALETTE_LAYER)
        setLayer(community, PALETTE_LAYER)
        add(status)
        add(community)
    }

    fun showStatus(message: String) {
        statusMessage = message
        status.accessibleContext.accessibleName = message
        status.foreground = if (message == NO_CHANGES) captionColor else foreground
        fitStatus()
    }

    private fun fitStatus() {
        val natural = status.getFontMetrics(status.font).stringWidth(statusMessage)
        val text = if (width in 1 until natural) statusMessage.replace("; ", ";\n") else statusMessage
        if (status.text != text) status.text = text
    }

    override fun getPreferredSize(): Dimension {
        val header = profiles.preferredSize
        val pages = tabs.preferredSize
        return Dimension(maxOf(header.width, pages.width), header.height + spacing.groupGap + pages.height)
    }

    override fun doLayout() {
        fitStatus()
        profiles.setSize(width, profiles.height)
        profiles.doLayout()
        val header = profiles.preferredSize
        profiles.setBounds(0, 0, width, header.height)
        var top = header.height
        if (review.isVisible) {
            val badge = review.preferredSize
            review.setBounds(0, top + spacing.fieldGap, badge.width, badge.height)
            top += spacing.fieldGap + badge.height
        }

        tabs.setSize(width, tabs.height)
        val last = tabs.getBoundsAt(tabs.tabCount - 1)
        val menu = community.preferredSize
        val message = status.preferredSize
        val reserved = maxOf(message.width, status.getFontMetrics(status.font).stringWidth(NO_CHANGES))
        val fitsHeader = header.width + spacing.pairedGap + reserved <= width
        val fitsTabs = last.y == tabs.getBoundsAt(0).y && last.maxX + spacing.pairedGap + menu.width <= width
        val menuX = width - menu.width
        if (fitsHeader && fitsTabs) {
            val brand = identity.preferredSize
            val baseline = (header.height - brand.height) / 2 + identity.getBaseline(brand.width, brand.height)
            val statusY = baseline - status.getBaseline(message.width, message.height)
            status.setBounds(brand.width + spacing.fieldGap, statusY, message.width, message.height)
            val menuY = top + spacing.groupGap + last.y + (last.height - menu.height) / 2
            community.setBounds(menuX, menuY, menu.width, menu.height)
        } else {
            top += spacing.groupGap
            val stacked = reserved + spacing.pairedGap > menuX
            val rowHeight = maxOf(message.height, menu.height)
            status.setBounds(0, top, message.width, rowHeight)
            if (stacked) top += rowHeight + spacing.fieldGap
            community.setBounds(menuX, top, menu.width, rowHeight)
            top += rowHeight
        }
        val tabTop = top + spacing.groupGap
        tabs.setBounds(0, tabTop, width, (height - tabTop).coerceAtLeast(0))
    }
}
