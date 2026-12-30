package dev.ayuislands.studio.ui

import com.intellij.ui.components.panels.VerticalLayout
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.ResolvedAccent
import java.awt.Dimension
import javax.swing.Box
import javax.swing.JPanel
import javax.swing.plaf.basic.BasicHTML

/** Describes the draft's accent source. Rotation can change the live IDE color. */
internal class StudioAccentSource(
    reveal: () -> Unit,
) : JPanel(VerticalLayout(LINE_GAP)) {
    private val project = accentCaption("").apply { minimumSize = Dimension() }
    private val selection = accentCaption("")
    private val subject =
        Box.createHorizontalBox().apply {
            add(project)
            add(selection)
        }
    private val description = accentCaption("")
    private val details = accentAction("View color source", reveal)

    init {
        isOpaque = false
        minimumSize = Dimension()
        add(subject)
        add(description)
        add(details)
    }

    fun render(
        projectName: String?,
        winner: ResolvedAccent?,
        global: StudioGlobalAccent,
    ) {
        val name = projectName?.takeUnless(String::isBlank) ?: winner?.let { "This project" }
        subject.isVisible = name != null
        project.text = if (BasicHTML.isHTMLString(name)) "Project · $name" else name.orEmpty()
        project.toolTipText = project.text
        val paletteHex = global.stored.value.uppercase()
        when {
            winner != null -> describeOverride(winner)
            global.retained != null -> describe("", "Retained accent · ${global.retained.value.uppercase()}")
            name == null -> {
                val policy = if (global.followsSystem) "Follow system accent" else "Global palette · $paletteHex"
                describe("", policy)
            }
            global.followsSystem -> describe(" is set to", "follow the system accent.")
            else -> describe(" has $paletteHex", "in its profile palette.")
        }
    }

    private fun describeOverride(winner: ResolvedAccent) {
        val origin = AccentResolver.sourceLabel(winner.source)
        val color = AccentHex.of(winner.hex)
        if (color == null) {
            describe("", "$origin · Invalid color")
        } else {
            describe(" uses ${color.value.uppercase()}", "from its ${origin.lowercase()}.")
        }
    }

    private fun describe(
        usage: String,
        source: String,
    ) {
        selection.text = usage
        // A detached card can retain BoxLayout's widths from the previous source.
        subject.invalidate()
        description.text = source
        details.accessibleContext.accessibleDescription = "${project.text}$usage $source".trim()
    }

    private companion object {
        const val LINE_GAP = 4
    }
}
