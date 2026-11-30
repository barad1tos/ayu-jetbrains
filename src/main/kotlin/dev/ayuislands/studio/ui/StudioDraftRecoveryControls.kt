package dev.ayuislands.studio.ui

import dev.ayuislands.studio.model.DraftRestore
import dev.ayuislands.studio.model.DraftRestoreReadback
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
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
    val observeTarget: () -> TargetObservation,
    val restore: suspend (DraftRestore, Set<String>) -> DraftRestoreReadback,
)

internal class StudioDraftRecoveryControls(
    private val binding: StudioDraftRecoveryBinding,
    private val attach: suspend (DraftRestore) -> Boolean,
) : AutoCloseable {
    private val job = SupervisorJob(binding.scope.coroutineContext[Job])
    private val scope = CoroutineScope(binding.scope.coroutineContext + job)
    private var pending: DraftRestore? = null
    private var entries: List<RecoveryEntry> = emptyList()
    val menu = JMenu("Restore saved draft")

    fun render(
        document: StudioDocument,
        target: StudioTarget,
        attached: Set<String>,
        isEnabled: Boolean,
    ) {
        val entries =
            StudioDraftRecovery
                .offers(document, attached)
                .filter { it.target == target && StudioApplyCandidate.hasPending(it.work) }
                .map { record ->
                    val draft = record.work.drafts.single { it.id == record.work.selected }
                    RecoveryEntry(record.id, draft.sourceName ?: "Saved draft")
                }
        if (entries != this.entries) {
            this.entries = entries
            rebuildMenu(entries)
        }
        menu.isVisible = entries.isNotEmpty()
        menu.isEnabled = menu.isVisible && isEnabled
        menu.toolTipText =
            if (menu.isVisible && !menu.isEnabled) {
                "Apply or cancel the current edits before restoring a saved draft."
            } else {
                null
            }
    }

    override fun close() {
        job.cancel()
    }

    private fun rebuildMenu(entries: List<RecoveryEntry>) {
        menu.removeAll()
        val names = entries.groupingBy { it.name }.eachCount()
        for ((id, name) in entries) {
            val caption = if (names.getValue(name) > 1) "$name · ${id.take(DRAFT_ID_LABEL_LENGTH)}" else name
            menu.add(
                JMenuItem("Restore $caption").apply {
                    addActionListener { restore(id) }
                },
            )
        }
    }

    private fun restore(source: String) {
        if (!menu.isEnabled) return
        scope.launch {
            if (!menu.isEnabled) return@launch
            val target = binding.observeTarget()
            val request =
                pending?.takeIf { it.source == source && it.target == target }
                    ?: DraftRestore(source, UUID.randomUUID().toString(), UUID.randomUUID().toString(), target)
            pending = request
            if (attach(request)) pending = null
        }
    }
}

private data class RecoveryEntry(
    val id: String,
    val name: String,
)

private const val DRAFT_ID_LABEL_LENGTH = 8
