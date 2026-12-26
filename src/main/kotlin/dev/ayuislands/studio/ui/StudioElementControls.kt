package dev.ayuislands.studio.ui

import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.openapi.observable.properties.AtomicProperty
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.SegmentedButton
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.AccentGroup
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.conflict.ConflictRegistry
import dev.ayuislands.accent.conflict.ConflictType
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioElementEditing
import dev.ayuislands.studio.session.StudioElementSettings
import dev.ayuislands.studio.session.StudioGlowProjection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

internal data class StudioElementContext(
    val isIslandsUi: () -> Boolean = { AyuVariant.isIslandsUi() },
    val blockedElements: () -> Map<AccentElementId, String> = {
        ConflictRegistry
            .detectConflicts()
            .filter { it.type == ConflictType.BLOCK }
            .flatMap { conflict -> with(conflict) { affectedElements.map { it to pluginDisplayName } } }
            .toMap()
    },
)

/** Accent Elements controls stage changes and update the existing isolated sample. */
internal class StudioElementControls(
    disclosure: StudioDisclosureBinding,
    private val blockedElements: Map<AccentElementId, String>,
    private val onDraftChanged: (DraftRecord) -> Unit,
    private val highlight: (AccentElementId?) -> Unit,
) {
    private val locked = AtomicBooleanProperty(false)
    private val editable = AtomicBooleanProperty(false)
    private var rendering = false
    private var draft: DraftRecord? = null
    private val toggles = StudioElementEditing.elements.associateWith(::elementCheckbox)
    private val modeSelection = AtomicProperty<GlowTabMode?>(null)
    private val heightSelection = AtomicProperty<Int?>(null)
    private val heightReadout = JBLabel()
    private val syncGlow =
        JBCheckBox("Sync with glow width").apply {
            addActionListener {
                if (isEnabled) edit { current -> StudioElementEditing.syncGlowWidth(current, isSelected) }
            }
        }
    private val bracketScope =
        JBCheckBox("Highlight bracket scope on gutter").apply {
            addActionListener {
                if (isEnabled) edit { current -> StudioElementEditing.showBracketScope(current, isSelected) }
            }
        }
    private val notice = JBLabel()
    private lateinit var group: CollapsibleRow
    private lateinit var noticeRow: Row
    private lateinit var modeRow: Row
    private lateinit var heightRow: Row
    private lateinit var syncRow: Row
    private lateinit var tabMode: SegmentedButton<GlowTabMode?>
    private lateinit var thickness: SegmentedButton<Int?>

    val component =
        panel {
            group =
                collapsibleGroup(StudioDisclosure.ACCENT_ELEMENTS.title) {
                    row { comment("Accent elements are a Pro feature.") }.visibleIf(locked)
                    row {
                        link("Unlock accent elements") { LicenseChecker.requestLicense("Unlock accent elements") }
                    }.visibleIf(locked)
                    row { label("Per-element toggles").bold() }
                    twoColumnsRow(
                        { panel { buildToggles(AccentGroup.VISUAL, "Visual") } },
                        { panel { buildToggles(AccentGroup.INTERACTIVE, "Interactive") } },
                    )
                    row {
                        link("Enable all") { selectAll(enabled = true) }
                        link("Disable all") { selectAll(enabled = false) }
                    }.enabledIf(editable)
                    separator()
                    row { label("Tab underline").bold() }
                    buildTabControls()
                    separator()
                    row { label("Bracket scope").bold() }
                    row { cell(bracketScope) }
                }.apply {
                    expanded = disclosure.initial
                    addExpandedListener { expanded ->
                        if (!rendering) disclosure.save(expanded, ::renderSave)
                    }
                }
            noticeRow = row { cell(notice) }.visible(false)
        }

    init {
        modeSelection.afterChange { selected ->
            if (!rendering && editable.get() && selected != null) {
                edit { StudioElementEditing.selectTabMode(it, selected) }
            }
        }
        heightSelection.afterChange { selected ->
            if (!rendering && editable.get() && selected != null) {
                edit { StudioElementEditing.setUnderlineHeight(it, selected) }
            }
        }
    }

    fun render(
        selected: DraftRecord,
        isIslandsUi: Boolean,
        isEditable: Boolean,
        isLicensed: Boolean,
    ) {
        draft = selected
        val settings = StudioElementEditing.settings(selected.appearance)
        val glowWidth = StudioGlowProjection.settings(selected.appearance).run { if (enabled) width[style] else null }
        val allowed = isEditable && isLicensed
        locked.set(!isLicensed)
        editable.set(allowed)
        for (id in toggles.keys) {
            val checkbox = toggles.getValue(id)
            checkbox.isSelected = settings.toggles.getValue(id)
            checkbox.isEnabled = allowed && id !in blockedElements
        }
        bracketScope.isSelected = settings.bracketScope
        bracketScope.isEnabled = allowed
        renderTabControls(settings, isIslandsUi, glowWidth, isLicensed)
    }

    private fun elementCheckbox(id: AccentElementId): JBCheckBox =
        JBCheckBox(id.displayName).apply {
            addActionListener {
                if (isEnabled) edit { current -> StudioElementEditing.select(current, id, isSelected) }
            }
            addMouseListener(
                object : MouseAdapter() {
                    override fun mouseEntered(event: MouseEvent) = highlight(id)

                    override fun mouseExited(event: MouseEvent) = highlight(null)
                },
            )
        }

    private fun Panel.buildToggles(
        kind: AccentGroup,
        title: String,
    ) {
        row { label(title).bold() }
        for (id in toggles.keys) {
            if (id.group != kind) continue
            row { cell(toggles.getValue(id)) }
            blockedElements[id]?.let { plugin -> row { comment("Managed by $plugin") } }
        }
    }

    private fun Panel.buildTabControls() {
        modeRow =
            row("Tab accent style") {
                tabMode =
                    segmentedButton<GlowTabMode?>(GlowTabMode.entries) { text = it?.displayName.orEmpty() }
                        .bind(modeSelection)
            }
        heightRow =
            row("Underline thickness") {
                thickness = segmentedButton<Int?>(HEIGHTS) { text = "${it}px" }.bind(heightSelection)
                cell(heightReadout)
            }
        syncRow = row { cell(syncGlow) }
    }

    private fun renderTabControls(
        settings: StudioElementSettings,
        isIslandsUi: Boolean,
        glowWidth: Int?,
        isLicensed: Boolean,
    ) {
        rendering = true
        try {
            val showGeometry = !isIslandsUi && (settings.tabMode != GlowTabMode.OFF || !isLicensed)
            val linkedHeight = glowWidth.takeIf { settings.syncGlowWidth }
            val effectiveHeight = linkedHeight ?: settings.underlineHeight
            modeSelection.set(settings.tabMode)
            heightSelection.set(effectiveHeight.takeIf { it in HEIGHTS })
            heightReadout.text =
                if (linkedHeight != null) "$effectiveHeight px from Glow" else "$effectiveHeight px saved"
            heightReadout.isVisible = effectiveHeight !in HEIGHTS
            modeRow.visible(isIslandsUi)
            heightRow.visible(showGeometry)
            syncRow.visible(showGeometry)
            tabMode.enabled(editable.get())
            thickness.enabled(editable.get() && !settings.syncGlowWidth)
            syncGlow.isSelected = settings.syncGlowWidth
            syncGlow.isEnabled = editable.get() && glowWidth != null
            syncGlow.toolTipText = if (glowWidth == null) "Enable glow to sync" else null
        } finally {
            rendering = false
        }
    }

    private fun selectAll(enabled: Boolean) {
        if (!editable.get()) return
        edit { before ->
            StudioElementEditing.elements
                .filterNot { it in blockedElements }
                .fold(before) { current, element -> StudioElementEditing.select(current, element, enabled) }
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
        val HEIGHTS = listOf(2, 4, 6, 8)
    }
}
