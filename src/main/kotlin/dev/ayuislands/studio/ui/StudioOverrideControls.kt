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
import java.io.File
import javax.swing.ButtonGroup
import javax.swing.JPanel
import javax.swing.JRadioButton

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
    onExpanded: () -> Unit,
) : AutoCloseable {
    private val tables = StudioPinKind.entries.associateWith(::StudioPinTable)
    private val projectKey =
        context.project?.takeUnless { it.isDefault || it.isDisposed }?.let(AccentResolver::projectKey)
    private val locked = AtomicBooleanProperty(false)
    private val notice = JBLabel()
    private val projectIconBadge = newFeatureBadgeLabel(pending = false)
    private lateinit var group: CollapsibleRow
    private lateinit var noticeRow: Row
    private var restoring = false
    private var view: StudioOverrideView? = null
    private val projectDetails =
        projectKey?.let { key ->
            StudioProjectAccentControls(
                requireNotNull(context.project),
                key,
                context.isLicensed,
                { view },
                ::resolveAccent,
                edit,
            )
        }
    private val projectIcon =
        JBCheckBox("Automatically pin an accent from the project icon").apply {
            addActionListener { if (canEdit()) setProjectIconAccent(isSelected) }
        }
    private val cards =
        JPanel(CardLayout()).apply {
            minimumSize = Dimension(0, 0)
            tables.forEach { (kind, table) -> add(decorateMappingTable(table, actions(kind, table)), kind.name) }
        }

    val component =
        panel {
            group =
                collapsibleGroup("Overrides") {
                    row { comment("Project pins take precedence over language pins and the global accent.") }
                    row { comment("Accent overrides are a Pro feature.") }.visibleIf(locked)
                    row { link("Unlock") { context.unlock() } }.visibleIf(locked)
                    row { cell(tableSelector()) }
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
                        if (!restoring) {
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
        tables.forEach { (kind, table) -> table.render(next.mappings.rows(kind)) }
        projectDetails?.refresh()
        projectIcon.isSelected = next.projectIconAccent
        projectIcon.isEnabled = canEdit()
    }

    override fun close() {
        projectDetails?.close()
    }

    private fun tableSelector(): JPanel =
        JPanel(FlowLayout(FlowLayout.LEADING, 0, 0)).apply {
            isOpaque = false
            val choices = ButtonGroup()
            for (kind in StudioPinKind.entries) {
                val project = kind == StudioPinKind.PROJECT
                val button = JRadioButton(if (project) "Projects" else "Languages", project)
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
                    val pin = context.prompts.projectMapping(project, excluded) ?: return
                    val color = AccentHex.of(pin.hex) ?: return
                    submit(StudioOverrideEdit.PutProject(pin.canonicalPath, pin.displayName, color))
                    pin.canonicalPath
                }
                StudioPinKind.LANGUAGE -> {
                    val pin = context.prompts.languageMapping(project, excluded) ?: return
                    val color = AccentHex.of(pin.hex) ?: return
                    submit(StudioOverrideEdit.Put(kind, pin.languageId, color))
                    pin.languageId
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
        if (restore != null) {
            restoring = true
            try {
                group.expanded = restore
            } finally {
                restoring = false
            }
        }
    }
}
