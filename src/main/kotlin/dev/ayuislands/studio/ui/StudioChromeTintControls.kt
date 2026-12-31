package dev.ayuislands.studio.ui

import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.Row
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.ChromeSupport
import dev.ayuislands.accent.TintIntensity
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.session.StudioChromeTintEditing
import javax.swing.JSlider

private const val MIN_INTENSITY = 10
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
    private var draft: DraftRecord? = null
    private var displayedIntensity = MIN_INTENSITY
    private lateinit var toolbarReasonRow: Row
    private val toolbarReason = JBLabel()
    private val enabledToggle =
        JBCheckBox("Enable chrome tinting").apply {
            addActionListener {
                if (isEnabled) edit { current -> StudioChromeTintEditing.setEnabled(current, isSelected) }
            }
        }
    private val intensityValue = JBLabel()
    private val intensitySlider =
        JSlider(MIN_INTENSITY, TintIntensity.MAX).apply {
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
        StudioAccentGroup("Chrome tinting", disclosure) {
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
        }

    fun render(
        selected: DraftRecord,
        isEditable: Boolean,
        isLicensed: Boolean,
    ) {
        draft = selected
        val canEdit = isEditable && isLicensed
        locked.set(!isLicensed)
        val enabled = StudioChromeTintEditing.enabled(selected.appearance)
        enabledToggle.isSelected = enabled
        enabledToggle.isEnabled = canEdit
        val hasSurface = renderSurfaces(selected, canEdit)
        val saved = StudioChromeTintEditing.intensity(selected.appearance)
        renderIntensity(saved, canEdit)
        val state =
            when {
                !isLicensed -> "Pro"
                !enabled || !hasSurface -> "Off"
                else -> "On · ${TintIntensity.of(saved).percent}%"
            }
        component.summarize(state)
    }

    private fun renderSurfaces(
        selected: DraftRecord,
        canEdit: Boolean,
    ): Boolean {
        var hasSurface = false
        val unavailable = toolbarSupport().mainToolbarUnavailableComment()
        for (surface in checkboxes.keys) {
            val checkbox = checkboxes.getValue(surface)
            val reason = unavailable.takeIf { surface == AccentElementId.MAIN_TOOLBAR }
            val checked = StudioChromeTintEditing.selected(selected.appearance, surface)
            if (checked && reason == null) hasSurface = true
            checkbox.isSelected = checked
            checkbox.isEnabled = canEdit && reason == null
            checkbox.toolTipText = reason
        }
        toolbarReason.text = unavailable.orEmpty()
        toolbarReasonRow.visible(unavailable != null)
        return hasSurface
    }

    private fun renderIntensity(
        saved: Int,
        canEdit: Boolean,
    ) {
        displayedIntensity = saved.coerceIn(MIN_INTENSITY, TintIntensity.MAX)
        intensitySlider.value = displayedIntensity
        intensitySlider.isEnabled = canEdit
        intensityValue.text = if (saved == displayedIntensity) "$saved" else "$displayedIntensity · $saved saved"
    }

    private fun edit(transform: (DraftRecord) -> DraftRecord) {
        val before = draft ?: return
        val after = transform(before)
        if (after != before) onDraftChanged(after)
    }
}
