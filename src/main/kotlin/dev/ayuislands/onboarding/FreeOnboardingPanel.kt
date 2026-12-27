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
import dev.ayuislands.onboarding.OnboardingCardChrome.CARD_BORDER_COLOR
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.event.AncestorEvent
import javax.swing.event.AncestorListener

/**
 * Free onboarding wizard panel mirroring the premium wizard's visual language:
 * full-tab SVG hero background with frosted glass cards anchored at the bottom.
 *
 * Content slots differ from premium — three theme variants, an accent swatch
 * strip, and a footer rail with premium teasers + community links — but the
 * card grammar, button row, and glow border hover effect are shared.
 */
@Suppress("TooManyFunctions")
internal class FreeOnboardingPanel(
    private val project: Project,
    private val virtualFile: VirtualFile,
    private val appearance: FreeOnboardingAppearance,
) : JPanel(BorderLayout()) {
    /** Variant committed via click. Falls back to the variant active when the wizard opened. */
    private var committedVariant: AyuVariant? = AyuVariant.detect()

    /** Accent chosen via swatch click, or null = use variant default accent for card dots. */
    private var selectedAccentHex: String? = null
    private val pendingChoices = ArrayDeque<FreeOnboardingChoice>()
    private var applyingAppearance = false

    /** Variant cards kept in sync with [selectedAccentHex] and committed variant. */
    private val variantCards = mutableListOf<JComponent>()

    /** Hero SVG resource path per variant — loaded on demand via ImageLoader. */
    private val variantHeroPaths: Map<AyuVariant, String> =
        AyuVariant.entries
            .mapNotNull { variant -> variantHeroPath(variant)?.let { variant to it } }
            .toMap()

    /** Variant whose hero is currently displayed. Tracks hover/commit independently of LAF. */
    private var currentHeroVariant: AyuVariant = committedVariant ?: AyuVariant.MIRAGE

    private var heroCache: Pair<Triple<AyuVariant, Int, Int>?, java.awt.Image?> = null to null

    private var topStrut: Component? = null
    private var contentWrapper: JPanel? = null
    private var trialHeadlineLabel: JBLabel? = null
    private var accentStrip: AccentStrip? = null
    private val scaler = ContentScaler()

    init {
        isOpaque = false
        addAncestorListener(
            object : AncestorListener {
                override fun ancestorAdded(event: AncestorEvent) {
                    SwingUtilities.invokeLater {
                        if (project.isDisposed) return@invokeLater
                        if (contentWrapper == null) loadContent() else refreshAccents()
                        updateDynamicLayout()
                        revalidate()
                        repaint()
                    }
                }

                override fun ancestorRemoved(event: AncestorEvent) = Unit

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
        if (!applyingAppearance) accentStrip?.refresh()
    }

    override fun paintComponent(graphics: Graphics) {
        val g2 = graphics as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

        paintBackground(g2)
        paintScrim(g2)

        super.paintComponent(graphics)
    }

    /** Resolve the hero SVG classpath for a variant, or null if the resource is missing. */
    private fun variantHeroPath(variant: AyuVariant): String? {
        val path =
            when (variant) {
                AyuVariant.MIRAGE -> "/onboarding/welcome_board_mirage.svg"
                AyuVariant.DARK -> "/onboarding/welcome_board_dark.svg"
                AyuVariant.LIGHT -> "/onboarding/welcome_board_light.svg"
            }
        if (FreeOnboardingPanel::class.java.getResource(path) == null) {
            LOG.info("Variant hero $path not present — variant will use fallback")
            return null
        }
        return path
    }

    @Suppress("DuplicatedCode") // cache key = variant (swappable heroes); Premium uses path as key
    private fun paintBackground(g2: Graphics2D) {
        val path = variantHeroPaths[currentHeroVariant] ?: variantHeroPaths.values.firstOrNull() ?: return
        if (width <= 0 || height <= 0) return
        val coverSize = computeCoverDimensions(width, height, SVG_VIEW_BOX_WIDTH, SVG_VIEW_BOX_HEIGHT)
        val key = Triple(currentHeroVariant, coverSize.first, coverSize.second)
        if (heroCache.first != key) {
            heroCache = key to loadScaledHero(path, coverSize.first, coverSize.second)
        }
        val image = heroCache.second ?: return
        drawCoveredImage(g2, image, width, height, coverSize)
    }

    private fun loadScaledHero(
        path: String,
        targetW: Int,
        targetH: Int,
    ): java.awt.Image? = loadScaledHero(path, targetW, targetH, FreeOnboardingPanel::class.java)

    /** Bottom gradient scrim for text readability over the image. */
    private fun paintScrim(g2: Graphics2D) {
        paintScrim(g2, width, height, SCRIM_CONFIG)
    }

    private fun loadContent() {
        // Section A: variant cards + accent swatches (tight cluster)
        // Section B: trial headline (standalone)
        // Section C: feature rail + action buttons
        val content =
            buildWizardSection(
                listOf(
                    SectionEntry(buildVariantCardsRow(), gapBeforePx = 0),
                    SectionEntry(AccentStrip().also { accentStrip = it }, gapBeforePx = GAP_SMALL),
                    SectionEntry(
                        buildTrialMessage(),
                        gapBeforePx = GAP_SECTION_ABOVE_TRIAL,
                        hideBelow = COMPACT_THRESHOLD,
                    ),
                    SectionEntry(
                        buildFooterRail(),
                        gapBeforePx = GAP_SECTION,
                        hideBelow = COMPACT_THRESHOLD,
                    ),
                    SectionEntry(buildBottomButtons(), gapBeforePx = GAP_MEDIUM),
                ),
                scaler = scaler,
            )

        with(installWizardContent(this, content, BOTTOM_MARGIN)) {
            this@FreeOnboardingPanel.topStrut = topStrut
            contentWrapper = wrapper
        }

        addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(event: ComponentEvent) {
                    updateDynamicLayout()
                }
            },
        )
    }

    /**
     * Recompute dynamic layout values that depend on the current tab size:
     * - Top strut height so content sits just below the SVG tagline.
     * - Trial headline font size so it visually matches the SVG tagline on any tab size.
     *
     * The SVG uses "cover" scaling (see [paintBackground]): scale = `max(w/1600, h/1000)`.
     * The tagline "Unified aesthetic engine..." lives at `SVG_TAGLINE_BOTTOM_Y` in
     * viewBox coordinates and is rendered at 13 SVG units, so screen size and screen-y
     * of the tagline are both derivable from the cover scale factor.
     */
    private fun updateDynamicLayout() {
        val strut = topStrut ?: return
        val wrapper = contentWrapper ?: return
        updateWizardDynamicLayout(
            panelWidth = width,
            panelHeight = height,
            handle = WizardContentHandle(strut, wrapper),
            geometry = SVG_GEOMETRY,
            onTrialFontChange = ::updateTrialHeadline,
        )
        updateContentScale()
    }

    private fun updateContentScale() {
        updateContentScale(width, height, topStrut?.preferredSize?.height ?: 0, SCALE_CONFIG, scaler)
    }

    /** Rebuild the trial headline HTML with the current accent color and font size. */
    private fun updateTrialHeadline(fontPx: Float) {
        val label = trialHeadlineLabel ?: return
        // Clear size constraints BEFORE resizing so JLabel recomputes preferredSize.
        label.maximumSize = Dimension(Int.MAX_VALUE, Int.MAX_VALUE)
        label.minimumSize = Dimension(0, 0)
        label.font = label.font.deriveFont(Font.PLAIN, fontPx)
        label.text = buildTrialHeadlineHtml()
        clampLabelToPreferred(label)
    }

    private fun buildTrialHeadlineHtml(): String =
        "<html><body style='margin:0;padding:0;font-family:sans-serif;color:$TRIAL_TEXT_BASE'>" +
            "All features <i><span style='color:$TRIAL_UNLOCKED_HEX'>unlocked</span></i> for 30 days" +
            "</body></html>"

    // -- Row A: Variant Cards --

    private fun buildVariantCardsRow(): JPanel {
        val row = JPanel()
        row.layout = BoxLayout(row, BoxLayout.X_AXIS)
        row.isOpaque = false
        row.alignmentX = CENTER_ALIGNMENT

        row.add(Box.createHorizontalGlue())
        VARIANT_CARDS.forEachIndexed { index, spec ->
            row.add(createVariantCard(spec))
            if (index < VARIANT_CARDS.lastIndex) {
                row.add(Box.createHorizontalStrut(JBUI.scale(CARD_GAP)))
            }
        }
        row.add(Box.createHorizontalGlue())
        return row
    }

    @Suppress("LongMethod")
    private fun createVariantCard(spec: VariantCardSpec): JPanel {
        val outerPanel = this

        val cardPanel =
            object : JPanel() {
                private var hovered = false

                init {
                    configureCardPanel(this, CARD_PADDING, CARD_WIDTH, CARD_HEIGHT, scaler)
                    addMouseListener(
                        object : MouseAdapter() {
                            override fun mouseEntered(event: MouseEvent) {
                                hovered = true
                                outerPanel.previewVariant(spec.variant)
                                repaint()
                            }

                            override fun mouseExited(event: MouseEvent) {
                                hovered = false
                                outerPanel.revertVariantPreview()
                                repaint()
                            }

                            override fun mouseClicked(event: MouseEvent) {
                                outerPanel.commitVariant(spec.variant)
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
                    paintCardChrome(
                        g2,
                        width,
                        height,
                        hovered,
                        spec.tintColor,
                        baseFill = spec.baseFill,
                        contentScale = scaler.currentScale,
                    )

                    // Color dot indicator — follows selected accent or variant default
                    val dotColor = outerPanel.resolveDotColor(spec.variant)
                    g2.color = dotColor
                    val dotSize = JBUI.scale(CARD_DOT_SIZE)
                    val dotMargin = JBUI.scale(CARD_DOT_MARGIN)
                    g2.fillOval(width - dotMargin - dotSize, dotMargin, dotSize, dotSize)

                    super.paintComponent(graphics)
                }
            }
        cardPanel.isOpaque = false

        attachCardLabels(
            card = cardPanel,
            content =
                CardLabelContent(
                    title = spec.title,
                    subtitle = spec.subtitle,
                    footnote = spec.footnote,
                ),
            style = VARIANT_CARD_LABEL_STYLE,
            scaler = scaler,
        )

        variantCards.add(cardPanel)
        return cardPanel
    }

    /** Hero-only preview — swaps the wizard background SVG but never touches IDE theme state. */
    private fun previewVariant(variant: AyuVariant) {
        currentHeroVariant = variant
        refreshTrialHeadlineForVariant()
        repaint()
    }

    /** Revert the hero preview to the committed variant. Does not touch IDE theme state. */
    private fun revertVariantPreview() {
        currentHeroVariant = committedVariant ?: AyuVariant.MIRAGE
        refreshTrialHeadlineForVariant()
        repaint()
    }

    /** The hero keeps the confirmed variant when Apply is rejected. */
    private fun commitVariant(variant: AyuVariant) {
        queueChoice(FreeOnboardingChoice.Theme(variant))
    }

    /** Rebuild the trial headline HTML so it picks up the per-variant text color. */
    private fun refreshTrialHeadlineForVariant() {
        val label = trialHeadlineLabel ?: return
        updateTrialHeadline(label.font.size2D)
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
    ) : JPanel(cards) {
        private val hint =
            JBLabel().apply {
                horizontalAlignment = JBLabel.CENTER
                foreground = Color.decode(TRIAL_TEXT_BASE)
            }
        private val swatches = AYU_ACCENT_PRESETS.map(::AccentSwatch)

        init {
            isOpaque = false
            alignmentX = CENTER_ALIGNMENT
            val palette = JPanel()
            palette.isOpaque = false
            palette.layout = BoxLayout(palette, BoxLayout.X_AXIS)
            swatches.forEachIndexed { index, swatch ->
                if (index > 0) palette.add(Box.createHorizontalStrut(JBUI.scale(SWATCH_GAP)))
                palette.add(swatch)
            }
            add(hint, "hint")
            add(palette, "palette")
            getAccessibleContext().accessibleName = "Accent color"
            refresh()
        }

        override fun getMaximumSize(): Dimension = preferredSize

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
    ) : JButton() {
        private val swatchColor: Color = Color.decode(preset.hex)
        private val focusColor = WcagForeground.pickForeground(swatchColor, WcagForeground.TextTarget.PRIMARY_TEXT)

        init {
            isOpaque = false
            isContentAreaFilled = false
            isBorderPainted = false
            isRolloverEnabled = true
            val totalDiameter = SWATCH_DIAMETER + SWATCH_HOVER_LIFT * 2
            val diameter = JBUI.scale(totalDiameter)
            val size = Dimension(diameter, diameter)
            preferredSize = size
            minimumSize = size
            maximumSize = size
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = preset.name
            getAccessibleContext().accessibleName = preset.name
            scaler.registerCard(this, totalDiameter, totalDiameter)
            addActionListener { applyAccentPreset(preset) }
        }

        override fun paintComponent(graphics: Graphics) {
            val g2 = graphics as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

            val hovered = model.isRollover || hasFocus()
            val liftSpace = JBUI.scale(SWATCH_HOVER_LIFT)
            val diameter = minOf(JBUI.scale(SWATCH_DIAMETER), width, height - 2 * liftSpace)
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
            g2.color = if (hasFocus()) focusColor else CARD_BORDER_COLOR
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
            is FreeOnboardingChoice.Theme -> {
                if (accepted) committedVariant = choice.variant
                revertVariantPreview()
            }
            is FreeOnboardingChoice.Accent ->
                if (accepted) {
                    selectedAccentHex = choice.color.value
                    variantCards.forEach { it.repaint() }
                    refreshTrialHeadlineForVariant()
                }
        }
    }

    // -- Row C: Footer Rail --

    private fun buildFooterRail(): JPanel {
        val row = JPanel()
        row.layout = BoxLayout(row, BoxLayout.X_AXIS)
        row.isOpaque = false
        row.alignmentX = CENTER_ALIGNMENT

        row.add(Box.createHorizontalGlue())
        row.add(createRailCard(railGlowTeaser()))
        row.add(Box.createHorizontalStrut(JBUI.scale(CARD_GAP)))
        row.add(createRailCard(railFontTeaser()))
        row.add(Box.createHorizontalStrut(JBUI.scale(CARD_GAP)))
        row.add(createRailCard(railRotateTeaser()))
        row.add(Box.createHorizontalStrut(JBUI.scale(CARD_GAP)))
        row.add(createRailCard(railPluginsTeaser()))
        row.add(Box.createHorizontalStrut(JBUI.scale(RAIL_DIVIDER_GAP)))
        row.add(createRailDivider())
        row.add(Box.createHorizontalStrut(JBUI.scale(RAIL_DIVIDER_GAP)))
        row.add(createRailCard(railShareLink()))
        row.add(Box.createHorizontalStrut(JBUI.scale(CARD_GAP)))
        row.add(createRailCard(railFeatureLink()))
        row.add(Box.createHorizontalGlue())
        return row
    }

    private fun createRailDivider(): JComponent = createRailDivider(RAIL_DIVIDER_HEIGHT, RAIL_CARD_HEIGHT)

    private fun createRailCard(spec: RailCardSpec): JPanel = createRailCard(spec, RAIL_CARD_LAYOUT, scaler)

    // -- Trial messaging --

    private fun buildTrialMessage(): JPanel {
        val headline = JBLabel(buildTrialHeadlineHtml())
        headline.font = headline.font.deriveFont(Font.PLAIN, JBUI.scale(TRIAL_HEADLINE_SIZE).toFloat())
        clampLabelToPreferred(headline)
        trialHeadlineLabel = headline
        return centeredHorizontalRow(headline)
    }

    // -- Row D: Bottom buttons --

    private fun buildBottomButtons(): JPanel =
        buildWizardBottomButtons(
            gapPx = BTN_GAP,
            onKeepDefaults = { closeWizard() },
            onOpenSettings = {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, "Ayu Islands")
                closeWizard()
            },
            scaler = scaler,
        )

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

        // Typography
        private const val CARD_NAME_SIZE = 15
        private const val CARD_DESC_SIZE = 11
        private const val RAIL_TITLE_SIZE = 12

        // Variant cards (reused from premium)
        private const val CARD_PADDING = 12
        private const val CARD_WIDTH = 140
        private const val CARD_HEIGHT = 96
        private const val CARD_GAP = 10
        private const val CARD_DOT_SIZE = 8
        private const val CARD_DOT_MARGIN = 12

        // Card description text color (kept per-panel — font/text styling)
        private val CARD_DESC_COLOR = JBColor(0x707680, 0x707680)

        // Button row (reused)
        private const val BTN_GAP = 16

        // Scrim
        private val SCRIM_CONFIG =
            ScrimConfig(
                fraction = 0.65,
                topColor = ColorUtil.toAlpha(JBColor(0x0B0E14, 0x0B0E14), 0),
                bottomColor = ColorUtil.toAlpha(JBColor(0x0B0E14, 0x0B0E14), 220),
            )

        // Gaps (reused)
        private const val BOTTOM_MARGIN = 26
        private const val GAP_SECTION = 36

        // Slightly tighter gap above the trial headline to compensate for the
        // ~10px font-metric leading that JLabel includes at the top of HTML text.
        // Visually this makes the space above/below the trial text equal.
        private const val GAP_SECTION_ABOVE_TRIAL = 26
        private const val GAP_MEDIUM = 14
        private const val GAP_SMALL = 10
        private const val GAP_TINY = 8
        private const val GAP_MICRO = 2

        // SVG geometry — used to position content below the tagline at any tab size.
        // welcome_board SVGs share a viewBox of 1600x1000. Tagline baseline at y=650
        // with a ~10px descender, so y=660 is the safe visual bottom.
        private const val SVG_VIEW_BOX_WIDTH = 1600.0
        private const val SVG_VIEW_BOX_HEIGHT = 1000.0
        private const val SVG_TAGLINE_BOTTOM_Y = 660.0
        private const val SVG_TAGLINE_FONT_PX = 26.0

        // Fallback font size used at construction time before updateDynamicLayout runs.
        private const val TRIAL_HEADLINE_SIZE = 15

        // Trial headline dynamic font clamp to avoid extremes at very small/large tabs.
        private const val TRIAL_FONT_MIN = 14
        private const val TRIAL_FONT_MAX = 34

        private val SVG_GEOMETRY =
            WizardSvgGeometry(
                viewBoxWidth = SVG_VIEW_BOX_WIDTH,
                viewBoxHeight = SVG_VIEW_BOX_HEIGHT,
                taglineBottomY = SVG_TAGLINE_BOTTOM_Y,
                taglineFontPx = SVG_TAGLINE_FONT_PX,
                topGapPx = GAP_SMALL,
                trialFontMin = TRIAL_FONT_MIN,
                trialFontMax = TRIAL_FONT_MAX,
            )

        private val VARIANT_CARD_LABEL_STYLE =
            CardLabelStyle(
                titleSizePx = CARD_NAME_SIZE,
                descSizePx = CARD_DESC_SIZE,
                descColor = CARD_DESC_COLOR,
                titleSubtitleGapPx = GAP_TINY,
                subtitleFootnoteGapPx = GAP_MICRO,
            )

        private val RAIL_CARD_LABEL_STYLE =
            CardLabelStyle(
                titleSizePx = RAIL_TITLE_SIZE,
                descSizePx = CARD_DESC_SIZE,
                descColor = CARD_DESC_COLOR,
                titleSubtitleGapPx = GAP_MICRO,
            )

        private val RAIL_CARD_LAYOUT =
            RailCardLayout(
                paddingPx = RAIL_CARD_PADDING,
                widthPx = RAIL_CARD_WIDTH,
                heightPx = RAIL_CARD_HEIGHT,
                dotMarginPx = CARD_DOT_MARGIN,
                labelStyle = RAIL_CARD_LABEL_STYLE,
            )

        // Trial headline: single muted slate base color readable on every hero SVG,
        // plus the shared warm amber "unlocked" highlight used across all variants.
        private const val TRIAL_TEXT_BASE = "#9fa9ba"
        private const val TRIAL_UNLOCKED_HEX = "#886428"
        private const val TRIAL_DAYS_LEFT_LABEL = "30 days left"

        // Content scaling (compact hides rail + trial)
        private val SCALE_CONFIG =
            ContentScaleConfig(
                bottomMarginPx = BOTTOM_MARGIN,
                designWidth = 750,
                designContentHeight = 360,
                designContentHeightCompact = 188,
                compactThreshold = 0.75f,
                minScale = 0.5f,
                maxScale = 1.0f,
            )
        private const val COMPACT_THRESHOLD = 0.75f

        // Accent swatch strip (new)
        private const val SWATCH_DIAMETER = 28
        private const val SWATCH_GAP = 10
        private const val SWATCH_HOVER_LIFT = 2
        private const val SWATCH_RING_EXPAND = 3
        private const val SWATCH_RING_ALPHA = 160

        // Footer rail (new)
        private const val RAIL_CARD_WIDTH = 112
        private const val RAIL_CARD_HEIGHT = 54
        private const val RAIL_CARD_PADDING = 10
        private const val RAIL_DIVIDER_HEIGHT = 40
        private const val RAIL_DIVIDER_GAP = 12

        // Trial cue color for Glow/Fonts subtitle — warm amber (Ayu)
        private val TRIAL_CUE_COLOR = JBColor(0xFFCC66, 0xFFCC66)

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
            subtitleColor = TRIAL_CUE_COLOR,
            onClick = { openSettings() },
        )

    private fun railFontTeaser(): RailCardSpec =
        RailCardSpec(
            title = "Fonts",
            subtitle = TRIAL_DAYS_LEFT_LABEL,
            tooltip = "Included in your 30-day trial",
            hoverColor = FONT_TEASER_TINT,
            cornerIcon = null,
            subtitleColor = TRIAL_CUE_COLOR,
            onClick = { openSettings() },
        )

    private fun railRotateTeaser(): RailCardSpec =
        RailCardSpec(
            title = "Auto-Rotate",
            subtitle = TRIAL_DAYS_LEFT_LABEL,
            tooltip = "Rotate accent colors on a schedule — included in your 30-day trial",
            hoverColor = ROTATE_TEASER_TINT,
            cornerIcon = null,
            subtitleColor = TRIAL_CUE_COLOR,
            onClick = { openSettings() },
        )

    private fun railPluginsTeaser(): RailCardSpec =
        RailCardSpec(
            title = "Plugin Sync",
            subtitle = TRIAL_DAYS_LEFT_LABEL,
            tooltip = "Propagate accent to CodeGlance Pro and Indent Rainbow — included in your 30-day trial",
            hoverColor = PLUGINS_TEASER_TINT,
            cornerIcon = null,
            subtitleColor = TRIAL_CUE_COLOR,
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
