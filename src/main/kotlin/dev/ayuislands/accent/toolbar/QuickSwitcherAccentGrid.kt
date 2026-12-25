package dev.ayuislands.accent.toolbar

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.ColorPicker
import com.intellij.ui.ColorUtil
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.popup.Density
import dev.ayuislands.accent.toolbar.popup.PopupSwatch
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import java.awt.GridLayout
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * Accent grid inside the quick-switcher popup: a 2-row × 6-column grid of
 * 36×24 [PopupSwatch] cells, plus a custom color link underneath
 * driven by the bundled `pipette.svg` icon.
 *
 * A Studio popup submits both preset and custom selections to its session.
 * Its selected swatch is refreshed from the confirmed resolved accent.
 */
internal class QuickSwitcherAccentGrid(
    initialAccent: String?,
    private val submitAccent: (AccentHex) -> Unit,
) {
    private var displayedAccent = initialAccent
    private val swatches: List<PopupSwatch>
    private val customLink = ActionLink("Custom…") { openCustomColorPicker() }
    val component: JComponent

    init {
        swatches =
            AYU_ACCENT_PRESETS.map { preset ->
                // Pattern K — `preset.hex` is a compile-time literal from
                // `AYU_ACCENT_PRESETS`; `unsafeOf` is the documented escape
                // hatch for known-good values.
                PopupSwatch(
                    hex = AccentHex.unsafeOf(preset.hex),
                    isSelected = preset.hex.equals(displayedAccent, ignoreCase = true),
                    onClick = submitAccent,
                )
            }
        val grid =
            JPanel(
                GridLayout(
                    GRID_ROWS,
                    GRID_COLS,
                    JBUI.scale(Density.SWATCH_GAP),
                    JBUI.scale(Density.SWATCH_GAP),
                ),
            ).apply {
                isOpaque = false
                swatches.forEach { add(it) }
            }
        val pipetteIcon = IconLoader.getIcon(PIPETTE_ICON_PATH, QuickSwitcherAccentGrid::class.java)
        val customRow =
            JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(CUSTOM_ROW_GAP), 0)).apply {
                isOpaque = false
                add(iconLink(customLink, pipetteIcon))
            }
        component =
            JPanel(BorderLayout(0, JBUI.scale(CUSTOM_ROW_TOP_PAD))).apply {
                isOpaque = false
                add(grid, BorderLayout.NORTH)
                add(customRow, BorderLayout.SOUTH)
            }
    }

    fun showResolvedAccent(hex: String) {
        displayedAccent = hex
        swatches.forEach { swatch -> swatch.setSelected(swatch.hex.value.equals(hex, ignoreCase = true)) }
    }

    fun setCommandsEnabled(enabled: Boolean) {
        swatches.forEach { it.isEnabled = enabled }
        customLink.isEnabled = enabled
    }

    private fun iconLink(
        link: ActionLink,
        icon: Icon,
    ): JComponent {
        // `ActionLink` is the Kotlin UI DSL `link(...)` factory's underlying type;
        // we compose it next to a leading icon label to honour spec §3.4.
        val wrapper =
            JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(ICON_LINK_GAP), 0)).apply {
                isOpaque = false
                add(JLabel(icon))
                add(link)
            }
        return wrapper
    }

    private fun openCustomColorPicker() {
        // Seed the dialog with the currently-resolved accent so the user lands
        // on their existing colour, not white. Parent is the popup's own
        // component so the dialog is modal to the popup chain.
        val seedHex = displayedAccent
        val seedColor =
            try {
                seedHex?.let { ColorUtil.fromHex(it) }
            } catch (exception: IllegalArgumentException) {
                // Resolver should never produce an invalid hex, but the API
                // throws on malformed input — fall through to a `null` seed
                // (ColorPicker accepts null → defaults to white) so the dialog
                // still opens instead of crashing the popup.
                LOG.warn("Custom picker seed hex '$seedHex' rejected by ColorUtil", exception)
                null
            }
        val parent = component.topLevelAncestor ?: component
        // `enableOpacity=false` is deliberate and differs from the other 3
        // ColorPicker callers in this codebase (AccentColorPanel,
        // EditAccentColorDialog, AccentSwatchPickerRow). [AccentHex] is locked
        // to `#RRGGBB` (opaque only); allowing the opacity slider would let
        // the user pick a translucent colour that this code would silently
        // truncate via [colorToHex]. Disabling the slider prevents the picker
        // from offering an unreachable affordance. The legacy callers should
        // align eventually — out of scope for this hotfix.
        val chosen: Color? =
            try {
                ColorPicker.showDialog(
                    parent,
                    "Choose Accent Color",
                    seedColor,
                    false,
                    emptyList(),
                    false,
                )
            } catch (exception: RuntimeException) {
                // Broader `RuntimeException` net matches the sibling click
                // handlers in this file (Pattern B). Platform raises
                // `ProcessCanceledException` (a RuntimeException subclass) on
                // dialog dismissal mid-build; any other RuntimeException from
                // the picker would also surface as a popup crash without this
                // catch. Real bugs surface via WARN in `idea.log`, not via the
                // popup going inert.
                exception.rethrowIfCancelled()
                LOG.warn("ColorPicker.showDialog failed for custom accent", exception)
                null
            }
        if (chosen == null) return
        // `chosen` is a runtime-sourced colour from the dialog; honour
        // [AccentHex.of]'s "use `of` for any runtime-sourced value" contract.
        // `colorToHex` always produces a syntactically-valid `#RRGGBB`, so
        // `of` should never return null in practice — the elvis branch logs
        // and bails if a future format regression breaks that invariant.
        val pickedHex =
            AccentHex.of(colorToHex(chosen)) ?: run {
                LOG.warn("colorToHex produced unparseable hex for picked Color=$chosen")
                return
            }
        submitAccent(pickedHex)
    }

    private fun colorToHex(color: Color): String = "#%02X%02X%02X".format(color.red, color.green, color.blue)

    private companion object {
        const val GRID_ROWS = 2
        const val GRID_COLS = 6
        const val CUSTOM_ROW_GAP = 12
        const val CUSTOM_ROW_TOP_PAD = 4
        const val ICON_LINK_GAP = 4
        const val PIPETTE_ICON_PATH = "/icons/pipette.svg"
        val LOG = logger<QuickSwitcherAccentGrid>()
    }
}
