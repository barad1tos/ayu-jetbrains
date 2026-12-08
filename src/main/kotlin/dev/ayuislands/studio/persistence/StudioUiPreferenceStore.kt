package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/** Shares the appearance store's application queue without applying native effects. */
internal class StudioUiPreferenceStore(
    store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
    private val drafts: StudioDraftStore? = null,
) {
    private val metadata = StudioMetadataPublisher(store)

    suspend fun setExpanded(
        disclosure: StudioDisclosure,
        expanded: Boolean,
        operation: UUID,
    ): StudioDisclosureSave =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = metadata.load()
                when (val ready = drafts?.settleSaveBeforeMetadata(loaded) ?: loaded) {
                    is StoreLoad.Ready -> save(ready.document, disclosure, expanded, operation)
                    is StoreLoad.Recovering -> StudioDisclosureSave.Pending
                    else -> StudioDisclosureSave.Failed(null)
                }
            }
        }

    private fun save(
        before: StudioDocument,
        disclosure: StudioDisclosure,
        expanded: Boolean,
        operation: UUID,
    ): StudioDisclosureSave {
        val after = disclosure.edit(before, expanded, operation.toString())
        if (after == before) return StudioDisclosureSave.Saved(expanded)
        return when (metadata.write(before.header.revision, after, StudioTarget.Global)) {
            is Submission.Admitted -> StudioDisclosureSave.Saved(expanded)
            is Submission.Recovery -> StudioDisclosureSave.Pending
            else -> StudioDisclosureSave.Failed(disclosure.expanded(before.auxiliary.ui))
        }
    }
}
