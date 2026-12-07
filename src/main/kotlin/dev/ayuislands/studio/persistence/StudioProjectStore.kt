package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.session.ProjectMetadataPlan
import dev.ayuislands.studio.session.StudioLastProjectClose
import dev.ayuislands.studio.session.StudioLastProjectObservation
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission
import dev.ayuislands.studio.session.planLastProjectClose
import dev.ayuislands.studio.session.planProjectOpen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Project lifecycle metadata uses the same store and queue as native appearance acceptance. */
internal class StudioProjectStore(
    store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val metadata = StudioMetadataPublisher(store)

    /** The project lifecycle producer updates the same lifetime used for publication. */
    suspend fun open(
        request: StudioProjectOpen,
        operation: UUID,
        lifetime: StudioTargetLifetime<TargetObservation>,
    ): Submission<StudioDocument> {
        val expected = request.target
        return submit(
            admits = {
                lifetime.admits { it.sameLifetime(expected) && it.presence != TargetPresence.UNAVAILABLE }
            },
        ) { document ->
            val observed = lifetime.observe()
            if (observed == null || !observed.sameLifetime(expected)) {
                ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
            } else {
                planProjectOpen(document, request.copy(target = observed), operation)
            }
        }
    }

    suspend fun closeLast(
        request: StudioLastProjectClose,
        operation: UUID,
        lifetime: StudioTargetLifetime<StudioLastProjectObservation>,
    ): Submission<StudioDocument> =
        submit(admits = { lifetime.admits { it == request.observation } }) { document ->
            if (lifetime.observe() != request.observation) {
                ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
            } else {
                planLastProjectClose(document, request, operation)
            }
        }

    private suspend fun submit(
        admits: () -> Boolean,
        plan: (StudioDocument) -> ProjectMetadataPlan,
    ): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = metadata.load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                when (val outcome = plan(loaded.document)) {
                    ProjectMetadataPlan.Unchanged ->
                        if (admits()) {
                            Submission.Admitted(loaded.document)
                        } else {
                            Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
                        }
                    is ProjectMetadataPlan.Blocked -> Submission.Blocked(outcome.reason)
                    is ProjectMetadataPlan.Commit ->
                        metadata.write(
                            loaded.document.header.revision,
                            outcome.document,
                            outcome.target,
                            publish = { replace -> admits() && publishImmediately(replace) },
                        )
                }
            }
        }
}

/** Close can invalidate a pending admission without waiting for an already admitted state move. */
internal class StudioTargetLifetime<T : Any>(
    initial: T?,
) {
    private val current = AtomicReference(initial)

    fun observe(): T? = current.get()

    fun update(observation: T?) {
        current.set(observation)
    }

    fun admits(qualifies: (T) -> Boolean): Boolean {
        val observed = current.get() ?: return false
        return qualifies(observed) && current.get() === observed
    }
}

private fun TargetObservation.sameLifetime(expected: TargetObservation): Boolean =
    target == expected.target && generation == expected.generation
