package dev.ayuislands.settings

import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.RenderingHints
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.border.Border
import javax.swing.border.CompoundBorder

/**
 * A settings surface introduced in the current release cycle.
 *
 * [collapsibleGroupTitle] names the collapsible group hiding the anchor, or
 * null when the anchor is visible as soon as its tab opens. Grouped anchors
 * get an accent dot on the group title and retire on expansion instead of on
 * tab visit. A null [tabTitle] identifies an anchor visible in the Settings header.
 */
internal data class SettingsBadgeAnchor(
    val id: String,
    val title: String,
    val tabTitle: String?,
    val collapsibleGroupTitle: String? = null,
)

/**
 * Wayfinding for newly shipped settings: a header index on the root settings
 * page, an accent dot on tabs that contain pending anchors, and small "New"
 * pills on the anchor rows themselves.
 *
 * Decay model — seeing is acknowledging: selecting a tab acknowledges every
 * anchor on it (the dot clears live; pills and group-title suffixes stay for
 * the rest of the dialog session and are absent on the next open). A
 * per-anchor `BADGE_LIFETIME_MS` cap auto-acknowledges each entry so no badge
 * lives forever, and fresh installs are seeded fully acknowledged — a
 * brand-new user sees zero badges (onboarding and What's New own first-run).
 *
 * The registry is the only place newness is declared; ids reuse
 * `docs/features.yml` feature ids verbatim. Curate 3-5 anchors per release —
 * headline settings only — and delete entries older than about two minor
 * releases; `pruneStaleIds` keeps the persisted set bounded by the registry.
 */
internal object SettingsBadges {
    internal const val BADGE_LIFETIME_MS: Long = SETTINGS_BADGE_LIFETIME_MS

    val registry: List<SettingsBadgeAnchor> =
        listOf(
            SettingsBadgeAnchor(
                id = "chrome-tint-external-themes",
                title = "Chrome tint on external themes",
                tabTitle = "Plugins",
            ),
            SettingsBadgeAnchor(
                id = "glow-waveform",
                title = "ECG waveform glow",
                tabTitle = "Glow",
            ),
            SettingsBadgeAnchor(
                id = "glow-chaotic-routing",
                title = "Chaotic waveform routing",
                tabTitle = "Glow",
            ),
            SettingsBadgeAnchor(
                id = "glow-placement",
                title = "Glow placement",
                tabTitle = "Glow",
            ),
            SettingsBadgeAnchor(
                id = "accent-from-project-icon",
                title = "Accent from project icon",
                tabTitle = "Accent",
                collapsibleGroupTitle = "Overrides",
            ),
        )

    private val anchorIds = registry.map(SettingsBadgeAnchor::id)
    val studioRegistry: List<SettingsBadgeAnchor> =
        listOf(
            SettingsBadgeAnchor("work-profiles", "Work profiles", tabTitle = null),
            SettingsBadgeAnchor("settings-draft-preview", "Current and Draft preview", tabTitle = null),
        ) + registry

    fun pendingStudioAnchors(
        installedVersion: String?,
        acknowledged: Set<String>,
    ): List<SettingsBadgeAnchor> =
        if (installedVersion == null) emptyList() else studioRegistry.filter { it.id !in acknowledged }

    // Session-scoped wiring, refreshed on every Settings build: panels report
    // whether their collapsible group is currently expanded, and the installed
    // badge view registers one refresh hook so panel-side acknowledgements
    // clear tab dots and group dots live. Rebuilding Settings overwrites both;
    // stale entries from a closed dialog are harmless no-ops.
    private val groupExpanded = mutableMapOf<String, () -> Boolean>()
    private val anchorVisible = mutableMapOf<String, () -> Boolean>()
    internal var onBadgesChanged: (() -> Unit)? = null

    fun pendingAnchors(state: AyuIslandsState): List<SettingsBadgeAnchor> {
        // Defensive fresh-install check: UpdateNotifier seeds the set on first
        // run, but Settings may open before the startup activity gets there.
        if (state.lastSeenVersion == null) return emptyList()
        return registry.filter { it.id !in state.acknowledgedSettingsBadges }
    }

    fun isPending(
        state: AyuIslandsState,
        anchorId: String,
    ): Boolean = pendingAnchors(state).any { it.id == anchorId }

    /**
     * Seeing is acknowledging — for what a visit can actually show: anchors
     * behind a collapsed collapsible group survive the visit and retire via
     * [acknowledgeAnchor] when the group expands.
     */
    fun acknowledgeTab(
        state: AyuIslandsState,
        tabTitle: String,
    ) {
        editProgress(state) {
            for (anchor in registry) {
                if (anchor.tabTitle == tabTitle && isVisibleOnTabVisit(anchor)) acknowledge(anchor.id)
            }
        }
    }

    /** Direct retirement (group expanded, deep link followed) with a live badge refresh. */
    fun acknowledgeAnchor(
        state: AyuIslandsState,
        anchorId: String,
    ) {
        editProgress(state) { acknowledge(anchorId) }
        onBadgesChanged?.invoke()
    }

    /** Panels report their collapsible group's live expanded state per anchor. */
    fun registerGroupExpanded(
        anchorId: String,
        isExpanded: () -> Boolean,
    ) {
        groupExpanded[anchorId] = isExpanded
    }

    /** Direct anchors report whether their row is currently visible. */
    fun registerAnchorVisible(
        anchorId: String,
        isVisible: () -> Boolean,
    ) {
        anchorVisible[anchorId] = isVisible
    }

    // No registered supplier means the group never got built on this dialog
    // (stub tab, hidden section) — the spoiler cannot gate the anchor, so a
    // tab visit retires it; otherwise the badge would be unreachable there.
    private fun isVisibleOnTabVisit(anchor: SettingsBadgeAnchor): Boolean =
        anchorVisible[anchor.id]?.invoke() != false &&
            (anchor.collapsibleGroupTitle == null || groupExpanded[anchor.id]?.invoke() != false)

    /**
     * Drops the session wiring. Called from the Settings dialog's dispose so
     * the refresh closure and expanded suppliers stop pinning the closed
     * dialog's component tree; also resets state between tests.
     */
    fun clearSessionWiring() {
        groupExpanded.clear()
        anchorVisible.clear()
        onBadgesChanged = null
    }

    fun startupProgress(
        progress: SettingsBadgeProgress,
        change: StartupVersionChange,
        nowMs: Long,
        anchors: List<SettingsBadgeAnchor> = registry,
    ): SettingsBadgeProgress {
        val ids = anchors.map(SettingsBadgeAnchor::id)
        val edit = BadgeProgressEdit(progress)
        if (change == StartupVersionChange.FIRST_INSTALL) {
            ids.forEach(edit::acknowledge)
        } else {
            if (change == StartupVersionChange.UPDATED) edit.prune(ids)
            edit.migrateLegacyExpiry(anchorIds)
            edit.expire(ids, nowMs)
            edit.arm(ids, nowMs)
        }
        return edit.result()
    }

    private inline fun editProgress(
        state: AyuIslandsState,
        edit: BadgeProgressEdit.() -> Unit,
    ) {
        val changed = BadgeProgressEdit(state.badgeProgress()).apply(edit)
        writeProgress(state, changed.result())
    }

    private fun AyuIslandsState.badgeProgress() =
        SettingsBadgeProgress(acknowledgedSettingsBadges, settingsBadgeDeadlines, settingsBadgesExpireAtMs)

    private fun writeProgress(
        state: AyuIslandsState,
        progress: SettingsBadgeProgress,
    ) {
        if (state.acknowledgedSettingsBadges != progress.acknowledged) {
            state.acknowledgedSettingsBadges = progress.acknowledged.toMutableSet()
        }
        if (state.settingsBadgeDeadlines != progress.deadlines) {
            state.settingsBadgeDeadlines = progress.deadlines.toMutableMap()
        }
        state.settingsBadgesExpireAtMs = progress.legacyExpiryMs
    }

    /** Fresh install: everything is new to this user, so nothing is badged. */
    fun seedAllAcknowledged(state: AyuIslandsState) = editProgress(state) { anchorIds.forEach(::acknowledge) }

    /** The registry bounds the persisted set by removing obsolete entries. */
    fun pruneStaleIds(state: AyuIslandsState) = editProgress(state) { prune(anchorIds) }

    /** Arms only newly discovered anchors; existing deadlines never move. */
    fun armExpiry(
        state: AyuIslandsState,
        nowMs: Long,
    ) = editProgress(state) { arm(anchorIds, nowMs) }

    /** Called on startup: each pending anchor retires at its own cap. */
    fun expireIfDue(
        state: AyuIslandsState,
        nowMs: Long,
    ) = editProgress(state) { expire(anchorIds, nowMs) }
}

/** Native surfaces share the existing badge appearance without owning acknowledgement state. */
internal fun newFeatureBadgeLabel(pending: Boolean): JLabel =
    JBLabel("New").apply {
        styleNewFeatureBadge()
        isVisible = pending
    }

private fun JLabel.styleNewFeatureBadge() {
    font = JBUI.Fonts.smallFont()
    foreground = JBUI.CurrentTheme.Link.Foreground.ENABLED
    accessibleContext.accessibleDescription = "New in this release"
}

private const val DOT_MARKER = "ayu.newSettingsDotMarker"
private const val DOT_ORIGINAL_BORDER = "ayu.newSettingsDotOriginalBorder"

internal fun renderSettingsGroupBadge(
    tabs: JBTabbedPane,
    anchor: SettingsBadgeAnchor,
    accent: Color,
    pending: Boolean,
    tabIndex: Int = tabs.indexOfTab(anchor.tabTitle),
) {
    val groupTitle = anchor.collapsibleGroupTitle ?: return
    if (tabIndex < 0 || tabIndex >= tabs.tabCount) return
    val root = tabs.getComponentAt(tabIndex) as? Container ?: return
    val label = findTitledSeparator(root, groupTitle)?.label ?: return
    val marked = label.getClientProperty(DOT_MARKER) == true
    if (pending && !marked) {
        label.putClientProperty(DOT_ORIGINAL_BORDER, label.border)
        label.putClientProperty(DOT_MARKER, true)
        label.border = CompoundBorder(label.border, TitleDotBorder(accent))
        label.accessibleContext.accessibleDescription = "Contains new settings"
    } else if (!pending && marked) {
        label.border = label.getClientProperty(DOT_ORIGINAL_BORDER) as? Border
        label.putClientProperty(DOT_MARKER, null)
        label.putClientProperty(DOT_ORIGINAL_BORDER, null)
        label.accessibleContext.accessibleDescription = null
    }
}

/** Trailing accent dot at [BADGE_DOT_SIZE], centered on the component's text height. */
private class TitleDotBorder(
    private val color: Color,
) : Border {
    override fun paintBorder(
        c: Component,
        g: Graphics,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = color
            val size = JBUI.scale(BADGE_DOT_SIZE)
            g2.fillOval(x + width - size, y + (height - size) / 2, size, size)
        } finally {
            g2.dispose()
        }
    }

    override fun getBorderInsets(c: Component): Insets = JBUI.insetsRight(BADGE_GAP + BADGE_DOT_SIZE)

    override fun isBorderOpaque(): Boolean = false
}

private const val GROUP_DOT_SCAN_CAP = 800

private fun findTitledSeparator(
    root: Container,
    title: String,
): TitledSeparator? {
    val queue = ArrayDeque<Component>()
    queue.add(root)
    var visited = 0
    while (queue.isNotEmpty() && visited < GROUP_DOT_SCAN_CAP) {
        val current = queue.removeFirst()
        visited++
        if (current is TitledSeparator && current.text == title) return current
        if (current is Container) queue.addAll(current.components)
    }
    return null
}

internal fun badgeTabComponent(
    defaultComponent: Component?,
    title: String,
    accent: Color,
): JComponent {
    val panel = JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(BADGE_GAP), 0))
    panel.isOpaque = false
    // Reuse the platform's own tab label when it exists — it carries the
    // selected/unselected foreground styling a hand-made label would lose.
    panel.add(defaultComponent ?: JBLabel(title).apply { isOpaque = false })
    panel.add(BadgeDot(accent))
    panel.accessibleContext.accessibleName = "$title, contains new settings"
    return panel
}

private const val BADGE_GAP = 4
private const val BADGE_DOT_SIZE = 6

private class BadgeDot(
    private val color: Color,
) : JComponent() {
    init {
        val size = JBUI.size(BADGE_DOT_SIZE, BADGE_DOT_SIZE)
        preferredSize = size
        minimumSize = size
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = color
            g2.fillOval(
                0,
                (height - JBUI.scale(BADGE_DOT_SIZE)) / 2,
                JBUI.scale(BADGE_DOT_SIZE),
                JBUI.scale(BADGE_DOT_SIZE),
            )
        } finally {
            g2.dispose()
        }
    }
}
