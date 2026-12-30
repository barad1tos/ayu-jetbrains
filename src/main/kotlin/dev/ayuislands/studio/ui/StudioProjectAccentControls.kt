package dev.ayuislands.studio.ui

import com.intellij.openapi.project.Project
import dev.ayuislands.accent.AccentDetectorLookup
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentHexPolicy
import dev.ayuislands.accent.AccentResolutionChainBuilder
import dev.ayuislands.accent.AccentResolutionRequest
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.ProjectLanguageDetectionListener
import dev.ayuislands.accent.ProjectLanguageDetector
import dev.ayuislands.settings.mappings.ProjectLanguageResolutionPanel
import dev.ayuislands.studio.model.StudioOverrideEdit

internal class StudioProjectAccentControls(
    private val project: Project,
    private val projectKey: String,
    private val isLicensed: () -> Boolean,
    private val readView: () -> StudioOverrideView?,
    private val resolveAccent: (StudioGlobalAccent) -> AccentHex,
    private val edit: (StudioOverrideEdit) -> Unit,
    private val source: StudioAccentSource,
) : AutoCloseable {
    val component =
        ProjectLanguageResolutionPanel(
            currentAccentHex = ::currentAccentHex,
            onSetFallback = { hex ->
                AccentHex.of(hex)?.let { submit(StudioOverrideEdit.FallbackAccent(projectKey, it)) }
            },
            onSetForcedLanguage = { id -> submit(StudioOverrideEdit.ForceLanguage(projectKey, id)) },
            onClearForcedLanguage = { submit(StudioOverrideEdit.ForceLanguage(projectKey, null)) },
            onClearFallback = { submit(StudioOverrideEdit.FallbackAccent(projectKey, null)) },
            onRescan = { ProjectLanguageDetector.rescan(project) },
            canRescanNow = ::canAct,
        ).apply {
            isFocusable = true
            accessibleContext.accessibleName = "Accent source"
        }

    private val connection =
        project.messageBus.connect().apply {
            subscribe(
                ProjectLanguageDetectionListener.TOPIC,
                ProjectLanguageDetectionListener { refresh() },
            )
        }

    fun refresh() {
        readView()?.let(::refresh)
    }

    private fun refresh(view: StudioOverrideView) {
        if (project.isDisposed) {
            source.render(null, null, view.draftAccent)
            return
        }
        val licensed = isLicensed()
        val canEdit = licensed && view.editable
        val mappings = view.mappings
        val lookup = AccentDetectorLookup.SnapshotLookup(shouldReadFallbackEarly = true)
        val request = AccentResolutionRequest(mappings, lookup, AccentHexPolicy.RAW, isLicensed = { licensed })
        val winner = AccentResolutionChainBuilder.overrideWinner(project, request)
        source.render(project.name, winner, view.draftAccent)
        val pinned = mappings.projectAccent(projectKey)
        component.refresh(
            ProjectLanguageResolutionPanel.State(
                verdict = lookup.snapshotVerdict(project),
                forcedLanguageId = mappings.forcedLanguageId(projectKey),
                fallbackHex = mappings.projectFallbackAccent(projectKey),
                activeSource = winner?.source ?: AccentResolver.Source.GLOBAL,
                canMutate = canEdit,
                canRescan = canEdit,
                canSetFallbackToCurrentAccent = canEdit && (pinned == null || AccentHex.of(pinned) != null),
                hasForcedLanguageEntry = mappings.hasForcedLanguageEntry(projectKey),
            ),
        )
    }

    override fun close() = connection.disconnect()

    private fun canAct(): Boolean = !project.isDisposed && readView()?.editable == true && isLicensed()

    private fun submit(change: StudioOverrideEdit) {
        if (canAct()) edit(change)
    }

    private fun currentAccentHex(): String? =
        readView()?.run {
            val pinned = mappings.projectAccent(projectKey)
            if (pinned == null) resolveAccent(draftAccent).value else AccentHex.of(pinned)?.value
        }
}
