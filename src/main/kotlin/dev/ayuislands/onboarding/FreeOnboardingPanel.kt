package dev.ayuislands.onboarding

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentColor
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.WcagForeground
import dev.ayuislands.accent.rethrowIfCancelled
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.ActionEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.event.AncestorEvent
import javax.swing.event.AncestorListener

/**
 * First-visit theme and accent choices under the shared welcome header.
 *
 * Content slots differ from premium — three theme variants, an accent swatch
 * strip, and a footer rail with premium teasers + community links — but the
 * card grammar, button row, and glow border hover effect are shared.
 */
@Suppress("TooManyFunctions")
internal class FreeOnboardingPanel(
    private val project: Project,
    private val virtualFile: VirtualFile,
    delay: Timer = Timer(0, null),
    private val appearance: FreeOnboardingAppearance,
) : JPanel(BorderLayout()) {
    private val colors = WelcomePalette(AyuVariant.detect())
    private val preview = WelcomePreview(colors.variant, delay, ::displayVariant)

    /** Accent chosen via swatch click, or null = use variant default accent for card dots. */
    private var selectedAccentHex: String? = null
    private val pendingChoices = ArrayDeque<FreeOnboardingChoice>()
    private var applyingAppearance = false

    /** Repaint the dots together after a confirmed accent choice. */
    private val variantCards = mutableListOf<JComponent>()

    private var header: WelcomeHeader? = null
    private var accentStrip: AccentStrip? = null

    init {
        background = colors.surface
        val escape = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)
        inputMap.put(escape, escape)
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(escape, escape)
        actionMap.put(
            escape,
            object : AbstractAction() {
                override fun isEnabled(): Boolean = preview.active

                override fun actionPerformed(event: ActionEvent) = cancelPreview()
            },
        )
        addAncestorListener(
            object : AncestorListener {
                override fun ancestorAdded(event: AncestorEvent) {
                    SwingUtilities.invokeLater {
                        if (project.isDisposed) return@invokeLater
                        if (header == null) loadContent() else refreshAccents()
                        revalidate()
                        repaint()
                    }
                }

                override fun ancestorRemoved(event: AncestorEvent) = cancelPreview()

                override fun ancestorMoved(event: AncestorEvent) = Unit
            },
        )
    }

    override fun updateUI() {
        super.updateUI()
        refreshAccents()
    }

    private fun refreshAccents() {
        // A native theme refresh can precede the result of our own Apply.
        if (applyingAppearance || header == null) return
        preview.refresh(AyuVariant.detect())
        accentStrip?.refresh()
    }

    private fun loadContent() {
        preview.refresh(AyuVariant.detect())
        val welcomeHeader = WelcomeHeader(colors.variant ?: AyuVariant.MIRAGE, colors)
        header = welcomeHeader
        val form = WelcomeForm(welcomeHeader)
        form.addRow(WelcomeGrid(VARIANT_CARDS.map(::createVariantCard)))
        val accents = AccentStrip()
        accentStrip = accents
        form.addRow(accents.palette, accents)
        add(
            form.build(
                footer =
                    listOf(
                        railGlowTeaser(),
                        railFontTeaser(),
                        railRotateTeaser(),
                        railPluginsTeaser(),
                        railShareLink(),
                        railFeatureLink(),
                    ),
                onKeepDefaults = ::closeWizard,
                onOpenSettings = ::openSettings,
            ),
            BorderLayout.CENTER,
        )
    }

    @Suppress("LongMethod")
    private fun createVariantCard(spec: VariantCardSpec): JPanel {
        val content = CardLabelContent(spec.title, spec.subtitle, spec.footnote, colors.muted, colors.text)
        val surface = CardSurface(colors, spec.baseFill)
        val cardPanel =
            object : WelcomeCard(content, WelcomeCardStyle.CHOICE, choiceTitleInset) {
                private var hovered = false
                private val heldKeys = mutableSetOf<Int>()

                init {
                    isFocusable = true
                    getAccessibleContext().accessibleName = spec.title
                    for (key in listOf(KeyEvent.VK_ENTER, KeyEvent.VK_SPACE)) {
                        val press = KeyStroke.getKeyStroke(key, 0)
                        val release = KeyStroke.getKeyStroke(key, 0, true)
                        registerKeyboardAction(
                            { if (heldKeys.add(key)) commitVariant(spec.variant) },
                            press,
                            WHEN_FOCUSED,
                        )
                        registerKeyboardAction({ heldKeys.remove(key) }, release, WHEN_FOCUSED)
                    }
                    addFocusListener(
                        object : FocusAdapter() {
                            override fun focusGained(event: FocusEvent) {
                                preview.focus(spec.variant)
                            }

                            override fun focusLost(event: FocusEvent) {
                                heldKeys.clear()
                                preview.blur(spec.variant)
                                repaint()
                            }
                        },
                    )
                    addMouseListener(
                        object : MouseAdapter() {
                            override fun mouseEntered(event: MouseEvent) {
                                hovered = true
                                preview.enter(spec.variant)
                                repaint()
                            }

                            override fun mouseExited(event: MouseEvent) {
                                hovered = false
                                preview.exit(spec.variant)
                                repaint()
                            }

                            override fun mouseClicked(event: MouseEvent) {
                                commitVariant(spec.variant)
                            }
                        },
                    )
                }

                override fun paintComponent(graphics: Graphics) {
                    paintChoiceCard(
                        graphics as Graphics2D,
                        hovered || hasFocus(),
                        spec.tintColor,
                        resolveDotColor(spec.variant),
                        surface,
                    )
                    if (hasFocus()) {
                        val gap = JBUI.scale(FOCUS_INSET)
                        val arc = JBUI.scale(OnboardingCardChrome.CARD_ARC)
                        graphics.color = colors.emphasis
                        graphics.drawRoundRect(gap, gap, width - 2 * gap - 1, height - 2 * gap - 1, arc, arc)
                    }
                    super.paintComponent(graphics)
                }
            }

        variantCards.add(cardPanel)
        return cardPanel
    }

    fun cancelPreview() = preview.cancel()

    private fun displayVariant(variant: AyuVariant?) {
        colors.variant = variant
        header?.variant = variant ?: AyuVariant.MIRAGE
        repaint()
    }

    private fun commitVariant(variant: AyuVariant) {
        val choice = FreeOnboardingChoice.Theme(variant)
        preview.activate(choice)
        queueChoice(choice)
    }

    /** Color shown as the variant card's accent dot. Selected swatch takes priority. */
    private fun resolveDotColor(variant: AyuVariant): Color {
        val hex = selectedAccentHex ?: variant.defaultAccent
        return try {
            Color.decode(hex)
        } catch (_: NumberFormatException) {
            Color.decode(variant.defaultAccent)
        }
    }

    // -- Row B: Accent Strip --

    /** A preview is not an accent destination. Reserve the same space until a theme is active. */
    private inner class AccentStrip(
        private val cards: CardLayout = CardLayout(),
    ) : JPanel(cards),
        WelcomeItem {
        private val hint =
            JBLabel().apply {
                horizontalAlignment = JBLabel.CENTER
                foreground = colors.muted
            }
        private val hintFont = hint.font
        private val swatches = AYU_ACCENT_PRESETS.map(::AccentSwatch)
        val palette = WelcomeGrid(swatches)

        init {
            isOpaque = false
            add(hint, "hint")
            add(palette, "palette")
            getAccessibleContext().accessibleName = "Accent color"
            refresh()
        }

        override fun applySize(size: WelcomeSize) {
            hint.font =
                if (size == WelcomeSize.SPACIOUS) {
                    hintFont.deriveFont(JBUI.scale(LARGE_HINT).toFloat())
                } else {
                    hintFont
                }
        }

        fun refresh() {
            val available = AyuVariant.isAyuActive()
            swatches.forEach { it.isEnabled = available }
            if (available) {
                getAccessibleContext().accessibleDescription = null
            } else {
                showHint("Choose an Ayu theme to enable accents.")
            }
            cards.show(this, if (available) "palette" else "hint")
        }

        fun applyingTheme() {
            if (hint.isVisible) showHint("Applying Ayu theme…")
        }

        private fun showHint(message: String) {
            hint.text = message
            getAccessibleContext().accessibleDescription = message
        }
    }

    private inner class AccentSwatch(
        preset: AccentColor,
    ) : JButton(),
        WelcomeItem {
        private var circleSize = SWATCH_DIAMETER
        private val swatchColor: Color = Color.decode(preset.hex)
        private val focusColor = WcagForeground.pickForeground(swatchColor, WcagForeground.TextTarget.PRIMARY_TEXT)

        init {
            isOpaque = false
            isContentAreaFilled = false
            isBorderPainted = false
            isRolloverEnabled = true
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = preset.name
            getAccessibleContext().accessibleName = preset.name
            addActionListener { applyAccentPreset(preset) }
        }

        override fun applySize(size: WelcomeSize) {
            circleSize = if (size == WelcomeSize.SPACIOUS) LARGE_SWATCH_DIAMETER else SWATCH_DIAMETER
            val target = JBUI.scale(circleSize + 2 * (SWATCH_HOVER_LIFT + SWATCH_RING_EXPAND))
            preferredSize = Dimension(target, target)
        }

        override fun paintComponent(graphics: Graphics) {
            val g2 = graphics as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

            val hovered = model.isRollover || hasFocus()
            val liftSpace = JBUI.scale(SWATCH_HOVER_LIFT)
            val diameter = minOf(JBUI.scale(circleSize), width, height - 2 * liftSpace)
            val lift = if (hovered) liftSpace else 0
            val cx = width / 2
            val cy = height / 2 - lift

            // Outer hover ring
            if (hovered) {
                val ringAlpha = SWATCH_RING_ALPHA
                val ringExpand = JBUI.scale(SWATCH_RING_EXPAND)
                g2.color = ColorUtil.toAlpha(swatchColor, ringAlpha)
                g2.fillOval(
                    cx - diameter / 2 - ringExpand,
                    cy - diameter / 2 - ringExpand,
                    diameter + ringExpand * 2,
                    diameter + ringExpand * 2,
                )
            }

            // Swatch fill
            g2.color = swatchColor
            g2.fillOval(cx - diameter / 2, cy - diameter / 2, diameter, diameter)

            // Border
            g2.color = if (hasFocus()) focusColor else colors.border
            g2.drawOval(cx - diameter / 2, cy - diameter / 2, diameter - 1, diameter - 1)
        }
    }

    private fun applyAccentPreset(preset: AccentColor) {
        if (!AyuVariant.isAyuActive()) {
            accentStrip?.refresh()
            return
        }
        queueChoice(FreeOnboardingChoice.Accent(AccentHex.unsafeOf(preset.hex)))
    }

    private fun queueChoice(choice: FreeOnboardingChoice) {
        if (project.isDisposed) return
        pendingChoices.addLast(choice)
        applyNextChoice()
    }

    private fun applyNextChoice() {
        if (applyingAppearance || project.isDisposed) return
        val choice = pendingChoices.removeFirstOrNull() ?: return
        applyingAppearance = true
        if (choice is FreeOnboardingChoice.Theme) accentStrip?.applyingTheme()
        var completed = false

        fun complete(accepted: Boolean) {
            if (completed) return
            completed = true
            applyingAppearance = false
            if (project.isDisposed) {
                pendingChoices.clear()
                return
            }
            showChoice(choice, accepted)
            accentStrip?.refresh()
            if (pendingChoices.isNotEmpty()) SwingUtilities.invokeLater(::applyNextChoice)
        }
        try {
            appearance.apply(choice, ::complete)
        } catch (failure: RuntimeException) {
            complete(false)
            failure.rethrowIfCancelled()
            LOG.warn("Could not submit the onboarding choice", failure)
        }
    }

    private fun showChoice(
        choice: FreeOnboardingChoice,
        accepted: Boolean,
    ) {
        when (choice) {
            is FreeOnboardingChoice.Theme -> preview.complete(choice, accepted)

            is FreeOnboardingChoice.Accent -> {
                if (accepted) {
                    selectedAccentHex = choice.color.value
                    variantCards.forEach { it.repaint() }
                }
            }
        }
    }

    private fun closeWizard() {
        if (project.isDisposed) return
        FileEditorManager.getInstance(project).closeFile(virtualFile)
    }

    private data class VariantCardSpec(
        val variant: AyuVariant,
        val title: String,
        val subtitle: String,
        val footnote: String,
        val tintColor: Color,
        val baseFill: Color,
    )

    companion object {
        private val LOG = logger<FreeOnboardingPanel>()

        private const val TRIAL_DAYS_LEFT_LABEL = "30 days left"

        private const val FOCUS_INSET = 3
        private const val LARGE_HINT = 15
        private const val LARGE_SWATCH_DIAMETER = 34
        private const val SWATCH_DIAMETER = 28
        private const val SWATCH_HOVER_LIFT = 2
        private const val SWATCH_RING_EXPAND = 3
        private const val SWATCH_RING_ALPHA = 160

        // Variant card base fills — each variant gets its own tonal background
        private val MIRAGE_BASE_FILL = JBColor(0x1F2430, 0x1F2430)
        private val DARK_BASE_FILL = JBColor(0x0F131A, 0x0F131A)
        private val LIGHT_BASE_FILL = JBColor(0x261E13, 0x261E13)

        // Variant hover tint colors (follow Ayu default accents)
        private val MIRAGE_TINT = JBColor(0xFFCC66, 0xFFCC66)
        private val DARK_TINT = JBColor(0xE6B450, 0xE6B450)
        private val LIGHT_TINT = JBColor(0xF29718, 0xF29718)

        // Teaser and community hover tints
        private val GLOW_TEASER_TINT = JBColor(0x73D0FF, 0x73D0FF)
        private val FONT_TEASER_TINT = JBColor(0x95E6CB, 0x95E6CB)
        private val ROTATE_TEASER_TINT = JBColor(0xDFBFFF, 0xDFBFFF)
        private val PLUGINS_TEASER_TINT = JBColor(0xD5FF80, 0xD5FF80)
        private val COMMUNITY_COLOR = JBColor(0x36A3D9, 0x36A3D9)

        private val VARIANT_CARDS =
            listOf(
                VariantCardSpec(
                    AyuVariant.MIRAGE,
                    "Mirage",
                    "Warm blue twilight",
                    "Balanced contrast",
                    MIRAGE_TINT,
                    MIRAGE_BASE_FILL,
                ),
                VariantCardSpec(
                    AyuVariant.DARK,
                    "Dark",
                    "Deep midnight",
                    "Maximum focus",
                    DARK_TINT,
                    DARK_BASE_FILL,
                ),
                VariantCardSpec(
                    AyuVariant.LIGHT,
                    "Light",
                    "Warm daylight",
                    "Low eye strain",
                    LIGHT_TINT,
                    LIGHT_BASE_FILL,
                ),
            )
    }

    private fun railGlowTeaser(): RailCardSpec =
        RailCardSpec(
            title = "Glow",
            subtitle = TRIAL_DAYS_LEFT_LABEL,
            tooltip = "Included in your 30-day trial",
            hoverColor = GLOW_TEASER_TINT,
            cornerIcon = null,
            subtitleColor = colors.emphasis,
            onClick = { openSettings() },
        )

    private fun railFontTeaser(): RailCardSpec =
        RailCardSpec(
            title = "Fonts",
            subtitle = TRIAL_DAYS_LEFT_LABEL,
            tooltip = "Included in your 30-day trial",
            hoverColor = FONT_TEASER_TINT,
            cornerIcon = null,
            subtitleColor = colors.emphasis,
            onClick = { openSettings() },
        )

    private fun railRotateTeaser(): RailCardSpec =
        RailCardSpec(
            title = "Auto-Rotate",
            subtitle = TRIAL_DAYS_LEFT_LABEL,
            tooltip = "Rotate accent colors on a schedule — included in your 30-day trial",
            hoverColor = ROTATE_TEASER_TINT,
            cornerIcon = null,
            subtitleColor = colors.emphasis,
            onClick = { openSettings() },
        )

    private fun railPluginsTeaser(): RailCardSpec =
        RailCardSpec(
            title = "Plugin Sync",
            subtitle = TRIAL_DAYS_LEFT_LABEL,
            tooltip = "Propagate accent to CodeGlance Pro and Indent Rainbow — included in your 30-day trial",
            hoverColor = PLUGINS_TEASER_TINT,
            cornerIcon = null,
            subtitleColor = colors.emphasis,
            onClick = { openSettings() },
        )

    private fun railShareLink(): RailCardSpec =
        RailCardSpec(
            title = "Share setup",
            subtitle = "Discussions",
            tooltip = "Share your Ayu Islands setup on GitHub Discussions",
            hoverColor = COMMUNITY_COLOR,
            cornerIcon = AllIcons.Actions.Share,
            onClick = { BrowserUtil.browse(OnboardingUrls.DISCUSSIONS_SHOW_SETUP) },
        )

    private fun railFeatureLink(): RailCardSpec =
        RailCardSpec(
            title = "Feedback",
            subtitle = "Discussions",
            tooltip = "Suggest a feature on GitHub Discussions",
            hoverColor = COMMUNITY_COLOR,
            cornerIcon = AllIcons.General.BalloonInformation,
            onClick = { BrowserUtil.browse(OnboardingUrls.DISCUSSIONS_FEATURE_REQUESTS) },
        )

    private fun openSettings() {
        ShowSettingsUtil.getInstance().showSettingsDialog(project, "Ayu Islands")
        closeWizard()
    }
}
