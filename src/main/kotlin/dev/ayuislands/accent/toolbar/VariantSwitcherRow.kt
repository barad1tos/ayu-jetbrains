package dev.ayuislands.accent.toolbar

import com.intellij.openapi.diagnostic.logger
import com.intellij.util.ui.JBUI
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentApplicator
import dev.ayuislands.accent.AccentDefaults
import dev.ayuislands.accent.AccentResolver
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
 * The legacy popup switches directly through [AyuLaf]. Studio submits the
 * exact name and paints the IDE's actual selection while Apply settles.
 *
 * Pattern A — segmented/pill mouse callbacks run on EDT by Swing contract.
 */
internal class VariantSwitcherRow(
    initialVariant: AyuVariant,
    accentSupplier: (() -> String)? = null,
    private val submitTheme: ((String, String) -> Unit)? = null,
) {
    private var currentVariant: AyuVariant = initialVariant
    private val openedTheme = AyuLaf.currentThemeName()
    private var islandsUi = openedTheme.contains(ISLANDS_UI_SUFFIX)
    private val segmented = SegmentedControl(initialVariant) { select(it, islandsUi) }
    private val pill =
        IslandsUiPill(
            initialSelected = islandsUi,
            accentSupplier = accentSupplier ?: ::resolveCurrentAccent,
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
        if (submitTheme != null) {
            showActualTheme()
            submitTheme(openedTheme, VariantThemeNameResolver.resolveThemeName(variant, useIslandsUi))
            return
        }
        currentVariant = variant
        islandsUi = useIslandsUi
        applyVariantAndChrome(variant, useIslandsUi)
    }

    private fun showActualTheme() {
        val name = AyuLaf.currentThemeName()
        val activeVariant = AyuVariant.fromThemeName(name)
        currentVariant = activeVariant ?: currentVariant
        islandsUi = name.contains(ISLANDS_UI_SUFFIX)
        segmented.setSelectedVariant(activeVariant)
        pill.setSelectedExternally(islandsUi)
    }

    private fun resolveCurrentAccent(): String {
        val variant = AyuVariant.detect() ?: currentVariant
        val project = AccentApplicator.resolveFocusedProject()
        return try {
            AccentResolver.resolve(project, variant)
        } catch (exception: RuntimeException) {
            LOG.warn("Variant row accent resolve failed", exception)
            AccentDefaults.MIRAGE_HEX
        }
    }

    private fun applyVariantAndChrome(
        variant: AyuVariant,
        islandsUi: Boolean,
    ) {
        // Pattern B — every API call in this body can throw RuntimeException:
        //   - `VariantThemeNameResolver.resolveThemeName` raises
        //     [IllegalStateException] when the [AyuVariant.themeNames] set drifts
        //     (enum-rename regression).
        //   - `LafManager.setCurrentLookAndFeel` / `updateUI` can throw on a
        //     plugin install/uninstall race or a malformed `UIThemeLookAndFeelInfo`.
        // Without this wrapper, a transient throw lands as SEVERE in idea.log and
        // tears down the popup mouse-handler chain. The user-visible failure mode
        // is "popup goes blank after one click". Swallow and WARN so the next
        // attempt succeeds.
        try {
            val themeName = VariantThemeNameResolver.resolveThemeName(variant, islandsUi)
            // `findLaf(String)` on IDEA 2026.1 expects the platform theme *id* (e.g.
            // `com.ayuislands.theme.mirage`), not the user-visible *name* ("Ayu Mirage").
            // Match by name across the installed-themes sequence so this stays decoupled
            // from plugin.xml `themeProvider` ids — if those ids ever change, this still
            // resolves as long as the display names in `themes/*.theme.json` match.
            // Second arg is `lockEditorScheme = false` so the same-named editor
            // scheme follows the theme switch instead of locking on the old.
            if (!AyuLaf.switchToThemeByName(
                    themeName,
                    shouldLockEditorScheme = false,
                    shouldApplyLater = false,
                )
            ) {
                LOG.warn("Theme not found for variant=$variant islandsUi=$islandsUi name='$themeName'")
            }
        } catch (exception: RuntimeException) {
            LOG.warn(
                "Variant/Islands apply failed (variant=$variant islandsUi=$islandsUi)",
                exception,
            )
        }
    }

    private companion object {
        const val ISLANDS_UI_SUFFIX = "(Islands UI)"
        val LOG = logger<VariantSwitcherRow>()
    }
}
