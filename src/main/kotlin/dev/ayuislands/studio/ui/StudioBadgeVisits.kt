package dev.ayuislands.studio.ui

import dev.ayuislands.settings.SettingsBadges
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.persistence.pendingStudioBadgeIds
import dev.ayuislands.studio.session.Submission

internal typealias StudioVisitWriter =
    (StudioSettingsSection?, List<String>, (Submission<StudioDocument>) -> Unit) -> Unit

/** Holds the window's badge presentation and sends visits to the application's metadata writer. */
internal class StudioBadgeVisits(
    initial: StudioDocument,
    private val write: StudioVisitWriter,
    private val isOpen: () -> Boolean,
    private val repaint: () -> Unit,
) {
    val opening = initial.pendingStudioBadgeIds()
    var pending = opening
        private set
    private var revision = initial.header.revision

    fun visit(
        section: StudioSettingsSection,
        rememberTab: Boolean,
        overridesExpanded: Boolean,
        exposedGlowBadges: Set<String>,
    ) {
        val seen =
            SettingsBadges.studioRegistry
                .filter { anchor ->
                    if (anchor.id !in pending) return@filter false
                    when {
                        anchor.tabTitle == null -> true
                        anchor.tabTitle != section.title -> false
                        section == StudioSettingsSection.ACCENT -> overridesExpanded
                        section == StudioSettingsSection.GLOW -> anchor.id in exposedGlowBadges
                        else -> true
                    }
                }.map { it.id }
        record(section.takeIf { rememberTab }, seen)
    }

    fun seen(id: String) = record(null, listOf(id))

    fun refresh(confirmed: StudioDocument): Boolean {
        if (!isOpen() || confirmed.header.revision <= revision) return false
        revision = confirmed.header.revision
        val latest = confirmed.pendingStudioBadgeIds()
        if (pending == latest) return false
        pending = latest
        return true
    }

    private fun record(
        section: StudioSettingsSection?,
        seen: List<String>,
    ) {
        if (!isOpen() || (section == null && seen.none { it in pending })) return
        write(section, seen) { result ->
            if (result is Submission.Admitted && refresh(result.result)) repaint()
        }
    }
}
