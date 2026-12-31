package dev.ayuislands.studio.ui

import com.intellij.ui.JBColor
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import dev.ayuislands.accent.AYU_ACCENT_PRESETS
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentResolver.Source
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.WcagForeground
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.plaf.basic.BasicHTML
import javax.swing.text.View
import kotlin.math.ceil

/** Describes the draft's accent source. Rotation can change the live IDE color. */
internal class StudioAccentSource(
    reveal: () -> Unit,
) : JPanel(null) {
    private val swatch = JLabel()
    private val message = JLabel()
    private val details = accentAction("View color source", reveal)
    private var removePin: (() -> Unit)? = null
    private val release = accentAction("") { removePin?.invoke() }
    private val gap = JBUI.scale(ACTION_GAP)
    private val lineGap = StudioUiTokens.spacing().fieldGap

    init {
        isOpaque = false
        minimumSize = Dimension()
        add(swatch)
        add(message)
        add(details)
        add(release)
    }

    fun render(
        projectName: String?,
        winner: ResolvedAccent?,
        global: StudioGlobalAccent,
        replacement: ResolvedAccent? = null,
        unpin: (() -> Unit)? = null,
    ) {
        val name = projectName?.takeUnless(String::isBlank)
        val project = if (BasicHTML.isHTMLString(name)) "Project · $name" else name
        val color = AccentHex.of(winner?.hex)
        val description =
            if (winner == null) {
                describePalette(project, global)
            } else {
                describeOverride(project ?: "This project", winner.source, color)
            }
        swatch.icon = color?.let(::colorChip)
        swatch.isVisible = color != null
        border = if (color != null) JBUI.Borders.empty(PADDING, INSET) else null
        message.toolTipText = description
        details.text = if (unpin == null) "View color source" else "Edit override"
        details.toolTipText = description
        details.accessibleContext.accessibleDescription = description
        removePin = unpin
        release.isVisible = unpin != null
        if (unpin != null) describeRelease(replacement, global.followsSystem)
        revalidate()
        repaint()
    }

    private fun describePalette(
        name: String?,
        global: StudioGlobalAccent,
    ): String {
        val hex = global.stored.value.uppercase()
        val policy =
            when {
                global.retained != null -> "Retained accent · ${global.retained.value.uppercase()}"
                global.followsSystem -> "Follow system accent"
                else -> "Global palette · $hex"
            }
        message.text = policy
        return when {
            name == null -> policy
            global.retained != null -> "$name $policy"
            global.followsSystem -> "$name is set to follow the system accent."
            else -> "$name has $hex in its profile palette."
        }
    }

    private fun describeOverride(
        project: String,
        source: Source,
        color: AccentHex?,
    ): String {
        val origin = AccentResolver.sourceLabel(source)
        if (color == null) {
            message.text = "$origin · Invalid color"
            return "$project ${message.text}"
        }
        val hex = color.value.uppercase()
        val preset = AYU_ACCENT_PRESETS.firstOrNull { it.hex.equals(hex, ignoreCase = true) }
        val title =
            if (source == Source.PROJECT_OVERRIDE) {
                "This project uses its own accent, ${preset?.name ?: hex}."
            } else {
                "This project uses $hex from its ${origin.lowercase()}."
            }
        // Only catalog names and validated colors enter the markup. Project names stay literal.
        message.text = "<html><b>$title</b> The palette below sets the global accent.</html>"
        return "$project uses $hex from its ${origin.lowercase()}."
    }

    private fun describeRelease(
        replacement: ResolvedAccent?,
        followsSystem: Boolean,
    ) {
        val color = AccentHex.of(replacement?.hex)?.value?.uppercase()
        val systemRule = followsSystem && replacement?.source == Source.GLOBAL
        release.text =
            when (replacement?.source?.takeIf { color != null && !systemRule }) {
                Source.GLOBAL -> "Use global here"
                Source.FORCED_LANGUAGE_OVERRIDE, Source.LANGUAGE_OVERRIDE -> "Use language here"
                Source.PROJECT_FALLBACK -> "Use project fallback"
                Source.LANGUAGE_FALLBACK_OVERRIDE -> "Use language fallback"
                else -> "Remove project pin"
            }
        val result =
            when {
                replacement == null -> "Language detection has no result yet."
                color == null -> "The next override has an invalid color."
                systemRule -> "Use the system accent when available, otherwise $color."
                replacement.source == Source.GLOBAL -> "Global palette · $color"
                else -> "${AccentResolver.sourceLabel(replacement.source)} · $color"
            }
        release.toolTipText = "Remove only this project's pin on Apply. $result"
        release.accessibleContext.accessibleDescription = release.toolTipText
    }

    private fun colorChip(color: AccentHex): ColorIcon {
        val size = JBUI.scale(CHIP)
        val fill = color.toColor()
        val edge = WcagForeground.pickForeground(fill, WcagForeground.TextTarget.ICON)
        return ColorIcon(size, size, size, size, fill, edge, JBUI.scale(CHIP_ARC))
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        if (!swatch.isVisible) return
        val canvas = graphics.create() as Graphics2D
        try {
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(CORNER_ARC)
            canvas.color = JBColor.namedColor("alt.MainWindow.background", JBColor(SURFACE_LIGHT, SURFACE_DARK))
            canvas.fillRoundRect(0, 0, width, height, arc, arc)
            canvas.color = JBColor.border()
            canvas.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
        } finally {
            canvas.dispose()
        }
    }

    override fun getPreferredSize(): Dimension = arrange(place = false)

    override fun doLayout() {
        if (arrange(place = true).height != height) revalidate()
    }

    // Swing's HTML renderer remembers its last allocated width. The document keeps the natural width.
    private fun naturalWidth(html: View?): Int =
        html?.getView(0)?.getPreferredSpan(View.X_AXIS)?.let { ceil(it).toInt() } ?: message.preferredSize.width

    private fun arrange(place: Boolean): Dimension {
        val inset = insets.left
        val top = insets.top
        val chip = swatch.preferredSize
        val start = if (swatch.isVisible) inset + chip.width + JBUI.scale(CHIP_GAP) else 0
        val detailsSize = details.preferredSize
        val releaseSize = if (release.isVisible) release.preferredSize else Dimension()
        val actionWidth = detailsSize.width + if (release.isVisible) gap + releaseSize.width else 0
        val html = message.getClientProperty(BasicHTML.propertyKey) as? View
        val preferred = start + naturalWidth(html) + gap + actionWidth + inset
        val available = width.takeIf { it > 0 } ?: preferred
        val inline = available >= preferred
        val room = (available - start - inset).coerceAtLeast(1)
        val textWidth = if (inline) room - gap - actionWidth else room
        html?.setSize(textWidth.toFloat(), 0f)
        val messageHeight = message.preferredSize.height
        val splitActions = actionWidth > room && release.isVisible
        val actionHeight = maxOf(detailsSize.height, releaseSize.height)
        val rowHeight = maxOf(messageHeight, chip.height, if (inline) actionHeight else 0)
        val actionX = if (inline) available - inset - actionWidth else start
        val actionY = top + if (inline) (rowHeight - actionHeight) / 2 else rowHeight + lineGap
        val releaseOffset = if (splitActions) lineGap + actionHeight else 0
        if (place) {
            swatch.setBounds(inset, top + if (inline) (rowHeight - chip.height) / 2 else 0, chip.width, chip.height)
            message.setBounds(start, top + (rowHeight - messageHeight) / 2, textWidth, messageHeight)
            details.setBounds(actionX, actionY, detailsSize.width, detailsSize.height)
            val releaseX = if (splitActions) start else actionX + detailsSize.width + gap
            release.setBounds(releaseX, actionY + releaseOffset, releaseSize.width, releaseSize.height)
        }
        return Dimension(preferred, top + maxOf(top + rowHeight, actionY + actionHeight + releaseOffset))
    }

    private companion object {
        const val CHIP = 18
        const val CHIP_ARC = 8
        const val CHIP_GAP = 10
        const val INSET = 12
        const val PADDING = 10
        const val ACTION_GAP = 16
        const val CORNER_ARC = 12
        const val SURFACE_LIGHT = 0xEFF2F6
        const val SURFACE_DARK = 0x2E3544
    }
}
