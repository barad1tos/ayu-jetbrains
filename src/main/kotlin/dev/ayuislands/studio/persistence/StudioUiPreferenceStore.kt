package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.StudioSystemDisclosure
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission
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
    ): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = metadata.load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                val before = loaded.document
                val after = StudioSystemDisclosure.edit(before, expanded, operation.toString())
                if (after == before) {
                    Submission.Admitted(before)
                } else {
                    metadata.write(before.header.revision, after, StudioTarget.Global)
                }
            }
        }
}
