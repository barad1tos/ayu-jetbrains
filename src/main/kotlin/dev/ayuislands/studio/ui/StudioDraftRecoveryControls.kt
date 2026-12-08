package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import dev.ayuislands.studio.model.DraftDiscard
import dev.ayuislands.studio.model.DraftDiscardReadback
import dev.ayuislands.studio.model.DraftRestore
import dev.ayuislands.studio.model.DraftRestoreReadback
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.session.StudioApplyCandidate
import dev.ayuislands.studio.session.StudioDraftRecovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID
import javax.swing.JMenu
import javax.swing.JMenuItem

/** The supplied Settings scope resumes native work on the EDT. Restore runs on the application writer queue. */
internal class StudioDraftRecoveryBinding(
    val scope: CoroutineScope,
    val observeTarget: suspend (StudioTarget) -> TargetObservation,
    val restore: suspend (DraftRestore, Set<String>) -> DraftRestoreReadback,
    val discard: suspend (DraftDiscard, Set<String>) -> DraftDiscardReadback,
)

internal class StudioDraftRecoveryControls(
    private val binding: StudioDraftRecoveryBinding,
    private val capturedTarget: TargetObservation,
    private val retire: suspend (DraftDiscard) -> Boolean,
    private val attach: suspend (DraftRestore) -> Boolean,
) : AutoCloseable {
    private val job = SupervisorJob(binding.scope.coroutineContext[Job])
    private val scope = CoroutineScope(binding.scope.coroutineContext + job)
    private var pending: DraftRestore? = null
    private var pendingDiscard: DraftDiscard? = null
    private var entries: List<RecoveryEntry> = emptyList()
    private val restoreMenu = JMenu("Restore saved draft")
    private val discardMenu = JMenu("Discard saved draft…")
    val menus: List<JMenu> = listOf(restoreMenu, discardMenu)

    fun render(
        document: StudioDocument,
        attached: Set<String>,
        isEnabled: Boolean,
    ) {
        val entries =
            StudioDraftRecovery
                .offers(document, attached)
                .filter { it.target == capturedTarget.target && StudioApplyCandidate.hasPending(it.work) }
                .map { record ->
                    val draft = record.work.drafts.single { it.id == record.work.selected }
                    RecoveryEntry(record.id, record.generation, draft.sourceName ?: "Saved draft")
                }
        if (entries != this.entries) {
            this.entries = entries
            rebuildMenus(entries)
        }
        for (menu in menus) {
            menu.isVisible = entries.isNotEmpty()
            menu.isEnabled = menu.isVisible && isEnabled
            menu.toolTipText =
                if (menu.isVisible && !menu.isEnabled) {
                    "Apply or cancel the current edits before managing saved drafts."
                } else {
                    null
                }
        }
    }

    override fun close() {
        job.cancel()
    }

    private fun rebuildMenus(entries: List<RecoveryEntry>) {
        menus.forEach(JMenu::removeAll)
        val names = entries.groupingBy { it.name }.eachCount()
        for (entry in entries) {
            val name = entry.name
            val caption = if (names.getValue(name) > 1) "$name · ${entry.id.take(DRAFT_ID_LABEL_LENGTH)}" else name
            restoreMenu.add(
                JMenuItem("Restore $caption").apply {
                    addActionListener { restore(entry.id) }
                },
            )
            discardMenu.add(
                JMenuItem("Discard $caption").apply {
                    addActionListener { discard(entry, caption) }
                },
            )
        }
    }

    private fun restore(source: String) {
        if (!restoreMenu.isEnabled) return
        scope.launch {
            if (!restoreMenu.isEnabled) return@launch
            val target = qualifyDraftRestoreTarget(capturedTarget, binding.observeTarget(capturedTarget.target))
            if (!restoreMenu.isEnabled) return@launch
            val request =
                pending?.takeIf { it.source == source }?.copy(target = target)
                    ?: DraftRestore(source, UUID.randomUUID().toString(), UUID.randomUUID().toString(), target)
            pending = request
            if (attach(request)) pending = null
        }
    }

    private fun discard(
        entry: RecoveryEntry,
        caption: String,
    ) {
        if (!discardMenu.isEnabled) return
        val answer =
            Messages.showYesNoDialog(
                "Discard ‘$caption’? This removes the draft from the recovery list.",
                "Discard Saved Draft",
                Messages.getWarningIcon(),
            )
        if (answer != Messages.YES) return
        scope.launch {
            if (!discardMenu.isEnabled || entry !in entries) return@launch
            val request =
                pendingDiscard?.takeIf { it.source == entry.id && it.generation == entry.generation }
                    ?: DraftDiscard(entry.id, entry.generation, UUID.randomUUID().toString())
            pendingDiscard = request
            if (retire(request)) pendingDiscard = null
        }
    }
}

internal fun qualifyDraftRestoreTarget(
    captured: TargetObservation,
    observed: TargetObservation,
): TargetObservation =
    if (observed.target == captured.target && observed.generation == captured.generation) {
        observed
    } else {
        captured.copy(presence = TargetPresence.UNAVAILABLE)
    }

private data class RecoveryEntry(
    val id: String,
    val generation: Long,
    val name: String,
)

private const val DRAFT_ID_LABEL_LENGTH = 8
