package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.fields.observeEntitlement
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Records confirmed licensing through the application queue without evaluating or applying an appearance. */
internal class StudioEntitlementStore(
    store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
    private val transactionId: () -> String,
) {
    private val metadata = StudioMetadataPublisher(store)

    suspend fun record(
        rawLicense: Boolean?,
        observedAtMs: Long,
    ): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = metadata.load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                val before = loaded.document
                val runtime = before.runtime.observeEntitlement(rawLicense, observedAtMs)
                if (runtime == before.runtime) return@withContext Submission.Admitted(before)
                val header = before.header.copy(revision = before.header.revision + 1, transactionId = transactionId())
                val candidate = before.copy(header = header, runtime = runtime)
                metadata.write(before.header.revision, candidate, StudioTarget.Global)
            }
        }
}
