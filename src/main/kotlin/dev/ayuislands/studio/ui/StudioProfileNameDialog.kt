package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import dev.ayuislands.studio.session.StudioCatalogStaging
import java.awt.BorderLayout
import java.awt.Component
import java.awt.event.KeyEvent
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke

internal typealias StudioProfileNamePrompt =
    (parent: Component, title: String, message: String, initial: String) -> String?

internal fun askStudioProfileName(
    parent: Component,
    title: String,
    message: String,
    initial: String,
): String? {
    val dialog = StudioProfileNameDialog(parent, title, message, initial)
    return if (dialog.showAndGet()) dialog.name else null
}

internal class StudioProfileNameDialog(
    parent: Component,
    title: String,
    private val message: String,
    initial: String,
) : DialogWrapper(parent, true) {
    private val input =
        JBTextArea(initial, 1, PROFILE_NAME_COLUMNS).apply {
            accessibleContext.accessibleName = "Profile name"
        }

    val name: String?
        get() = StudioCatalogStaging.normalizedName(input.text)

    init {
        this.title = title
        init()
        input.selectAll()
        input.registerKeyboardAction(
            okAction,
            KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0),
            JComponent.WHEN_FOCUSED,
        )
        initValidation()
    }

    override fun getPreferredFocusedComponent(): JComponent = input

    override fun createCenterPanel(): JComponent =
        JPanel(BorderLayout(0, StudioUiTokens.spacing().fieldGap)).apply {
            add(JLabel(message), BorderLayout.NORTH)
            add(JBScrollPane(input), BorderLayout.CENTER)
        }

    override fun doValidate(): ValidationInfo? =
        if (name == null) ValidationInfo("Enter a nonempty name on one line.", input) else null
}

private const val PROFILE_NAME_COLUMNS = 32
