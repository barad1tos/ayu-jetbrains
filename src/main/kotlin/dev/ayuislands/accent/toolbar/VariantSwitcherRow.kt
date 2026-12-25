package dev.ayuislands.accent.toolbar

import com.intellij.util.ui.JBUI
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.toolbar.popup.Density
import dev.ayuislands.accent.toolbar.popup.IslandsUiPill
import dev.ayuislands.accent.toolbar.popup.SegmentedControl
import java.awt.BorderLayout
import javax.swing.JPanel

/**
 * Variant row inside the quick-switcher popup: a 3-cell [SegmentedControl]
 * (Mirage / Dark / Light) on the left, plus an [IslandsUiPill] toggle on the
 * right.
 *
 * Studio submits the exact name and paints the IDE's actual selection while Apply settles.
 *
 * Pattern A — segmented/pill mouse callbacks run on EDT by Swing contract.
 */
internal class VariantSwitcherRow(
    initialVariant: AyuVariant,
    accentSupplier: () -> String,
    private val submitTheme: (String, String) -> Unit,
) {
    private var currentVariant: AyuVariant = initialVariant
    private val openedTheme = AyuLaf.currentThemeName()
    private var islandsUi = openedTheme.contains(ISLANDS_UI_SUFFIX)
    private val segmented = SegmentedControl(initialVariant) { select(it, islandsUi) }
    private val pill =
        IslandsUiPill(
            initialSelected = islandsUi,
            accentSupplier = accentSupplier,
            onToggle = { select(currentVariant, it) },
        )
    val component: JPanel =
        JPanel(BorderLayout(JBUI.scale(Density.CARD_CONTENT_PAD), 0)).apply {
            isOpaque = false
            add(segmented, BorderLayout.WEST)
            add(pill, BorderLayout.EAST)
        }

    fun setStudioCommandsEnabled(enabled: Boolean) {
        showActualTheme()
        segmented.components.forEach { it.isEnabled = enabled }
        pill.isEnabled = enabled
    }

    private fun select(
        variant: AyuVariant,
        useIslandsUi: Boolean,
    ) {
        showActualTheme()
        submitTheme(openedTheme, VariantThemeNameResolver.resolveThemeName(variant, useIslandsUi))
    }

    private fun showActualTheme() {
        val name = AyuLaf.currentThemeName()
        val activeVariant = AyuVariant.fromThemeName(name)
        currentVariant = activeVariant ?: currentVariant
        islandsUi = name.contains(ISLANDS_UI_SUFFIX)
        segmented.setSelectedVariant(activeVariant)
        pill.setSelectedExternally(islandsUi)
    }

    private companion object {
        const val ISLANDS_UI_SUFFIX = "(Islands UI)"
    }
}
