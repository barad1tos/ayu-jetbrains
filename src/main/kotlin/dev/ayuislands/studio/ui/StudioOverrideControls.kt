package dev.ayuislands.studio.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.CollapsibleRow
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.SystemAccentProvider
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.mappings.MappingPrompts
import dev.ayuislands.settings.mappings.MappingTableActions
import dev.ayuislands.settings.mappings.decorateMappingTable
import dev.ayuislands.settings.newFeatureBadgeLabel
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinRow
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import java.awt.CardLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Rectangle
import java.io.File
import javax.swing.ButtonGroup
import javax.swing.JPanel
import javax.swing.JRadioButton
import javax.swing.SwingUtilities

internal data class StudioOverrideContext(
    val project: Project?,
    val prompts: MappingPrompts = MappingPrompts(),
    val isLicensed: () -> Boolean = LicenseChecker::isLicensedOrGrace,
    val unlock: () -> Unit = { LicenseChecker.requestLicense("Unlock accent overrides") },
    val readSystemAccent: () -> String? = SystemAccentProvider::resolve,
)

internal data class StudioGlobalAccent(
    val stored: AccentHex,
    val followsSystem: Boolean,
    val retained: AccentHex? = null,
)

internal data class StudioOverrideView(
    val mappings: StudioMappingsSnapshot,
    val acceptedAccent: StudioGlobalAccent,
    val draftAccent: StudioGlobalAccent,
    val projectIconAccent: Boolean,
    val editable: Boolean,
)

internal class StudioOverrideControls(
    private val context: StudioOverrideContext,
    disclosure: StudioDisclosureBinding,
    private val edit: (StudioOverrideEdit) -> Unit,
    setProjectIconAccent: (Boolean) -> Unit,
    private val revealSettings: () -> Unit,
    private val onExpanded: () -> Unit,
) : AutoCloseable {
    private val tables = StudioPinKind.entries.associateWith(::StudioPinTable)
    private val projects = JRadioButton("Projects", true)
    private val projectKey =
        context.project?.takeUnless { it.isDefault || it.isDisposed }?.let(AccentResolver::projectKey)
    private val locked = AtomicBooleanProperty(false)
    private val notice = JBLabel()
    private val projectIconBadge = newFeatureBadgeLabel(pending = false)
    private lateinit var group: CollapsibleRow
    private lateinit var noticeRow: Row
    private var updatingExpansion = false
    private var showingSource = false
    private var view: StudioOverrideView? = null
    val source = StudioAccentSource(::revealSource)
    private val projectDetails =
        projectKey?.let { key ->
            StudioProjectAccentControls(
                requireNotNull(context.project),
                key,
                context.isLicensed,
                { view },
                ::resolveAccent,
                edit,
                source,
            )
        }
    private val projectIcon =
        JBCheckBox("Automatically pin an accent from the project icon").apply {
            addActionListener { if (canEdit()) setProjectIconAccent(isSelected) }
        }
    private val cards =
        JPanel(CardLayout()).apply {
            minimumSize = Dimension(0, 0)
            for (kind in tables.keys) {
                val table = tables.getValue(kind)
                add(decorateMappingTable(table, actions(kind, table)), kind.name)
            }
        }
    private val selectors = tableSelector()

    val component =
        panel {
            group =
                collapsibleGroup("Overrides") {
                    row { comment("Project pins take precedence over language pins and the global accent.") }
                    row { comment("Accent overrides are a Pro feature.") }.visibleIf(locked)
                    row { link("Unlock") { context.unlock() } }.visibleIf(locked)
                    row { cell(selectors) }
                    row { cell(cards).resizableColumn().align(Align.FILL) }
                    projectDetails?.let { details ->
                        row { cell(details.component).resizableColumn().align(Align.FILL) }
                    }
                    row {
                        cell(projectIcon).comment("Projects without a pin use .idea/icon.png when they open.")
                        cell(projectIconBadge)
                    }
                }.apply {
                    expanded = disclosure.initial
                    addExpandedListener { expanded ->
                        if (!updatingExpansion) {
                            showingSource = false
                            disclosure.save(expanded, ::renderSave)
                            if (expanded) onExpanded()
                        }
                    }
                }
            noticeRow = row { cell(notice) }.visible(false)
        }

    val isExpanded: Boolean
        get() = group.expanded

    fun render(
        next: StudioOverrideView,
        iconBadgePending: Boolean,
    ) {
        view = next
        projectIconBadge.isVisible = iconBadgePending
        locked.set(!context.isLicensed())
        for (kind in tables.keys) tables.getValue(kind).render(next.mappings.rows(kind))
        if (projectDetails == null) source.render(null, null, next.draftAccent) else projectDetails.refresh()
        projectIcon.isSelected = next.projectIconAccent
        projectIcon.isEnabled = canEdit()
    }

    override fun close() {
        projectDetails?.close()
    }

    private fun revealSource() {
        showingSource = true
        revealSettings()
        if (!group.expanded) {
            setExpandedWithoutSaving(true)
            onExpanded()
        }
        val projectTable = tables.getValue(StudioPinKind.PROJECT)
        val selectProject =
            projectKey != null &&
                context.project?.isDisposed == false &&
                canEdit() &&
                view?.mappings?.projectAccent(projectKey) != null
        if (selectProject) {
            if (!projects.isSelected) projects.doClick(0)
            projectTable.selectKey(projectKey)
        }
        SwingUtilities.invokeLater {
            if (!group.expanded) return@invokeLater
            if (selectProject && projects.isSelected && projectTable.selectedRow >= 0) {
                // The table and the entire Accent page have separate viewports.
                val cell = projectTable.getCellRect(projectTable.selectedRow, 0, true)
                projectTable.scrollRectToVisible(cell)
                cards.scrollRectToVisible(SwingUtilities.convertRectangle(projectTable, cell, cards))
                projectTable.requestFocusInWindow()
                return@invokeLater
            }
            val destination =
                projectDetails?.component
                    ?: selectors.components.filterIsInstance<JRadioButton>().first { it.isSelected }
            destination.scrollRectToVisible(Rectangle(0, 0, destination.width, destination.height))
            destination.requestFocusInWindow()
        }
    }

    private fun tableSelector(): JPanel =
        JPanel(FlowLayout(FlowLayout.LEADING, 0, 0)).apply {
            isOpaque = false
            val choices = ButtonGroup()
            for (kind in StudioPinKind.entries) {
                val button = if (kind == StudioPinKind.PROJECT) projects else JRadioButton("Languages")
                choices.add(button)
                button.addActionListener { (cards.layout as CardLayout).show(cards, kind.name) }
                add(button)
            }
        }

    private fun actions(
        kind: StudioPinKind,
        table: StudioPinTable,
    ): MappingTableActions =
        MappingTableActions(
            add = { addPin(kind, table) },
            edit = { table.selectedPin()?.let { recolor(kind, it) } },
            remove = { table.selectedPin()?.let { submit(StudioOverrideEdit.Remove(kind, it.key)) } },
            addEnabled = ::canEdit,
            editEnabled = { canEdit() && table.selectedPin() != null },
            removeEnabled = { canEdit() && table.selectedPin() != null },
            extraActions = if (kind == StudioPinKind.PROJECT) listOf(pinCurrentAction(table)) else emptyList(),
        )

    private fun addPin(
        kind: StudioPinKind,
        table: StudioPinTable,
    ) {
        if (!canEdit()) return
        val excluded = requireNotNull(view).mappings.keys(kind)
        val project = context.project?.takeUnless { it.isDisposed }
        val key =
            when (kind) {
                StudioPinKind.PROJECT -> {
                    with(context.prompts.projectMapping(project, excluded) ?: return) {
                        val color = AccentHex.of(hex) ?: return
                        submit(StudioOverrideEdit.PutProject(canonicalPath, displayName, color))
                        canonicalPath
                    }
                }
                StudioPinKind.LANGUAGE -> {
                    with(context.prompts.languageMapping(project, excluded) ?: return) {
                        val color = AccentHex.of(hex) ?: return
                        submit(StudioOverrideEdit.Put(kind, languageId, color))
                        languageId
                    }
                }
            }
        table.selectKey(key)
    }

    private fun recolor(
        kind: StudioPinKind,
        pin: StudioPinRow,
    ) {
        if (!canEdit()) return
        val project = context.project?.takeUnless { it.isDisposed }
        val color = AccentHex.of(context.prompts.accentHex(project, pin.color, pin.name ?: pin.key)) ?: return
        submit(StudioOverrideEdit.Put(kind, pin.key, color))
    }

    private fun pinCurrentAction(table: StudioPinTable): AnAction =
        object : AnAction(
            "Pin Current Project",
            "Add the current project with the global accent",
            AllIcons.Actions.PinTab,
        ) {
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

            override fun update(event: AnActionEvent) {
                event.presentation.isVisible = context.isLicensed() && view != null
                event.presentation.isEnabled = enabledProjectKey() != null
            }

            override fun actionPerformed(event: AnActionEvent) {
                val key = enabledProjectKey() ?: return
                val name = requireNotNull(context.project).name.ifBlank { File(key).name }
                val accent = resolveAccent(requireNotNull(view).acceptedAccent)
                submit(StudioOverrideEdit.PutProject(key, name, accent))
                table.selectKey(key)
            }
        }

    private fun enabledProjectKey(): String? {
        if (!canEdit() || context.project?.isDisposed != false) return null
        val mappings = requireNotNull(view).mappings
        return projectKey?.takeUnless { key -> mappings.projectAccent(key) != null }
    }

    private fun resolveAccent(accent: StudioGlobalAccent): AccentHex {
        val systemAccent = if (accent.followsSystem) AccentHex.of(context.readSystemAccent()) else null
        return systemAccent ?: accent.stored
    }

    private fun canEdit(): Boolean = view?.editable == true && context.isLicensed()

    private fun submit(change: StudioOverrideEdit) {
        if (canEdit()) edit(change)
    }

    private fun renderSave(
        message: String?,
        restore: Boolean?,
    ) {
        notice.text = message.orEmpty()
        noticeRow.visible(message != null)
        if (restore != null && !showingSource) setExpandedWithoutSaving(restore)
    }

    private fun setExpandedWithoutSaving(expanded: Boolean) {
        updatingExpansion = true
        try {
            group.expanded = expanded
        } finally {
            updatingExpansion = false
        }
    }
}
