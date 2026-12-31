package dev.ayuislands.studio.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import dev.ayuislands.studio.model.StudioProfileKind
import dev.ayuislands.studio.model.StudioProfileRow
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/** Use the available Settings width and keep the profile's editing scope visible. */
internal class StudioAccentFrame : JPanel(VerticalLayout(StudioUiTokens.spacing().groupGap)) {
    private val scope = accentCaption("").apply { isVisible = false }
    private var details: CollapsibleRow? = null
    val detailsVisible: Boolean get() = details?.expanded == true

    init {
        minimumSize = Dimension()
        add(scope)
    }

    fun showScope(profile: StudioProfileRow?) {
        scope.isVisible = profile?.kind == StudioProfileKind.FACTORY
        scope.text = if (profile?.isEnabled == true) "Factory profile · editable draft" else "Factory profile"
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
        add(settings)
    }

    fun revealSettings() {
        details?.expanded = true
    }
}

internal fun accentFrameLine(): Color = JBColor.namedColor("Separator.separatorColor", JBColor.border())

private const val LIGHT_CAPTION = 0x596373
private const val DARK_CAPTION = 0xA9B1C4
internal val captionColor = JBColor(LIGHT_CAPTION, DARK_CAPTION)

internal fun accentCaption(text: String): JLabel =
    JLabel(text).apply {
        font = JBUI.Fonts.smallFont().deriveFont(Font.PLAIN)
        foreground = captionColor
    }
