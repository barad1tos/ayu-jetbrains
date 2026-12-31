package dev.ayuislands.studio.ui

import com.intellij.openapi.project.Project
import dev.ayuislands.accent.AccentDetectorLookup
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentHexPolicy
import dev.ayuislands.accent.AccentMappingsView
import dev.ayuislands.accent.AccentResolutionChainBuilder
import dev.ayuislands.accent.AccentResolutionRequest
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.ProjectLanguageDetectionListener
import dev.ayuislands.accent.ProjectLanguageDetector
import dev.ayuislands.accent.ProjectLanguageVerdict
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.settings.mappings.ProjectLanguageResolutionPanel
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind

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
        val winner = AccentResolutionChainBuilder.overrideWinner(project, request, projectKey)
        if (canEdit && winner?.source == AccentResolver.Source.PROJECT_OVERRIDE) {
            val next = resolveAfterRemoval(view, lookup)
            source.render(project.name, winner, view.draftAccent, next) { releasePin(next) }
        } else {
            source.render(project.name, winner, view.draftAccent)
        }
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

    /** Ask the same ladder with just this project's pin absent, before the panel reads the detector for display. */
    private fun resolveAfterRemoval(
        view: StudioOverrideView,
        lookup: AccentDetectorLookup.SnapshotLookup,
    ): ResolvedAccent? {
        val removedKey = projectKey
        val remaining =
            object : AccentMappingsView by view.mappings {
                override fun projectAccent(projectKey: String): String? =
                    if (projectKey == removedKey) null else view.mappings.projectAccent(projectKey)
            }
        val request = AccentResolutionRequest(remaining, lookup, AccentHexPolicy.RAW, isLicensed)
        val next = AccentResolutionChainBuilder.overrideWinner(project, request, projectKey)
        return when (lookup.consultedVerdict) {
            ProjectLanguageVerdict.Cold, ProjectLanguageVerdict.Unavailable -> null
            // Preview the palette, not a live system or rotation color. Reading macOS preferences can block the EDT.
            else -> next ?: ResolvedAccent(AccentResolver.Source.GLOBAL, view.draftAccent.stored.value)
        }
    }

    private fun releasePin(expected: ResolvedAccent?) {
        if (!canAct()) return
        val current = readView() ?: return
        if (current.mappings.projectAccent(projectKey) == null) return
        val lookup = AccentDetectorLookup.SnapshotLookup(shouldReadFallbackEarly = true)
        if (resolveAfterRemoval(current, lookup) == expected) {
            submit(StudioOverrideEdit.Remove(StudioPinKind.PROJECT, projectKey))
        } else {
            refresh(current)
        }
    }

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
