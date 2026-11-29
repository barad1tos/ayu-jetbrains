package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.studio.model.SystemAccentPolicy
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
    systemAppearanceAvailable: Boolean,
    disclosure: StudioDisclosureBinding,
    private val onEdit: (StudioThemeEdit) -> Unit,
    private val onPolicyChanged: (SystemAccentPolicy) -> Unit,
) {
    private var rendering = false
    private val syncScheme = JBCheckBox("Sync editor color scheme with active Ayu theme")
    private val followAppearance = JBCheckBox("Follow system appearance (Light / Dark)")
    private val nightTheme = ComboBox(StudioNightTheme.entries.map { it.label }.toTypedArray())
    private val accentRule = ComboBox(SystemAccentPolicy.entries.map { it.settingsLabel }.toTypedArray())
    private var nightThemeRow: Row? = null
    private var systemGroup: CollapsibleRow? = null
    private val systemSaveNotice = JBLabel()
    private var systemSaveRow: Row? = null

    val component =
        panel {
            group("Theme Synchronization") {
                row { cell(syncScheme).comment("Off respects your custom editor color scheme.") }
            }
            if (systemAppearanceAvailable) {
                systemGroup =
                    collapsibleGroup("System") {
                        row { cell(followAppearance) }
                        nightThemeRow = row("Night theme:") { cell(nightTheme) }
                        row("System accent rule:") { cell(accentRule) }
                    }.apply {
                        expanded = disclosure.initial
                        addExpandedListener { expanded ->
                            if (!rendering) disclosure.save(expanded, ::renderSystemSave)
                        }
                    }
                systemSaveRow = row { cell(systemSaveNotice) }.visible(false)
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
        policy: SystemAccentPolicy,
        editable: Boolean,
    ) {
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
        systemGroup?.expanded = true
        SwingUtilities.invokeLater {
            accentRule.scrollRectToVisible(Rectangle(0, 0, accentRule.width, accentRule.height))
            accentRule.requestFocusInWindow()
        }
    }

    private fun renderSystemSave(
        message: String?,
        restore: Boolean?,
    ) {
        systemSaveNotice.text = message.orEmpty()
        systemSaveRow?.visible(message != null)
        if (restore != null) {
            rendering = true
            try {
                systemGroup?.expanded = restore
            } finally {
                rendering = false
            }
        }
    }
}
