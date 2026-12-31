package dev.ayuislands.studio.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import dev.ayuislands.accent.AyuVariant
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
import java.awt.FlowLayout
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPopupMenu

/** An already-created native section; its preview binding consumes explicit local view inputs. */
internal class StudioSectionContent(
    val section: StudioSettingsSection,
    val component: JComponent,
    val preview: (PreviewMode) -> Unit,
    val comparisonHost: JPanel? = null,
)

internal enum class StudioCommunityLink { SHARE_SETUP, REQUEST_FEATURE }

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
    private val status = JLabel()
    private val sharedCaption = JLabel("Shared across profiles")
    private val accentTitle = JLabel("Preview").apply { font = font.deriveFont(Font.BOLD) }
    private val comparison =
        JPanel(BorderLayout(StudioUiTokens.spacing().groupGap, StudioUiTokens.spacing().fieldGap)).apply {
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
        val spacing = StudioUiTokens.spacing()
        layout = BorderLayout(0, spacing.groupGap)
        border = BorderFactory.createEmptyBorder(spacing.groupGap, spacing.groupGap, spacing.groupGap, spacing.groupGap)
        val header =
            JPanel(BorderLayout(0, spacing.groupGap)).apply {
                add(stripe, BorderLayout.NORTH)
                add(
                    JPanel(BorderLayout(0, spacing.fieldGap)).apply {
                        add(profiles, BorderLayout.CENTER)
                        add(badgeReview, BorderLayout.SOUTH)
                    },
                    BorderLayout.CENTER,
                )
            }
        for (entry in content) {
            val page = studioPreviewColumn(entry.component)
            comparisonHosts.add(entry.comparisonHost ?: page)
            val scroll = createScrollableTabContent(page)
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
        add(header, BorderLayout.NORTH)
        add(tabs, BorderLayout.CENTER)
        add(communityFooter(status, spacing, openCommunityLink), BorderLayout.SOUTH)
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
            status.text = statusText(view)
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

private fun orderedContent(sections: List<StudioSectionContent>): List<StudioSectionContent> {
    require(
        sections.size == StudioSettingsSection.entries.size &&
            sections.map { it.section }.toSet() == StudioSettingsSection.entries.toSet(),
    ) {
        "Studio settings require every section exactly once"
    }
    return StudioSettingsSection.entries.map { section -> sections.single { it.section == section } }
}

private fun statusText(view: StudioSettingsView): String =
    when (view.authority) {
        AuthorityStatus.READ_ONLY -> "Read-only settings"
        AuthorityStatus.RECOVERY ->
            if (view.acceptedCleanupPending) "Applied; cleanup needs attention" else "Recovery required"
        AuthorityStatus.READY -> if (view.profiles.hasPendingChanges) "Pending changes" else "No pending changes"
    }

private fun communityFooter(
    status: JLabel,
    spacing: StudioSpacing,
    openCommunityLink: (StudioCommunityLink) -> Unit,
): JComponent {
    val links =
        JPanel(FlowLayout(FlowLayout.LEADING, spacing.fieldGap, 0)).apply {
            add(ActionLink("Share Your Setup") { openCommunityLink(StudioCommunityLink.SHARE_SETUP) })
            add(ActionLink("Request a Feature") { openCommunityLink(StudioCommunityLink.REQUEST_FEATURE) })
        }
    return JPanel(BorderLayout(0, spacing.fieldGap)).apply {
        add(status, BorderLayout.NORTH)
        add(links, BorderLayout.SOUTH)
    }
}
