@file:Suppress("DialogTitleCapitalization", "TooManyFunctions")

package dev.ayuislands.onboarding

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontInstallConsent
import dev.ayuislands.font.FontPreset
import dev.ayuislands.glow.GlowPreset
import dev.ayuislands.licensing.LicenseChecker
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.Box
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.event.AncestorEvent
import javax.swing.event.AncestorListener

/**
 * First-visit preset and font choices under the shared welcome header.
 *
 * Constructor is intentionally lightweight — content loads via an
 * AncestorListener attach hook that fires when the panel joins a showing
 * hierarchy, with an invokeLater to unwind any nested EDT pump from
 * [FileEditorManager.openFile]'s internal `waitBlockingAndPumpEdt`.
 */
internal class PremiumOnboardingPanel(
    private val project: Project,
    private val virtualFile: VirtualFile,
    private val fontActions: OnboardingFontActions,
    private val appearance: OnboardingAppearance,
    private val licensed: () -> Boolean,
) : JPanel(BorderLayout()) {
    private var activeGlowColor: Color? = null
    private var activeGlowWidth: Int = 0
    private var activeGlowAlpha: Float = 0f

    private var fontRow: WelcomeGrid? = null
    private val installingFonts: MutableSet<FontPreset> = mutableSetOf()
    private var applyingPreset = false

    init {
        background = OnboardingColors.SURFACE
        addAncestorListener(
            object : AncestorListener {
                override fun ancestorAdded(event: AncestorEvent) {
                    SwingUtilities.invokeLater {
                        if (project.isDisposed) return@invokeLater
                        if (fontRow == null) loadContent() else refreshFontRow()
                        revalidate()
                        repaint()
                    }
                }

                override fun ancestorRemoved(event: AncestorEvent) = Unit

                override fun ancestorMoved(event: AncestorEvent) = Unit
            },
        )
    }

    override fun paintChildren(graphics: Graphics) {
        super.paintChildren(graphics)
        val glow = activeGlowColor ?: return
        val canvas = graphics.create() as Graphics2D
        try {
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            paintGlowBorder(canvas, glow)
        } finally {
            canvas.dispose()
        }
    }

    private fun paintGlowBorder(
        g2: Graphics2D,
        color: Color,
    ) {
        val inset = JBUI.scale(GLOW_INSET)
        val arc = JBUI.scale(GLOW_ARC).toDouble()
        val scaledWidth = JBUI.scale(activeGlowWidth)
        val maxAlpha = activeGlowAlpha

        for (layer in scaledWidth downTo 1) {
            val alpha = (maxAlpha * layer.toFloat() / scaledWidth).toInt().coerceIn(0, MAX_ALPHA)
            g2.color = ColorUtil.toAlpha(color, alpha)
            val offset = (scaledWidth - layer).toDouble()
            g2.draw(
                RoundRectangle2D.Double(
                    inset + offset,
                    inset + offset,
                    width - 2.0 * inset - 2 * offset,
                    height - 2.0 * inset - 2 * offset,
                    arc,
                    arc,
                ),
            )
        }
    }

    private fun setGlowPreview(preset: GlowPreset?) {
        if (preset == null) {
            activeGlowColor = null
            activeGlowWidth = 0
            activeGlowAlpha = 0f
        } else {
            val params = PRESET_GLOW_PARAMS[preset]
            activeGlowColor = PRESET_GLOW_COLORS[preset]
            activeGlowWidth = params?.first ?: GLOW_DEFAULT_WIDTH
            activeGlowAlpha = params?.second ?: GLOW_DEFAULT_ALPHA
        }
        repaint()
    }

    private fun loadContent() {
        val form = WelcomeForm(WelcomeHeader(AyuVariant.detect() ?: AyuVariant.MIRAGE))
        form.addRow(WelcomeGrid(PRESETS.map(::createCardPanel)))
        val fonts = WelcomeGrid(fontCards())
        fontRow = fonts
        form.addRow(fonts)
        add(
            form.build(
                footer =
                    listOf(
                        railAutoRotate(),
                        railPluginSync(),
                        railTabGlow(),
                        railWorkspace(),
                        railShareSetup(),
                        railFeedback(),
                    ),
                onKeepDefaults = ::closeWizard,
                onOpenSettings = ::openSettings,
            ),
            BorderLayout.CENTER,
        )
    }

    private fun railAutoRotate(): RailCardSpec =
        RailCardSpec(
            title = "Auto-Rotate",
            subtitle = "Accent schedule",
            tooltip = "Rotate accent colors on a schedule",
            hoverColor = ROTATE_TINT,
            cornerIcon = null,
            subtitleColor = TRIAL_CUE_COLOR,
            onClick = { openSettings() },
        )

    private fun railPluginSync(): RailCardSpec =
        RailCardSpec(
            title = "Plugin Sync",
            subtitle = "CodeGlance + IR",
            tooltip = "Propagate accent to CodeGlance Pro and Indent Rainbow",
            hoverColor = PLUGINS_TINT,
            cornerIcon = null,
            subtitleColor = TRIAL_CUE_COLOR,
            onClick = { openSettings() },
        )

    private fun railTabGlow(): RailCardSpec =
        RailCardSpec(
            title = "Tab Glow",
            subtitle = "Underline style",
            tooltip = "Classic UI tab underline thickness and color",
            hoverColor = GLOW_TINT,
            cornerIcon = null,
            subtitleColor = TRIAL_CUE_COLOR,
            onClick = { openSettings() },
        )

    private fun railWorkspace(): RailCardSpec =
        RailCardSpec(
            title = "Workspace",
            subtitle = "Panel widths",
            tooltip = "Auto-fit project, commit, git panel widths",
            hoverColor = WORKSPACE_TINT,
            cornerIcon = null,
            subtitleColor = TRIAL_CUE_COLOR,
            onClick = { openSettings() },
        )

    private fun railShareSetup(): RailCardSpec =
        RailCardSpec(
            title = "Share setup",
            subtitle = "Community",
            tooltip = "Post your Ayu setup in GitHub Discussions",
            hoverColor = COMMUNITY_COLOR,
            cornerIcon = AllIcons.Actions.Share,
            onClick = { BrowserUtil.browse(OnboardingUrls.DISCUSSIONS_SHOW_SETUP) },
        )

    private fun railFeedback(): RailCardSpec =
        RailCardSpec(
            title = "Feedback",
            subtitle = "Feature ideas",
            tooltip = "Request features in GitHub Discussions",
            hoverColor = COMMUNITY_COLOR,
            cornerIcon = AllIcons.General.BalloonInformation,
            onClick = { BrowserUtil.browse(OnboardingUrls.DISCUSSIONS_FEATURE_REQUESTS) },
        )

    private fun openSettings() {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, "Ayu Islands")
        closeWizard()
    }

    @Suppress("LongMethod")
    private fun createCardPanel(card: PresetCard): JPanel {
        val glowColor = PRESET_GLOW_COLORS[card.glowPreset] ?: OnboardingColors.ACCENT
        val outerPanel = this

        val cardPanel =
            object : JPanel() {
                private var hovered = false

                init {
                    configureCardPanel(this, OnboardingCardChrome.CARD_PADDING)
                    addMouseListener(
                        object : MouseAdapter() {
                            override fun mouseEntered(event: MouseEvent) {
                                hovered = true
                                outerPanel.setGlowPreview(card.glowPreset)
                                repaint()
                            }

                            override fun mouseExited(event: MouseEvent) {
                                hovered = false
                                outerPanel.setGlowPreview(null)
                                repaint()
                            }

                            override fun mouseClicked(event: MouseEvent) {
                                choosePreset(card)
                            }
                        },
                    )
                }

                override fun paintComponent(graphics: Graphics) {
                    paintChoiceCard(graphics as Graphics2D, hovered, glowColor)
                    super.paintComponent(graphics)
                }
            }

        attachCardLabels(
            card = cardPanel,
            content =
                CardLabelContent(
                    title = card.name,
                    subtitle = card.glowDescription,
                    footnote = card.fontName,
                ),
            style = PRESET_CARD_LABEL_STYLE,
            titleInset = choiceTitleInset,
        )

        return cardPanel
    }

    // -- Font row --

    private fun fontCards(): List<JPanel> = FONT_PRESETS.map { createFontCard(FontCatalog.requirePreset(it)) }

    private fun refreshFontRow() {
        fontRow?.replaceCells(fontCards())
    }

    @Suppress("LongMethod")
    private fun createFontCard(entry: FontCatalog.Entry): JPanel {
        val preset = entry.preset
        val installed = fontActions.isInstalled(preset)
        val installing = installingFonts.contains(preset)
        val tint = FONT_CARD_TINT

        val cardPanel =
            object : JPanel() {
                private var hovered = false

                init {
                    configureCardPanel(this, OnboardingCardChrome.CARD_PADDING)
                    if (installing) {
                        cursor = Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR)
                    }
                    toolTipText =
                        if (installed) {
                            "${entry.displayName} — installed. Click to apply."
                        } else {
                            "Download and install ${entry.displayName} (~${entry.approxSizeMb} MB)"
                        }
                    isEnabled = !installing

                    addMouseListener(
                        object : MouseAdapter() {
                            override fun mouseEntered(event: MouseEvent) {
                                hovered = true
                                repaint()
                            }

                            override fun mouseExited(event: MouseEvent) {
                                hovered = false
                                repaint()
                            }

                            override fun mouseClicked(event: MouseEvent) {
                                handleFontCardClick(preset)
                            }
                        },
                    )
                }

                override fun paintComponent(graphics: Graphics) {
                    val g2 = graphics as Graphics2D
                    g2.setRenderingHint(
                        RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON,
                    )
                    g2.paintCardChrome(width, height, hovered && !installing, tint)
                    super.paintComponent(graphics)
                }
            }

        val titleLabel = JBLabel(entry.displayName)
        val titleBaseFont =
            if (installed) {
                Font(entry.familyName, Font.PLAIN, JBUI.scale(FONT_TITLE_SIZE))
            } else {
                titleLabel.font.deriveFont(Font.BOLD, JBUI.scale(FONT_TITLE_SIZE).toFloat())
            }
        titleLabel.font = titleBaseFont
        titleLabel.foreground = if (installing) OnboardingColors.MUTED else OnboardingColors.TEXT
        titleLabel.alignmentX = LEFT_ALIGNMENT
        cardPanel.add(titleLabel)

        cardPanel.add(Box.createVerticalStrut(JBUI.scale(GAP_TINY)))

        val subtitleText: String
        val subtitleColor: Color
        when {
            installing -> {
                subtitleText = "Installing…"
                subtitleColor = OnboardingColors.MUTED
            }

            installed -> {
                subtitleText = "✓ Installed"
                subtitleColor = TRIAL_CUE_COLOR
            }

            else -> {
                subtitleText = "~${entry.approxSizeMb} MB"
                subtitleColor = OnboardingColors.MUTED
            }
        }
        val subtitleLabel = JBLabel(subtitleText)
        subtitleLabel.font = subtitleLabel.font.deriveFont(JBUI.scale(CARD_DESC_SIZE).toFloat())
        subtitleLabel.foreground = subtitleColor
        subtitleLabel.alignmentX = LEFT_ALIGNMENT
        cardPanel.add(subtitleLabel)

        cardPanel.add(Box.createVerticalGlue())
        return cardPanel
    }

    private fun handleFontCardClick(preset: FontPreset) {
        if (preset in installingFonts) return
        val entry = FontCatalog.requirePreset(preset)
        if (fontActions.isInstalled(preset)) {
            fontActions.select(preset)
            return
        }
        if (!licensed()) {
            LicenseChecker.requestLicense("Unlock font installation")
            return
        }
        val consent = FontInstallConsent.confirmInstall(entry, project) ?: return
        installingFonts.add(preset)
        refreshFontRow()
        try {
            fontActions.install(entry, consent) {
                installingFonts.remove(preset)
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) refreshFontRow()
                }
            }
        } catch (exception: IllegalArgumentException) {
            LOG.warn("Font install dispatch failed for ${preset.name}", exception)
            installingFonts.remove(preset)
            refreshFontRow()
        }
    }

    private fun choosePreset(card: PresetCard) {
        if (applyingPreset) return
        applyingPreset = true
        appearance.apply(card.glowPreset, card.fontPreset) { accepted ->
            applyingPreset = false
            if (accepted) closeWizard()
        }
    }

    private fun closeWizard() {
        if (project.isDisposed) return
        FileEditorManager.getInstance(project).closeFile(virtualFile)
    }

    private data class PresetCard(
        val name: String,
        val glowDescription: String,
        val fontName: String,
        val glowPreset: GlowPreset,
        val fontPreset: FontPreset,
    )

    companion object {
        private val LOG = logger<PremiumOnboardingPanel>()

        // Typography
        private const val CARD_NAME_SIZE = 14
        private const val CARD_DESC_SIZE = 11

        // Cards
        private const val FONT_TITLE_SIZE = 11
        private val FONT_CARD_TINT = JBColor(0x95E6CB, 0x95E6CB)
        private val FONT_PRESETS =
            listOf(FontPreset.WHISPER, FontPreset.AMBIENT, FontPreset.NEON, FontPreset.CYBERPUNK)

        private const val GAP_TINY = 8
        private const val GAP_MICRO = 2

        private val PRESET_CARD_LABEL_STYLE =
            CardLabelStyle(
                titleSizePx = CARD_NAME_SIZE,
                descSizePx = CARD_DESC_SIZE,
                descColor = OnboardingColors.MUTED,
                titleSubtitleGapPx = GAP_TINY,
                subtitleFootnoteGapPx = GAP_MICRO,
            )

        // Glow border
        private const val GLOW_INSET = 4
        private const val GLOW_ARC = 16
        private const val GLOW_DEFAULT_WIDTH = 6
        private const val GLOW_DEFAULT_ALPHA = 80f
        private const val MAX_ALPHA = 255

        // Per-preset glow params
        private val PRESET_GLOW_PARAMS =
            mapOf(
                GlowPreset.WHISPER to (4 to 50f),
                GlowPreset.AMBIENT to (7 to 70f),
                GlowPreset.NEON to (10 to 110f),
                GlowPreset.CYBERPUNK to (14 to 140f),
            )

        // Rail tints
        private val TRIAL_CUE_COLOR = JBColor(0xFFCC66, 0xFFCC66)
        private val ROTATE_TINT = JBColor(0xDFBFFF, 0xDFBFFF)
        private val PLUGINS_TINT = JBColor(0xD5FF80, 0xD5FF80)
        private val GLOW_TINT = JBColor(0x73D0FF, 0x73D0FF)
        private val WORKSPACE_TINT = JBColor(0x95E6CB, 0x95E6CB)
        private val COMMUNITY_COLOR = JBColor(0x36A3D9, 0x36A3D9)

        // Preset glow colors
        private val PRESET_GLOW_COLORS =
            mapOf(
                GlowPreset.WHISPER to JBColor(0xFFCC66, 0xFFCC66),
                GlowPreset.AMBIENT to JBColor(0x95E6CB, 0x95E6CB),
                GlowPreset.NEON to JBColor(0x36A3D9, 0x36A3D9),
                GlowPreset.CYBERPUNK to JBColor(0xF07178, 0xF07178),
            )

        private val PRESETS =
            listOf(
                PresetCard("Whisper", "Soft glow", "Victor Mono", GlowPreset.WHISPER, FontPreset.WHISPER),
                PresetCard("Ambient", "Gradient + Breathe", "Maple Mono", GlowPreset.AMBIENT, FontPreset.AMBIENT),
                PresetCard("Neon", "Sharp Neon", "Monaspace Neon", GlowPreset.NEON, FontPreset.NEON),
                PresetCard("Cyberpunk", "Sharp + Pulse", "Monaspace Xenon", GlowPreset.CYBERPUNK, FontPreset.CYBERPUNK),
            )
    }
}
