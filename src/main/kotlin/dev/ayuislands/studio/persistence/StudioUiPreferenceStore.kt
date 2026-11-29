package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.StudioSystemDisclosure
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
) {
    private val metadata = StudioMetadataPublisher(store)

    suspend fun setSystemExpanded(
        expanded: Boolean,
        operation: UUID,
    ): StudioDisclosureSave =
        queue.withLock {
            withContext(ioDispatcher) {
                when (val loaded = metadata.load()) {
                    is StoreLoad.Ready -> save(loaded.document, expanded, operation)
                    is StoreLoad.Recovering -> StudioDisclosureSave.Pending
                    else -> StudioDisclosureSave.Failed(null)
                }
            }
        }

    private fun save(
        before: StudioDocument,
        expanded: Boolean,
        operation: UUID,
    ): StudioDisclosureSave {
        val after = StudioSystemDisclosure.edit(before, expanded, operation.toString())
        if (after == before) return StudioDisclosureSave.Saved(expanded)
        return when (metadata.write(before.header.revision, after, StudioTarget.Global)) {
            is Submission.Admitted -> StudioDisclosureSave.Saved(expanded)
            is Submission.Recovery -> StudioDisclosureSave.Pending
            else -> StudioDisclosureSave.Failed(StudioSystemDisclosure.expanded(before.auxiliary.ui))
        }
    }
}
