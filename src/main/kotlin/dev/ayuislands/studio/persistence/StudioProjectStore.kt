package dev.ayuislands.studio.persistence

import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.fields.confirmedEntitlement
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
    private val store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val metadata = StudioMetadataPublisher(store)

    /** The project lifecycle producer updates the same lifetime used for publication. */
    suspend fun open(
        request: StudioProjectOpen,
        operation: UUID,
        lifetime: StudioTargetLifetime<TargetObservation>,
        isIconAccentLicensed: suspend (StudioDocument) -> Boolean = {
            it.runtime.confirmedEntitlement() == LicenseEntitlement.LICENSED
        },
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
                val iconAccent = request.iconAccent?.takeIf { isIconAccentLicensed(document) }
                planProjectOpen(document, request.copy(target = observed, iconAccent = iconAccent), operation)
            }
        }
    }

    suspend fun closeLast(
        request: StudioLastProjectClose,
        operation: UUID,
        lifetime: StudioTargetLifetime<StudioLastProjectObservation>,
        onAccepted: () -> Unit = {},
    ): Submission<StudioDocument> =
        closeLast(operation, { lifetime.admits { it == request.observation } }, onAccepted) { request }

    /** Read the accepted appearance after any earlier native transaction has left the queue. */
    suspend fun closeLast(
        operation: UUID,
        admits: () -> Boolean,
        onAccepted: () -> Unit,
        capture: (StudioDocument) -> StudioLastProjectClose?,
    ): Submission<StudioDocument> =
        submit(
            admits = admits,
            onResult = { result ->
                val id = operation.toString()
                val settled =
                    if (result == Submission.Recovery(id)) {
                        val recovered = withContext(ioDispatcher) { (metadata.load() as? StoreLoad.Ready)?.document }
                        recovered?.let { saved ->
                            if (saved.header.transactionId == id) Submission.Admitted(saved) else Submission.NoChanges
                        } ?: result
                    } else {
                        result
                    }
                if (settled is Submission.Admitted || store.confirmedDocument?.header?.transactionId == id) onAccepted()
                settled
            },
        ) { document ->
            val request = document.takeIf { admits() }?.let(capture)
            request?.let { planLastProjectClose(document, it, operation) }
                ?: ProjectMetadataPlan.Blocked(AcceptanceBlock.TARGET_REPLACED)
        }

    private suspend fun submit(
        admits: () -> Boolean,
        onResult: suspend (Submission<StudioDocument>) -> Submission<StudioDocument> = { it },
        plan: suspend (StudioDocument) -> ProjectMetadataPlan,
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
            }.let { onResult(it) }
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
