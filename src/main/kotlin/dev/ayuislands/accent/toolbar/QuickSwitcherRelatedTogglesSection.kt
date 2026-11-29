package dev.ayuislands.accent.toolbar

import com.intellij.icons.AllIcons
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentDefaults
import dev.ayuislands.accent.AccentPreference
import dev.ayuislands.accent.AccentPreferenceChange
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.popup.Density
import dev.ayuislands.accent.toolbar.popup.ToggleSwitch
import dev.ayuislands.accent.toolbar.popup.ToggleTile
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.rotation.AccentRotationService
import dev.ayuislands.settings.AyuIslandsSettings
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
    private val context: AccentContext? = AccentContext.detectQuickSwitcher(),
    private val showPremiumToggles: Boolean = true,
    private val profiles: QuickSwitcherProfilesSection? = null,
    acceptedAccent: (() -> String)? = null,
) {
    val component: JComponent
    private val tiles = mutableMapOf<StudioQuickToggle, ToggleTile>()
    private val status = profiles?.let { JLabel(" ") }

    init {
        val accentSupplier: () -> String =
            acceptedAccent ?: {
                val activeContext = context ?: AccentContext.detectQuickSwitcher()
                try {
                    if (activeContext == null) {
                        AccentDefaults.MIRAGE_HEX
                    } else {
                        AccentResolver.resolve(AccentApplicator.resolveFocusedProject(), activeContext)
                    }
                } catch (exception: RuntimeException) {
                    LOG.warn("Toggles section accent resolve failed", exception)
                    AccentDefaults.MIRAGE_HEX
                }
            }

        val followTile =
            buildTile(
                AllIcons.General.Settings,
                "Follow system accent",
                StudioQuickToggle.FOLLOW_SYSTEM,
                accentSupplier,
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
                            accentSupplier,
                        ),
                    )
                    add(buildTile(AllIcons.General.Note, "Glow", StudioQuickToggle.GLOW, accentSupplier))
                    add(
                        buildTile(
                            AllIcons.Actions.Refresh,
                            "Accent rotation",
                            StudioQuickToggle.ROTATION,
                            accentSupplier,
                        ),
                    )
                }
                add(followTile)
            }
        component =
            if (status == null) {
                grid
            } else {
                JPanel(BorderLayout(0, JBUI.scale(Density.TILE_GAP))).apply {
                    isOpaque = false
                    add(grid, BorderLayout.CENTER)
                    add(status, BorderLayout.SOUTH)
                }
            }
    }

    fun setCommandsEnabled(enabled: Boolean) {
        for (tile in tiles.values) {
            tile.isEnabled = enabled
            tile.toggleSwitch.isEnabled = enabled
        }
    }

    fun refresh() {
        val studio = profiles ?: return
        tiles.values.forEach { it.toggleSwitch.refreshSelection() }
        val policy = studio.systemAccentPolicy.quickSwitcherDescription()
        val paused = studio.rotationPausedBySystemAccent
        status?.text =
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
                selectedSupplier = { profiles?.toggleSelected(toggle) ?: toggle.isSelected() },
                accentSupplier = accentSupplier,
                listener = { newValue ->
                    if (toggle == StudioQuickToggle.FOLLOW_SYSTEM || LicenseChecker.isLicensedOrGrace()) {
                        if (profiles == null) {
                            toggle.setLegacySelection(newValue, context)
                        } else if (context != null) {
                            profiles.setToggle(context, toggle, newValue)
                        }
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
        val LOG = logger<QuickSwitcherRelatedTogglesSection>()
    }
}

private fun SystemAccentPolicy.quickSwitcherDescription(): String? =
    when (this) {
        SystemAccentPolicy.BY_PROFILE -> null
        SystemAccentPolicy.FORCE_ON -> "System accent on for all profiles"
        SystemAccentPolicy.FORCE_OFF -> "System accent off for all profiles"
    }

private fun StudioQuickToggle.isSelected(): Boolean {
    val state = AyuIslandsSettings.getInstance().state
    return when (this) {
        StudioQuickToggle.CHROME ->
            state.chromeTintingEnabled && state.hasChromeTintingSurfaceEnabled()
        StudioQuickToggle.GLOW -> state.glowEnabled
        StudioQuickToggle.ROTATION -> state.accentRotationEnabled
        StudioQuickToggle.FOLLOW_SYSTEM -> state.followSystemAccent
    }
}

private fun StudioQuickToggle.setLegacySelection(
    selected: Boolean,
    context: AccentContext?,
) {
    val state = AyuIslandsSettings.getInstance().state
    when (this) {
        StudioQuickToggle.CHROME -> {
            applyAccentPreference(AccentPreference.CHROME_TINTING, selected, context)
        }
        StudioQuickToggle.GLOW -> {
            state.glowEnabled = selected
            syncGlowOverlays(selected)
        }
        StudioQuickToggle.ROTATION -> {
            state.accentRotationEnabled = selected
            val service = AccentRotationService.getInstance()
            if (selected) {
                if (!state.followSystemAccent) {
                    service.startRotation()
                }
            } else {
                service.stopRotation()
            }
        }
        StudioQuickToggle.FOLLOW_SYSTEM -> {
            applyAccentPreference(AccentPreference.FOLLOW_SYSTEM, selected, context)
        }
    }
}

private fun applyAccentPreference(
    preference: AccentPreference,
    selected: Boolean,
    context: AccentContext?,
) {
    try {
        AccentPreferenceChange.apply(preference, selected, context)
    } catch (exception: RuntimeException) {
        exception.rethrowIfCancelled()
        logger<QuickSwitcherRelatedTogglesSection>().warn(
            "Quick switcher toggle failed to reapply focused accent",
            exception,
        )
    }
}

private fun syncGlowOverlays(glowEnabled: Boolean) {
    try {
        GlowOverlayManager.syncGlowForAllProjects()
    } catch (exception: RuntimeException) {
        logger<QuickSwitcherRelatedTogglesSection>().warn(
            "Quick switcher toggle failed to sync glow overlays (enabled=$glowEnabled)",
            exception,
        )
    }
}
