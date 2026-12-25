package dev.ayuislands.accent.toolbar

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.BottomGap
import com.intellij.ui.dsl.builder.TopGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentDefaults
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolutionChain
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.actions.QuickSwitcherAccentAccess
import dev.ayuislands.accent.toolbar.popup.AccentStripe
import dev.ayuislands.accent.toolbar.popup.BlockSeparator
import dev.ayuislands.accent.toolbar.popup.Density
import dev.ayuislands.accent.toolbar.popup.SectionCard
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * Builds the left-click popup for the Ayu Quick-Switcher chip. The container
 * is a vertical stack of custom [SectionCard] primitives — Variant, Accent,
 * Toggles, and Quick Actions — prefaced by a 2-px [AccentStripe] on the top
 * edge that paints the current resolved accent.
 *
 * Free mode keeps Follow System Accent and Copy Hex visible, and replaces the
 * premium controls with one explanatory card. A pending check offers a retry instead.
 * Open popups are closed when
 * entitlement changes, so they rebuild from current state.
 *
 * Popup is built with the exact six-flag combination locked by
 * `QuickSwitcherPopupTest`. The opened popup notifies the chip via a per-popup
 * [JBPopupListener] so the chip can paint its popup-attached focused ring; the
 * listener auto-disposes with the popup (Pattern E — never attached to the
 * chip's own lifetime).
 *
 * The host qualifies the opening appearance before creating its Studio session.
 */
internal object QuickSwitcherPopup {
    private val LOG = logger<QuickSwitcherPopup>()
    private val openPopups = mutableSetOf<JBPopup>()

    fun closeOpenPopups() {
        ApplicationManager.getApplication().assertIsDispatchThread()
        val popups = openPopups.toList()
        openPopups.clear()
        popups.forEach(JBPopup::cancel)
    }

    fun showStudio(
        anchor: JComponent,
        context: AccentContext,
        profiles: QuickSwitcherProfilesSection,
        entitlement: LicenseEntitlement,
    ) {
        val chip = anchor as? QuickSwitcherChipComponent
        val licensed = entitlement == LicenseEntitlement.LICENSED
        val controls = buildAccentControls(anchor, context, profiles, licensed)
        val variantCard = controls.variant?.let { SectionCard("Variant").apply { setContent(it.component) } }
        val accentCard =
            SectionCard("Accent").apply {
                setContent(controls.colors)
            }
        val togglesCard = SectionCard("Toggles").apply { setContent(controls.toggles) }
        val actionsCard =
            SectionCard("Actions").takeIf { controls.actions.componentCount > 0 }?.apply {
                setContent(controls.actions)
            }
        val premiumCard =
            when (entitlement) {
                LicenseEntitlement.LICENSED -> null
                LicenseEntitlement.UNLICENSED -> SectionCard("Premium").apply { setContent(buildPremiumContent()) }
                LicenseEntitlement.UNKNOWN ->
                    SectionCard("Premium").apply {
                        setContent(panel { row { label("Access check unavailable. Reopen to retry.") } })
                    }
            }

        val sections =
            listOfNotNull(
                controls.stripe,
                profiles.card,
                variantCard,
                accentCard,
                BlockSeparator(),
                togglesCard,
                actionsCard,
            ) + premiumCard?.let { listOf(BlockSeparator(), it) }.orEmpty()

        val content =
            panel {
                for (section in sections) {
                    row { cell(section).align(AlignX.FILL) }
                        .topGap(TopGap.NONE)
                        .bottomGap(BottomGap.NONE)
                }
            }.apply {
                border = JBUI.Borders.empty(JBUI.scale(Density.POPUP_PAD))
            }

        val popup: JBPopup =
            JBPopupFactory
                .getInstance()
                .createComponentPopupBuilder(content, content)
                .setRequestFocus(true)
                .setCancelOnClickOutside(true)
                .setCancelOnWindowDeactivation(false)
                .setMovable(false)
                .setResizable(false)
                .setCancelKeyEnabled(true)
                .createPopup()

        openPopups.add(popup)
        popup.addListener(
            object : JBPopupListener {
                override fun beforeShown(event: LightweightWindowEvent) {
                    if (chip != null) {
                        SwingUtilities.invokeLater { chip.setPopupAttached(true) }
                    }
                }

                override fun onClosed(event: LightweightWindowEvent) {
                    openPopups.remove(popup)
                    profiles.close()
                    if (chip != null) {
                        SwingUtilities.invokeLater { chip.setPopupAttached(false) }
                    }
                }
            },
        )

        popup.showUnderneathOf(anchor)
    }

    private fun buildAccentControls(
        anchor: JComponent,
        context: AccentContext,
        profiles: QuickSwitcherProfilesSection,
        isLicensed: Boolean,
    ): AccentControls {
        val initialAccent = confirmedAccent(profiles, context)
        var confirmedColor = AccentHex.of(initialAccent?.winner?.hex)
        var displayedAccent = confirmedColor?.value ?: DEFAULT_ACCENT_FALLBACK
        val accentGrid = QuickSwitcherAccentGrid(confirmedColor?.value) { profiles.chooseAccent(context, it) }
        val diagnosticsPanel = QuickSwitcherAccentDiagnosticsPanel(initialAccent)
        val toggles = QuickSwitcherRelatedTogglesSection(context, isLicensed, profiles) { displayedAccent }
        val currentContext = { context.takeIf(profiles::canReadAccent) }
        val quickActions =
            QuickSwitcherQuickActionsRow(
                anchor = anchor,
                context = context,
                showPremiumActions = isLicensed,
                submitPin = { confirmedColor?.let { profiles.toggleProjectPin(context) } },
                capturedAccent =
                    QuickSwitcherAccentAccess(
                        currentContext = currentContext,
                        read = { currentContext()?.let { AccentHex.of(confirmedAccent(profiles, it)?.winner?.hex) } },
                        write = { profiles.chooseAccent(context, it) },
                    ),
            )
        quickActions.showProjectPin(initialAccent)
        val stripe = AccentStripe { displayedAccent }
        val variant = buildVariantRow(context, profiles) { displayedAccent }
        profiles.bindAccentControls(
            updateEnabled = { enabled ->
                variant?.setStudioCommandsEnabled(enabled)
                accentGrid.setCommandsEnabled(enabled)
                quickActions.setCommandsEnabled(enabled, confirmedColor != null, profiles.canPinAccent)
                toggles.setCommandsEnabled(enabled)
            },
            refresh = {
                val next = confirmedAccent(profiles, context)
                val color = AccentHex.of(next?.winner?.hex)
                confirmedColor = color
                diagnosticsPanel.updateFromChain(next)
                quickActions.showProjectPin(next)
                if (color != null) {
                    displayedAccent = color.value
                    accentGrid.showResolvedAccent(displayedAccent)
                    stripe.repaint()
                }
                toggles.refresh()
            },
        )
        toggles.refresh()
        val colors = buildAccentContent(accentGrid.component, diagnosticsPanel)
        return AccentControls(stripe, colors, quickActions.component, toggles.component, variant)
    }

    private fun buildVariantRow(
        context: AccentContext,
        profiles: QuickSwitcherProfilesSection,
        readAccent: () -> String,
    ): VariantSwitcherRow? =
        when (context) {
            is AccentContext.Ayu ->
                VariantSwitcherRow(
                    context.ayuVariant,
                    accentSupplier = readAccent,
                    submitTheme = profiles::chooseTheme,
                )
            AccentContext.External -> null
        }

    private class AccentControls(
        val stripe: AccentStripe,
        val colors: JComponent,
        val actions: JComponent,
        val toggles: JComponent,
        val variant: VariantSwitcherRow?,
    )

    private fun confirmedAccent(
        profiles: QuickSwitcherProfilesSection,
        context: AccentContext,
    ): AccentResolutionChain? =
        try {
            profiles.confirmedAccent(context)?.takeIf { AccentHex.of(it.winner.hex) != null }
        } catch (failure: RuntimeException) {
            failure.rethrowIfCancelled()
            LOG.warn("Could not confirm Quick Switcher accent", failure)
            null
        }

    private fun buildAccentContent(
        accentGrid: JComponent,
        diagnosticsPanel: JComponent,
    ): JPanel =
        JPanel(BorderLayout(0, JBUI.scale(Density.CARD_GAP))).apply {
            isOpaque = false
            add(accentGrid, BorderLayout.NORTH)
            add(diagnosticsPanel, BorderLayout.CENTER)
        }

    private fun buildPremiumContent(): JComponent =
        panel {
            row {
                label(
                    "Chrome tinting, Glow, Accent rotation, Pin, Random, " +
                        "Lighter, and Darker are available with Premium.",
                )
            }
            row {
                link("Learn about Premium") {
                    LicenseChecker.requestLicense("Learn about Quick Switcher premium controls")
                }
            }
        }

    private const val DEFAULT_ACCENT_FALLBACK: String = AccentDefaults.MIRAGE_HEX
}
