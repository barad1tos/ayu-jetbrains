package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.dsl.builder.Row
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioNightTheme
import dev.ayuislands.studio.session.StudioThemeEdit
import dev.ayuislands.studio.session.StudioThemeSettings
import java.awt.Rectangle
import javax.swing.SwingUtilities

internal val SystemAccentPolicy.settingsLabel: String
    get() =
        when (this) {
            SystemAccentPolicy.BY_PROFILE -> "By profile"
            SystemAccentPolicy.FORCE_ON -> "On for all profiles"
            SystemAccentPolicy.FORCE_OFF -> "Off for all profiles"
        }

/** Native Theme & System controls. Rendering updates the local view without emitting edits. */
internal class StudioThemeControls(
    private val profileAccent: JBCheckBox?,
    disclosure: StudioDisclosureBinding,
    private val onEdit: (StudioThemeEdit) -> Unit,
    private val onPolicyChanged: (SystemAccentPolicy) -> Unit,
) {
    private var rendering = false
    private val syncScheme = JBCheckBox("Sync editor scheme with Ayu theme")
    private val followAppearance = JBCheckBox("Follow system appearance (Light / Dark)")
    private val nightTheme = ComboBox(StudioNightTheme.entries.map { it.label }.toTypedArray())
    private val accentRule = ComboBox(SystemAccentPolicy.entries.map { it.settingsLabel }.toTypedArray())
    private var nightThemeRow: Row? = null

    val component =
        StudioAccentGroup("Theme and system", disclosure) {
            row { cell(syncScheme).comment("Turn off to keep your custom color scheme.") }
            if (profileAccent != null) {
                row { cell(followAppearance) }
                nightThemeRow = row("Night theme:") { cell(nightTheme) }
                row { cell(profileAccent) }
                row("System accent rule:") { cell(accentRule) }
            }
        }

    init {
        syncScheme.addActionListener {
            if (!rendering) onEdit(StudioThemeEdit.SyncEditorScheme(syncScheme.isSelected))
        }
        followAppearance.addActionListener {
            if (!rendering) onEdit(StudioThemeEdit.FollowAppearance(followAppearance.isSelected))
        }
        nightTheme.addActionListener {
            val theme = StudioNightTheme.entries.getOrNull(nightTheme.selectedIndex)
            if (!rendering && theme != null) onEdit(StudioThemeEdit.NightTheme(theme))
        }
        accentRule.addActionListener {
            val choice = SystemAccentPolicy.entries.getOrNull(accentRule.selectedIndex)
            if (!rendering && choice != null) onPolicyChanged(choice)
        }
    }

    fun render(
        settings: StudioThemeSettings,
        view: StudioAccentView,
    ) {
        val editable = view.isEditable
        val policy = view.systemPolicy
        val state =
            when {
                profileAccent == null -> if (settings.syncEditorScheme) "Scheme sync on" else "Scheme sync off"
                StudioAccentPolicy.followsSystem(view.draft.appearance, policy) -> "System accent on"
                else -> "System accent off"
            }
        component.summarize(state)
        rendering = true
        try {
            syncScheme.isSelected = settings.syncEditorScheme
            followAppearance.isSelected = settings.followAppearance
            nightTheme.selectedItem = settings.nightTheme.label
            accentRule.selectedItem = policy.settingsLabel
            syncScheme.isEnabled = editable
            followAppearance.isEnabled = editable
            nightTheme.isEnabled = editable && settings.followAppearance
            accentRule.isEnabled = editable
            nightThemeRow?.visible(settings.followAppearance)
        } finally {
            rendering = false
        }
    }

    fun focusAccentRule() {
        component.expand()
        SwingUtilities.invokeLater {
            accentRule.scrollRectToVisible(Rectangle(0, 0, accentRule.width, accentRule.height))
            accentRule.requestFocusInWindow()
        }
    }
}
