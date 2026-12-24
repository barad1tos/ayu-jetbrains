package dev.ayuislands.studio.ui

import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.ActionLink
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.glow.GlowAnimation
import dev.ayuislands.glow.GlowPlacement
import dev.ayuislands.glow.GlowPreset
import dev.ayuislands.glow.GlowStyle
import dev.ayuislands.settings.GlowGroupPanel
import dev.ayuislands.settings.GlowPreview
import dev.ayuislands.settings.GlowSettings
import dev.ayuislands.settings.GlowVisibility
import dev.ayuislands.settings.PremiumFeatureGate
import dev.ayuislands.settings.WaveformControlBadges
import dev.ayuislands.settings.WaveformControlVisibility
import dev.ayuislands.settings.WaveformSettingsControls
import dev.ayuislands.settings.WaveformSettingsValue
import dev.ayuislands.settings.applyPremiumLock
import dev.ayuislands.settings.newFeatureBadgeLabel
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioGlowTarget
import dev.ayuislands.studio.model.StudioList
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSlider

internal class StudioGlowControls(
    private val onEdit: (StudioGlowEdit) -> Unit,
    private val onUnlock: () -> Unit,
    private val onBadgeSeen: (String) -> Unit,
) : JPanel(BorderLayout()) {
    private var settings = GlowSettings()
    private var rendering = false
    private val visibility = GlowVisibility()
    private val editing = AtomicBooleanProperty(false)
    private val editingEffects = AtomicBooleanProperty(false)
    private val locked = AtomicBooleanProperty(false)
    private val preset =
        StudioChoiceButtons(GlowPreset.entries, GlowPreset::displayName, wrap = true) { selected ->
            emit(StudioGlowEdit.Preset(selected))
        }
    private val editorPlacement =
        StudioChoiceButtons(GlowPlacement.entries, GlowPlacement::displayName) {
            emit(StudioGlowEdit.EditorPlacement(it))
        }
    private val toolPlacement =
        StudioChoiceButtons(GlowPlacement.entries, GlowPlacement::displayName) {
            emit(StudioGlowEdit.ToolWindowPlacement(it))
        }
    private val enable = JCheckBox("Enable glow")
    private val contour = GlowGroupPanel()
    private val badges = mutableMapOf<String, GlowBadge>()
    private val targets = mutableMapOf<StudioGlowTarget, JCheckBox>()
    private val style = ComboBox(GlowStyle.entries.map { it.displayName }.toTypedArray())
    private val animation = ComboBox(GlowAnimation.entries.map { it.displayName }.toTypedArray())
    private val intensity = JSlider(0, MAX_INTENSITY, GlowStyle.SOFT.defaultIntensity)
    private val width = JSlider(MIN_WIDTH, MAX_WIDTH, GlowStyle.SOFT.defaultWidth)
    private val intensityReadout = JLabel()
    private val widthReadout = JLabel()
    private val gate = PremiumFeatureGate("Glow", PRO_DESCRIPTION, "Unlock glow effects", isUnlocked = true)
    private val waveform =
        WaveformSettingsControls(
            initial = settings.waveformValue(),
            gate = gate,
            visibility = WaveformControlVisibility(visibility.waveform),
            badges =
                WaveformControlBadges(
                    attach = { row, id, isExposed -> row.badge(id, isExposed) },
                    acknowledge = { id -> if (!rendering && editingEffects.get()) onBadgeSeen(id) },
                ),
            onChange = ::editWaveform,
        )

    init {
        enable.addActionListener { emit(StudioGlowEdit.Enable(enable.isSelected)) }
        style.addActionListener {
            val selected = GlowStyle.entries.firstOrNull { option -> option.displayName == style.selectedItem }
            if (selected != null) emit(StudioGlowEdit.Style(selected))
        }
        animation.addActionListener {
            val selected = GlowAnimation.entries.firstOrNull { option -> option.displayName == animation.selectedItem }
            if (selected != null) emit(StudioGlowEdit.Animation(selected))
        }
        intensity.addChangeListener { emit(StudioGlowEdit.Intensity(intensity.value)) }
        width.addChangeListener { emit(StudioGlowEdit.Width(width.value)) }
        contour.add(panel { buildControls() }.apply { isOpaque = false }, BorderLayout.CENTER)
        add(contour, BorderLayout.CENTER)
    }

    fun render(
        draft: GlowSettings,
        editable: Boolean,
        licensed: Boolean,
        pendingBadges: List<String>,
    ) {
        rendering = true
        try {
            settings = draft
            locked.set(!licensed)
            editing.set(editable && licensed)
            editingEffects.set(editing.get() && draft.enabled)
            visibility.refresh(draft, licensed)
            enable.isSelected = draft.enabled
            preset.render(draft.preset, editingEffects.get())
            editorPlacement.render(draft.editorPlacement, editingEffects.get())
            toolPlacement.render(draft.toolWindowPlacement, editingEffects.get())
            style.selectedItem = draft.style.displayName
            animation.selectedItem = draft.animation.displayName
            val activeGate = gate.copy(isUnlocked = licensed)
            intensity.applyPremiumLock(activeGate, editingEffects.get())
            width.applyPremiumLock(activeGate, editingEffects.get())
            intensity.display(draft.intensity.getValue(draft.style), 0, MAX_INTENSITY, intensityReadout)
            width.display(draft.width.getValue(draft.style), MIN_WIDTH, MAX_WIDTH, widthReadout)
            for (target in targets.keys) {
                targets.getValue(target).isSelected = draft.islandToggles.getValue(target.islandId)
            }
            waveform.refresh(draft.waveformValue())
            waveform.setEnabled(editingEffects.get())
            for (id in badges.keys) badges.getValue(id).cell.visible(id in pendingBadges)
        } finally {
            rendering = false
        }
    }

    fun preview(value: GlowPreview) {
        contour.updatePreview(value)
    }

    fun visibleBadges(): Set<String> = badges.filterValues { it.isExposed() }.keys

    private fun Panel.buildControls() {
        row { comment(PRO_DESCRIPTION) }.visibleIf(locked)
        row { action("Unlock Pro") { if (locked.get()) onUnlock() } }.visibleIf(locked)
        row {
            cell(enable).enabledIf(editing)
            action("Reset defaults") { emit(StudioGlowEdit.Reset) }.enabledIf(editing)
        }
        group("Style") {
            waveform.build(this)
            preset.describeGroup("Preset")
            row("Preset") {
                cell(preset).resizableColumn().align(AlignX.FILL)
            }.visibleIf(visibility.solidShape)
            row("Style") { cell(style) }.visibleIf(visibility.solidControls).enabledIf(editingEffects)
            buildSlider("Intensity", intensity, intensityReadout, INTENSITY_TICK)
            buildSlider("Width (px)", width, widthReadout, WIDTH_TICK)
            row("Animation") { cell(animation) }.visibleIf(visibility.solidControls).enabledIf(editingEffects)
        }
        buildPlacement()
        buildTargets()
    }

    private fun Panel.buildSlider(
        title: String,
        slider: JSlider,
        readout: JLabel,
        tick: Int,
    ) {
        slider.majorTickSpacing = tick
        slider.paintTicks = true
        row(title) {
            cell(slider).resizableColumn().align(Align.FILL)
            cell(readout)
        }.visibleIf(visibility.solidControls).enabledIf(editingEffects)
    }

    private fun Panel.buildPlacement() {
        group("Placement") {
            row { cell(placementFields()).resizableColumn().align(Align.FILL) }
            row { comment("Island glows the full frame; Side edges glows only the left and right strips.") }
        }.visibleIf(visibility.solidShape)
    }

    private fun placementFields(): JPanel {
        val editorLabel = JLabel("Editor placement").apply { labelFor = editorPlacement }
        val toolLabel = JLabel("Tool window placement").apply { labelFor = toolPlacement }
        editorPlacement.describeGroup(editorLabel.text)
        toolPlacement.describeGroup(toolLabel.text)
        val editorTitle =
            panel {
                row {
                    cell(editorLabel)
                    badge("glow-placement", visibility.solidShape::get)
                }
            }.apply { isOpaque = false }
        return PlacementFields().apply {
            isOpaque = false
            add(editorTitle)
            add(editorPlacement)
            add(toolLabel)
            add(toolPlacement)
        }
    }

    private class PlacementFields : JPanel(StudioResponsiveLayout(inlineRowGap = 0)) {
        // The DSL takes the larger of the minimum and preferred heights, even when the labels fit inline.
        override fun getMinimumSize(): Dimension = Dimension(super.getMinimumSize().width, preferredSize.height)
    }

    private fun Panel.buildTargets() {
        collapsibleGroup("Targets") {
            row {
                action("Enable all") { setTargets(true) }
                action("Disable all") { setTargets(false) }
            }.enabledIf(editingEffects)
            row { comment("Waveform runs the full island perimeter.") }.visibleIf(visibility.waveform)
            threeColumnsRow({ label("Workspace").bold() }, { label("Output").bold() }, { label("VCS").bold() })
            threeColumnsRow({
                target(StudioGlowTarget.EDITOR)
            }, { target(StudioGlowTarget.TERMINAL) }, { target(StudioGlowTarget.GIT) })
            threeColumnsRow({
                target(StudioGlowTarget.PROJECT)
            }, { target(StudioGlowTarget.RUN) }, { target(StudioGlowTarget.SERVICES) })
            threeColumnsRow({}, { target(StudioGlowTarget.DEBUG) }, {})
        }.visibleIf(visibility.targets)
    }

    private fun Row.target(target: StudioGlowTarget) {
        val checkbox = JCheckBox(target.islandId)
        checkbox.addActionListener {
            emit(StudioGlowEdit.Targets(StudioList(listOf(target)), checkbox.isSelected))
        }
        targets[target] = checkbox
        cell(checkbox).enabledIf(editingEffects)
    }

    private fun setTargets(enabled: Boolean) {
        emit(StudioGlowEdit.Targets(StudioList(targets.keys), enabled))
    }

    private fun Row.badge(
        id: String,
        isExposed: () -> Boolean,
    ) {
        badges[id] = GlowBadge(cell(newFeatureBadgeLabel(pending = false)).visible(false), isExposed)
    }

    private data class GlowBadge(
        val cell: Cell<JLabel>,
        val isExposed: () -> Boolean,
    )

    private fun editWaveform(value: WaveformSettingsValue) {
        val edit =
            with(settings.waveformValue()) {
                when {
                    value.shape != shape -> StudioGlowEdit.Shape(value.shape)
                    value.movement != movement -> StudioGlowEdit.Movement(value.movement)
                    value.baseline != baseline -> StudioGlowEdit.Baseline(value.baseline)
                    value.traceDensity != traceDensity -> StudioGlowEdit.TraceDensity(value.traceDensity)
                    value.traceLength != traceLength -> StudioGlowEdit.TraceLength(value.traceLength)
                    value.amplitude != amplitude -> StudioGlowEdit.Amplitude(value.amplitude)
                    value.intensity != intensity -> StudioGlowEdit.WaveformIntensity(value.intensity)
                    value.loopSeconds.toRawBits() != loopSeconds.toRawBits() ->
                        StudioGlowEdit.LoopSeconds(value.loopSeconds)
                    else -> return
                }
            }
        emit(edit)
    }

    private fun emit(edit: StudioGlowEdit) {
        if (rendering) return
        val permitted =
            when (edit) {
                is StudioGlowEdit.Enable, StudioGlowEdit.Reset -> editing.get()
                else -> editingEffects.get()
            }
        if (permitted) onEdit(edit)
    }

    private companion object {
        const val PRO_DESCRIPTION = "Glow is a Pro feature. Preview styles and waveform effects here."
        const val MAX_INTENSITY = 100
        const val MIN_WIDTH = 2
        const val MAX_WIDTH = 16
        const val INTENSITY_TICK = 25
        const val WIDTH_TICK = 2
    }
}

private fun JSlider.display(
    current: Int,
    minimum: Int,
    maximum: Int,
    readout: JLabel,
) {
    this.minimum = minOf(minimum, current)
    this.maximum = maxOf(maximum, current)
    value = current
    readout.text = current.toString()
}

private fun Row.action(
    title: String,
    perform: () -> Unit,
): Cell<ActionLink> = link(title) { perform() }.applyToComponent { autoHideOnDisable = false }
