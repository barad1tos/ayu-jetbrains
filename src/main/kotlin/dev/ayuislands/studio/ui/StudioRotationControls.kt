package dev.ayuislands.studio.ui

import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.rotation.AccentRotationMode
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioRotationEditing

/** Shared toolbar visibility and profile rotation choices in the Accent tab. */
internal class StudioRotationControls(
    disclosure: StudioDisclosureBinding,
    setWidgetVisible: (Boolean) -> Unit,
    private val onDraftChanged: (DraftRecord) -> Unit,
) {
    private val locked = AtomicBooleanProperty(false)
    private var rendering = false
    private var draft: DraftRecord? = null
    private val widget =
        JBCheckBox("Show quick-switcher widget in main toolbar").apply {
            addActionListener { if (isEnabled) setWidgetVisible(isSelected) }
        }
    private val rotate =
        JBCheckBox("Enable accent rotation").apply {
            addActionListener {
                if (isEnabled) edit { current -> StudioRotationEditing.setEnabled(current, isSelected) }
            }
        }
    private val mode = ComboBox(MODES.values.toTypedArray())
    private val interval = ComboBox(INTERVALS.map { if (it == 1) "1 hour" else "$it hours" }.toTypedArray())
    private val paused = JBLabel("Paused while following system accent")
    private val notice = JBLabel()
    private lateinit var modeRow: Row
    private lateinit var intervalRow: Row
    private lateinit var pauseRow: Row
    private lateinit var noticeRow: Row
    private lateinit var group: CollapsibleRow

    val component =
        panel {
            collapsibleGroup("Quick Switcher") {
                row { cell(widget) }
            }
            group =
                collapsibleGroup(StudioDisclosure.ACCENT_ROTATION.title) {
                    row { comment("Accent rotation is a Pro feature.") }.visibleIf(locked)
                    row { link("Unlock accent rotation") { LicenseChecker.requestLicense("Unlock accent rotation") } }
                        .visibleIf(locked)
                    row { cell(rotate) }
                    pauseRow = row { cell(paused) }.visible(false)
                    modeRow = row("Mode:") { cell(mode) }
                    intervalRow = row("Interval:") { cell(interval) }
                }.apply {
                    expanded = disclosure.initial
                    addExpandedListener { expanded ->
                        if (!rendering) disclosure.save(expanded, ::renderSave)
                    }
                }
            noticeRow = row { cell(notice) }.visible(false)
        }

    init {
        mode.addActionListener {
            val selected = MODES.keys.elementAtOrNull(mode.selectedIndex)
            if (!rendering && mode.isEnabled && selected != null) {
                edit { current -> StudioRotationEditing.setMode(current, selected) }
            }
        }
        interval.addActionListener {
            val selected = INTERVALS.getOrNull(interval.selectedIndex)
            if (!rendering && interval.isEnabled && selected != null) {
                edit { current -> StudioRotationEditing.setInterval(current, selected) }
            }
        }
    }

    fun render(
        widgetVisible: Boolean,
        selected: DraftRecord,
        policy: SystemAccentPolicy,
        editable: Boolean,
        licensed: Boolean,
    ) {
        draft = selected
        val preferences = StudioAccentPolicy.rotationPreferences(selected.appearance, policy)
        rendering = true
        try {
            widget.isSelected = widgetVisible
            widget.isEnabled = editable
            locked.set(!licensed)
            with(preferences) {
                rotate.isSelected = intent.enabled
                rotate.isEnabled = editable && licensed
                mode.selectedItem = MODES.getValue(AccentRotationMode.fromName(intent.modeRaw))
                interval.selectedIndex = INTERVALS.indexOf(intent.intervalHoursRaw).coerceAtLeast(0)
                mode.isEnabled = rotate.isEnabled && intent.enabled
                interval.isEnabled = mode.isEnabled
                modeRow.visible(intent.enabled || !licensed)
                intervalRow.visible(intent.enabled || !licensed)
                pauseRow.visible(intent.enabled && followsSystem)
            }
        } finally {
            rendering = false
        }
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
            rendering = true
            try {
                group.expanded = restore
            } finally {
                rendering = false
            }
        }
    }

    private companion object {
        val MODES = mapOf(AccentRotationMode.PRESET to "Preset cycle", AccentRotationMode.RANDOM to "Random color")
        val INTERVALS = listOf(1, 3, 6, 12, 24)
    }
}
