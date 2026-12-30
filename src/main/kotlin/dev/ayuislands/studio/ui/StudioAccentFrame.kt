package dev.ayuislands.studio.ui

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import dev.ayuislands.studio.model.StudioProfileKind
import dev.ayuislands.studio.model.StudioProfileRow
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.RenderingHints
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/** The frame follows the local comparison. Only the host can change the IDE accent. */
internal class StudioAccentFrame(
    private val overview: StudioPreviewInspector,
    private val accent: () -> Color,
) : JPanel(BorderLayout(0, StudioUiTokens.spacing().groupGap)) {
    private val scope = accentCaption("Profile settings").apply { horizontalAlignment = JLabel.TRAILING }
    private val columns = GridLayout(1, 2)
    private val heading =
        JPanel(columns).apply {
            add(JLabel("Accent").apply { font = font.deriveFont(Font.BOLD, JBUIScale.scale(TITLE_SIZE)) })
            add(scope)
        }
    private var details: CollapsibleRow? = null
    val detailsVisible: Boolean get() = details?.expanded == true

    init {
        minimumSize = Dimension()
        add(heading, BorderLayout.NORTH)
        add(overview, BorderLayout.CENTER)
    }

    fun showScope(profile: StudioProfileRow?) {
        scope.text =
            when {
                profile?.kind != StudioProfileKind.FACTORY -> "Profile settings"
                profile.isEnabled -> "Factory profile · editable draft"
                else -> "Factory profile"
            }
    }

    fun addSettings(
        groups: List<JComponent>,
        initiallyExpanded: Boolean,
        onExpanded: () -> Unit,
    ) {
        val settings =
            panel {
                details =
                    collapsibleGroup("More Settings") {
                        for (group in groups) row { cell(group).align(AlignX.FILL) }
                    }.apply {
                        expanded = initiallyExpanded
                        addExpandedListener { if (it) onExpanded() }
                    }
            }
        add(settings, BorderLayout.SOUTH)
    }

    fun revealSettings() {
        details?.expanded = true
    }

    override fun doLayout() {
        // Decide before reducing the gutters. Otherwise the extra room can flip the layout back.
        overview.stacked = width < overview.preferredSize.width + 2 * JBUI.scale(INSET)
        val compact = width <= JBUI.scale(COMPACT_WIDTH)
        val rows = if (compact) 2 else 1
        if (columns.rows != rows) {
            columns.rows = rows
            scope.horizontalAlignment = if (compact) JLabel.LEADING else JLabel.TRAILING
            revalidate()
        }
        super.doLayout()
    }

    override fun getInsets() =
        when {
            width <= JBUI.scale(COMPACT_WIDTH) -> JBUI.insets(COMPACT_PADDING, COMPACT_INSET)
            overview.stacked -> JBUI.insets(PADDING, STACKED_INSET)
            else -> JBUI.insets(PADDING, INSET)
        }

    override fun paintBorder(graphics: Graphics) {
        val canvas = graphics.create() as Graphics2D
        try {
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val line = accentFrameLine()
            val arc = JBUI.scale(ARC)
            canvas.color = line
            canvas.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            canvas.clipRect(arc / 2, 0, width - arc, JBUI.scale(1))
            canvas.color = ColorUtil.mix(line, accent(), EDGE_TINT)
            canvas.drawLine(0, 0, width - 1, 0)
        } finally {
            canvas.dispose()
        }
    }

    private companion object {
        const val TITLE_SIZE = 15f
        const val COMPACT_WIDTH = 420
        const val COMPACT_PADDING = 23
        const val PADDING = 27
        const val COMPACT_INSET = 13
        const val STACKED_INSET = 19
        const val INSET = 25
        const val ARC = 18
        const val EDGE_TINT = 0.35
    }
}

internal fun accentFrameLine(): Color = JBColor.namedColor("Separator.separatorColor", JBColor.border())

private const val LIGHT_CAPTION = 0x596373
private const val DARK_CAPTION = 0xA9B1C4
private val captionColor = JBColor(LIGHT_CAPTION, DARK_CAPTION)

internal fun accentCaption(text: String): JLabel =
    JLabel(text).apply {
        font = JBUI.Fonts.smallFont().deriveFont(Font.PLAIN)
        foreground = captionColor
    }
