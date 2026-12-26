package dev.ayuislands.studio.ui

import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.ChromeSupport
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.session.StudioChromeTintEditing
import dev.ayuislands.studio.session.StudioDisclosure
import javax.swing.JSlider

private const val MIN_INTENSITY = 10
private const val MAX_INTENSITY = 50
private const val INTENSITY_MAJOR_TICK = 10
private const val INTENSITY_MINOR_TICK = 5

private fun ChromeSupport.mainToolbarUnavailableComment(): String? =
    when (this) {
        ChromeSupport.Supported -> null
        ChromeSupport.Unsupported.NativeMacTitleBar ->
            "Disabled: macOS paints the native title bar (IDE 2026.1+ no longer exposes a toggle)."
        ChromeSupport.Unsupported.WindowsNoCustomHeader -> "Disabled: your IDE is not using custom window decorations."
        ChromeSupport.Unsupported.GnomeSsd -> "Disabled: your window manager paints the native title bar."
        ChromeSupport.Unsupported.UnknownOs -> "Disabled: your OS paints the native title bar."
    }

/** Native controls for raw Chrome Tinting preferences in the current appearance draft. */
internal class StudioChromeTintControls(
    private val toolbarSupport: () -> ChromeSupport,
    disclosure: StudioDisclosureBinding,
    private val onDraftChanged: (DraftRecord) -> Unit,
) {
    private val locked = AtomicBooleanProperty(false)
    private var restoringExpansion = false
    private var draft: DraftRecord? = null
    private var displayedIntensity = MIN_INTENSITY
    private lateinit var group: CollapsibleRow
    private lateinit var toolbarReasonRow: Row
    private lateinit var noticeRow: Row
    private val toolbarReason = JBLabel()
    private val notice = JBLabel()
    private val enabledToggle =
        JBCheckBox("Enable chrome tinting").apply {
            addActionListener {
                if (isEnabled) edit { current -> StudioChromeTintEditing.setEnabled(current, isSelected) }
            }
        }
    private val intensityValue = JBLabel()
    private val intensitySlider =
        JSlider(MIN_INTENSITY, MAX_INTENSITY).apply {
            majorTickSpacing = INTENSITY_MAJOR_TICK
            minorTickSpacing = INTENSITY_MINOR_TICK
            paintTicks = true
            accessibleContext.accessibleName = "Chrome tint intensity"
            addChangeListener {
                if (isEnabled && value != displayedIntensity) {
                    edit { current -> StudioChromeTintEditing.setIntensity(current, value) }
                }
            }
        }
    private val checkboxes =
        StudioChromeTintEditing.surfaces.associateWith { surface ->
            val label = if (surface == AccentElementId.PANEL_BORDER) "Panel borders" else surface.displayName
            JBCheckBox(label).apply {
                addActionListener {
                    if (isEnabled) edit { current -> StudioChromeTintEditing.select(current, surface, isSelected) }
                }
            }
        }

    val component =
        panel {
            group =
                collapsibleGroup(StudioDisclosure.CHROME_TINTING.title) {
                    row { comment("Chrome tinting is a Pro feature.") }.visibleIf(locked)
                    row { link("Unlock chrome tinting") { LicenseChecker.requestLicense("Unlock chrome tinting") } }
                        .visibleIf(locked)
                    row { cell(enabledToggle) }
                    for (surface in checkboxes.keys) {
                        row { cell(checkboxes.getValue(surface)) }
                        if (surface == AccentElementId.MAIN_TOOLBAR) {
                            toolbarReasonRow = row { cell(toolbarReason) }
                        }
                    }
                    row("Intensity (%):") {
                        cell(intensitySlider).resizableColumn().align(Align.FILL)
                        cell(intensityValue)
                    }
                }.apply {
                    expanded = disclosure.initial
                    addExpandedListener { expanded ->
                        if (!restoringExpansion) disclosure.save(expanded, ::renderSave)
                    }
                }
            noticeRow = row { cell(notice) }.visible(false)
        }

    fun render(
        selected: DraftRecord,
        isEditable: Boolean,
        isLicensed: Boolean,
    ) {
        draft = selected
        val canEdit = isEditable && isLicensed
        locked.set(!isLicensed)
        enabledToggle.isSelected = StudioChromeTintEditing.enabled(selected.appearance)
        enabledToggle.isEnabled = canEdit
        renderSurfaces(selected, canEdit)
        renderIntensity(selected, canEdit)
    }

    private fun renderSurfaces(
        selected: DraftRecord,
        canEdit: Boolean,
    ) {
        val unavailable = toolbarSupport().mainToolbarUnavailableComment()
        for (surface in checkboxes.keys) {
            val checkbox = checkboxes.getValue(surface)
            val reason = unavailable.takeIf { surface == AccentElementId.MAIN_TOOLBAR }
            checkbox.isSelected = StudioChromeTintEditing.selected(selected.appearance, surface)
            checkbox.isEnabled = canEdit && reason == null
            checkbox.toolTipText = reason
        }
        toolbarReason.text = unavailable.orEmpty()
        toolbarReasonRow.visible(unavailable != null)
    }

    private fun renderIntensity(
        selected: DraftRecord,
        canEdit: Boolean,
    ) {
        val saved = StudioChromeTintEditing.intensity(selected.appearance)
        displayedIntensity = saved.coerceIn(MIN_INTENSITY, MAX_INTENSITY)
        intensitySlider.value = displayedIntensity
        intensitySlider.isEnabled = canEdit
        intensityValue.text = if (saved == displayedIntensity) "$saved" else "$displayedIntensity · $saved saved"
    }

    private fun edit(transform: (DraftRecord) -> DraftRecord) {
        val before = draft ?: return
        val after = transform(before)
        if (after != before) onDraftChanged(after)
    }

    private fun renderSave(
        message: String?,
        restore: Boolean?,
    ) {
        notice.text = message.orEmpty()
        noticeRow.visible(message != null)
        if (restore != null) {
            restoringExpansion = true
            try {
                group.expanded = restore
            } finally {
                restoringExpansion = false
            }
        }
    }
}
