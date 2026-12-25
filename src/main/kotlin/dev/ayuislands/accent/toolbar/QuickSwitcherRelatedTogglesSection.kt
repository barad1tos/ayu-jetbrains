package dev.ayuislands.accent.toolbar

import com.intellij.icons.AllIcons
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.toolbar.popup.Density
import dev.ayuislands.accent.toolbar.popup.ToggleSwitch
import dev.ayuislands.accent.toolbar.popup.ToggleTile
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioQuickToggle
import java.awt.BorderLayout
import java.awt.GridLayout
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * Grid of [ToggleTile] composites (icon + label + [ToggleSwitch]). Premium
 * mode uses the full 2-column × 2-row layout; free mode keeps Follow System
 * Accent as a single tile.
 *
 * Studio tiles submit through the same acceptance coordinator as Settings.
 *
 * "Chrome tinting" is intentionally a master toggle here: Settings remains the
 * granular 5-surface editor, while the compact popup answers the user's
 * expectation that the named feature turns on or off as one unit.
 *
 * Pattern A — mouse events already run on EDT.
 */
internal class QuickSwitcherRelatedTogglesSection(
    private val context: AccentContext,
    private val showPremiumToggles: Boolean,
    private val profiles: QuickSwitcherProfilesSection,
    acceptedAccent: () -> String,
) {
    val component: JComponent
    private val tiles = mutableMapOf<StudioQuickToggle, ToggleTile>()
    private val status = JLabel(" ")

    init {
        val followTile =
            buildTile(
                AllIcons.General.Settings,
                "Follow system accent",
                StudioQuickToggle.FOLLOW_SYSTEM,
                acceptedAccent,
            )

        val rows = if (showPremiumToggles) PREMIUM_GRID_ROWS else FREE_GRID_ROWS
        val columns = if (showPremiumToggles) PREMIUM_GRID_COLUMNS else FREE_GRID_COLUMNS
        val grid =
            JPanel(
                GridLayout(
                    rows,
                    columns,
                    JBUI.scale(Density.TILE_GAP),
                    JBUI.scale(Density.TILE_GAP),
                ),
            ).apply {
                isOpaque = false
                if (showPremiumToggles) {
                    add(
                        buildTile(
                            AllIcons.General.Layout,
                            "Chrome tinting",
                            StudioQuickToggle.CHROME,
                            acceptedAccent,
                        ),
                    )
                    add(buildTile(AllIcons.General.Note, "Glow", StudioQuickToggle.GLOW, acceptedAccent))
                    add(
                        buildTile(
                            AllIcons.Actions.Refresh,
                            "Accent rotation",
                            StudioQuickToggle.ROTATION,
                            acceptedAccent,
                        ),
                    )
                }
                add(followTile)
            }
        component =
            JPanel(BorderLayout(0, JBUI.scale(Density.TILE_GAP))).apply {
                isOpaque = false
                add(grid, BorderLayout.CENTER)
                add(status, BorderLayout.SOUTH)
            }
    }

    fun setCommandsEnabled(enabled: Boolean) {
        for (tile in tiles.values) {
            tile.isEnabled = enabled
            tile.toggleSwitch.isEnabled = enabled
        }
    }

    fun refresh() {
        tiles.values.forEach { it.toggleSwitch.refreshSelection() }
        val policy = profiles.systemAccentPolicy.quickSwitcherDescription()
        val paused = profiles.rotationPausedBySystemAccent
        status.text =
            when {
                paused && policy != null -> "$policy · Rotation paused"
                paused -> "Rotation paused · using system accent"
                else -> policy ?: " "
            }
    }

    private fun buildTile(
        icon: Icon,
        label: String,
        toggle: StudioQuickToggle,
        accentSupplier: () -> String,
    ): ToggleTile {
        val switch =
            ToggleSwitch(
                selectedSupplier = { profiles.toggleSelected(toggle) },
                accentSupplier = accentSupplier,
                listener = { newValue ->
                    if (toggle == StudioQuickToggle.FOLLOW_SYSTEM || LicenseChecker.canEditPremiumSettings()) {
                        profiles.setToggle(context, toggle, newValue)
                    }
                },
            )
        return ToggleTile(icon, label, switch).also { tiles[toggle] = it }
    }

    private companion object {
        const val PREMIUM_GRID_ROWS = 2
        const val PREMIUM_GRID_COLUMNS = 2
        const val FREE_GRID_ROWS = 1
        const val FREE_GRID_COLUMNS = 1
    }
}

private fun SystemAccentPolicy.quickSwitcherDescription(): String? =
    when (this) {
        SystemAccentPolicy.BY_PROFILE -> null
        SystemAccentPolicy.FORCE_ON -> "System accent on for all profiles"
        SystemAccentPolicy.FORCE_OFF -> "System accent off for all profiles"
    }
