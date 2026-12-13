package dev.ayuislands.studio.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.ui.ColorPicker
import com.intellij.ui.ColorUtil
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.conflict.ConflictRegistry
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.WorkspacePanelView
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.SharedPreferences
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioSharedDraft
import dev.ayuislands.studio.session.StudioWorkspaceEditing
import dev.ayuislands.syntax.SyntaxOverlayLoader

/** Workspace and Plugins use the host's shared fields independently of profile selection. */
internal class StudioSharedSections(
    variant: AyuVariant,
    private val accepted: () -> SharedPreferences,
    private val work: () -> SessionWork,
    private val update: (SessionWork) -> Unit,
) {
    private val variantTag = variant.name.lowercase().replaceFirstChar(Char::uppercaseChar)
    private val workspace =
        StudioWorkspaceSection(
            stage = { edit -> stage(accepted().workspace, edit) },
            unlock = { LicenseChecker.requestLicense("Unlock workspace customization") },
        )
    private val plugins =
        StudioPluginsSection(
            stage = { edit -> stage(accepted().plugins, edit) },
            chooseCustom = ::chooseExternalAccent,
            openPlugin = { BrowserUtil.browse(it.url) },
            unlock = { LicenseChecker.requestLicense("Unlock plugin integrations") },
        )

    val content = listOf(workspace.content, plugins.content)

    fun system(): StudioFields = StudioSharedDraft.project(accepted().system, work().shared)

    fun stageSystem(edit: (StudioFields) -> List<SharedIntent.Field>) = stage(accepted().system, edit)

    fun syntaxColors(): StudioSyntaxColors {
        val current = accepted().plugins
        val draft = StudioSharedDraft.project(current, work().shared)
        val toggle = StudioPluginsToggle.IGNORE_SYNTAX_COLORS
        return StudioSyntaxColors(
            StudioPluginsEditing.settings(current).isEnabled(toggle),
            StudioPluginsEditing.settings(draft).isEnabled(toggle),
        )
    }

    fun render(
        view: StudioAccentView,
        isLicensed: Boolean,
        pendingBadges: List<String>,
    ) {
        val current = accepted()
        val pending = work().shared
        val workspaceFields = StudioSharedDraft.project(current.workspace, pending)
        val workspaceDraft = StudioWorkspaceEditing.settings(workspaceFields)
        workspace.render(
            workspaceFields,
            WorkspacePanelView(workspaceDraft, workspaceDraft, view.isEditable, isLicensed),
            StudioWorkspaceEditing.settings(current.workspace),
        )
        val loader = ApplicationManager.getApplication()?.getServiceIfCreated(SyntaxOverlayLoader::class.java)
        val ignore = prepareIgnoreSamples(variantTag, loader?.cachedBaselineForVariant(variantTag).orEmpty())
        plugins.render(
            StudioSharedDraft.project(current.plugins, pending),
            StudioPluginsAvailability(
                isLicensed,
                ConflictRegistry.isCodeGlanceProDetected(),
                ConflictRegistry.isIndentRainbowDetected(),
            ),
            view.isEditable,
            chromeBadgePending = "chrome-tint-external-themes" in pendingBadges,
            comparison =
                StudioPluginsComparison(
                    current.plugins,
                    pluginFacts(view, PreviewMode.CURRENT, ignore),
                    pluginFacts(view, PreviewMode.DRAFT, ignore),
                ),
        )
    }

    private fun stage(
        fields: StudioFields,
        edit: (StudioFields) -> List<SharedIntent.Field>,
    ) {
        val current = work()
        val updated = StudioSharedDraft.edit(fields, current.shared, edit)
        if (updated != current.shared) update(current.copy(shared = updated))
    }

    private fun pluginFacts(
        view: StudioAccentView,
        mode: PreviewMode,
        ignore: StudioIgnoreSamples,
    ): StudioPluginsPreviewFacts =
        StudioPluginsPreviewFacts(previewAccent(view, mode), view.variant, ignore.native, ignore.ayu)

    private fun chooseExternalAccent(before: AccentHex?): AccentHex? {
        val panel = plugins.content.component
        val chosen =
            ColorPicker.showDialog(
                panel.topLevelAncestor ?: panel,
                "Choose External Accent",
                before?.toColor(),
                false,
                emptyList(),
                false,
            )
        return chosen?.let { AccentHex.of("#${ColorUtil.toHex(it)}") }
    }
}
