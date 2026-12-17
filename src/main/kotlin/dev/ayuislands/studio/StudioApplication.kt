package dev.ayuislands.studio

import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.StoreDataException
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioEntitlementStore
import dev.ayuislands.studio.persistence.StudioFontInventoryStore
import dev.ayuislands.studio.persistence.StudioSettingsPersistence
import dev.ayuislands.studio.persistence.StudioTargetLifetime
import dev.ayuislands.studio.persistence.hasSeenVersion
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.runtime.StudioRuntimeCoordinator
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.applyRecoveryId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

internal sealed interface StudioApplicationState {
    data object Loading : StudioApplicationState

    data class Ready(
        private val store: StudioAppearanceStore,
        val coordinator: StudioApplyCoordinator,
        val entitlement: StudioEntitlementStore,
        val settings: StudioSettingsPersistence,
        val fontInventory: StudioFontInventoryStore,
        val returningUserAtStartup: Boolean,
    ) : StudioApplicationState {
        val document: StudioDocument? get() = store.confirmedDocument
        val appearanceSettlements get() = store.appearanceSettlements
    }

    data class Unavailable(
        val reason: StudioBootstrapResult,
    ) : StudioApplicationState {
        val acceptanceBlock: AcceptanceBlock
            get() =
                if (reason is StudioBootstrapResult.Recovering) AcceptanceBlock.RECOVERY else AcceptanceBlock.READ_ONLY
    }

    data object Closed : StudioApplicationState
}

internal class StudioObservations(
    val applyInputs: suspend (ApplyRequest, StudioDocument) -> ApplyInputs,
    val focusedProject: suspend () -> StudioTarget.Project? = { null },
)

/** Holds the store lock for the application lifetime and exposes readiness after durable acceptance. */
internal class StudioApplication(
    private val openStore: () -> StudioAppearanceStore,
    private val bootstrap: (StudioAppearanceStore) -> StudioBootstrap,
    private val ioDispatcher: CoroutineDispatcher,
    private val observations: StudioObservations,
    private val applyLeases: StudioApplyLeases,
    private val transactionId: () -> String,
    private val rotationBindings: StudioRotationBindings? = null,
    private val closeNativeEffects: suspend () -> Unit = {},
) {
    private val lifecycle = Mutex()
    private val transactions = Mutex()

    @Volatile
    private var store: StudioAppearanceStore? = null
    private var applyCoordinator: StudioApplyCoordinator? = null
    private var settingsPersistence: StudioSettingsPersistence? = null
    private var rotation: RotationSession? = null
    private var state: StudioApplicationState = StudioApplicationState.Loading
    private var pendingWizard: WizardAction.Open? = null
    private var pendingWhatsNew: String? = null

    suspend fun start(): StudioApplicationState = open(retry = false)

    suspend fun retry(): StudioApplicationState = open(retry = true)

    fun confirmedDocument(): StudioDocument? = store?.confirmedDocument

    /** Views can inspect the last startup outcome without opening the store. */
    suspend fun publishedState(): StudioApplicationState = lifecycle.withLock { state }

    suspend fun readyAuthority(): StudioApplicationState.Ready? = publishedState() as? StudioApplicationState.Ready

    suspend fun openProject(
        request: StudioProjectOpen,
        operation: UUID,
        lifetime: StudioTargetLifetime<TargetObservation>,
        isIconAccentLicensed: suspend (StudioDocument) -> Boolean,
    ): Submission<StudioDocument> =
        submitWhenReady { it.coordinator.projects.open(request, operation, lifetime, isIconAccentLicensed) }

    suspend fun <T> submitWhenReady(submit: suspend (StudioApplicationState.Ready) -> Submission<T>): Submission<T> =
        lifecycle.withLock {
            val authority = openLocked(retry = false)
            if (authority is StudioApplicationState.Ready) {
                submit(authority)
            } else {
                val unavailable = authority as? StudioApplicationState.Unavailable
                Submission.Blocked(unavailable?.acceptanceBlock ?: AcceptanceBlock.READ_ONLY)
            }
        }

    /** A successful editor open has already spent the session's single wizard claim. */
    suspend fun recordWizardOpened(wizard: WizardAction.Open): Boolean =
        withContext(NonCancellable) {
            lifecycle.withLock {
                val ready = state as? StudioApplicationState.Ready ?: return@withLock false
                pendingWizard = wizard
                savePendingWizard(ready)
            }
        }

    suspend fun recordWhatsNewOpened(version: String): Boolean =
        withContext(NonCancellable) {
            lifecycle.withLock {
                val ready = state as? StudioApplicationState.Ready ?: return@withLock false
                pendingWhatsNew = version
                savePendingWhatsNew(ready)
            }
        }

    suspend fun close() {
        withContext(NonCancellable) {
            lifecycle.withLock {
                if (state == StudioApplicationState.Closed) return@withLock
                val ready = state as? StudioApplicationState.Ready
                state = StudioApplicationState.Closed
                try {
                    // Rotation settles under the same transaction lock as Apply.
                    rotation?.dispose()
                    // The store can become writable again before normal shutdown.
                    if (ready != null) savePendingWhatsNew(ready)
                } finally {
                    rotation = null
                    transactions.withLock {
                        try {
                            closeNativeEffects()
                        } finally {
                            withContext(ioDispatcher) { releaseStore() }
                        }
                    }
                }
            }
        }
    }

    private suspend fun open(retry: Boolean): StudioApplicationState =
        lifecycle.withLock {
            val authority = openLocked(retry)
            if (authority is StudioApplicationState.Ready) {
                savePendingWizard(authority)
                savePendingWhatsNew(authority)
            }
            authority
        }

    private suspend fun savePendingWizard(ready: StudioApplicationState.Ready): Boolean {
        val wizard = pendingWizard ?: return true
        val result = ready.settings.markOnboardingShown(wizard, UUID.randomUUID())
        if (result !is Submission.Admitted) return false
        pendingWizard = null
        return true
    }

    private suspend fun savePendingWhatsNew(ready: StudioApplicationState.Ready): Boolean {
        val version = pendingWhatsNew ?: return true
        val result = ready.settings.markWhatsNewShown(version, UUID.randomUUID())
        if (result !is Submission.Admitted) return false
        pendingWhatsNew = null
        return true
    }

    private suspend fun openLocked(retry: Boolean): StudioApplicationState =
        when (val previous = state) {
            StudioApplicationState.Loading -> loadAndPublish(retry)
            is StudioApplicationState.Unavailable -> if (retry) loadAndPublish(retry = true) else previous
            is StudioApplicationState.Ready -> {
                if (retry) rotation?.runtime?.refreshRotation()
                previous
            }
            StudioApplicationState.Closed -> previous
        }

    private suspend fun loadAndPublish(retry: Boolean): StudioApplicationState {
        state = StudioApplicationState.Loading
        val loaded = withContext(ioDispatcher) { loadStore(retry) }
        val (result, acceptedPurpose) =
            if (loaded is StudioBootstrapResult.Recovering) recoverApply(loaded) else RecoveredStartup(loaded)
        val next =
            when (result) {
                is StudioBootstrapResult.Ready -> {
                    val target = StudioTargets.restoreTarget(result.document, observations.focusedProject())
                    applyLeases.restoreAccepted(result.document, target, acceptedPurpose)
                    val owner = checkNotNull(store)
                    val coordinator = retainedCoordinator()
                    startRotation(owner, coordinator)
                    StudioApplicationState.Ready(
                        owner,
                        coordinator,
                        StudioEntitlementStore(owner, transactions, ioDispatcher, transactionId),
                        retainedSettings(),
                        StudioFontInventoryStore(owner, transactions, ioDispatcher, transactionId),
                        returningUserAtStartup = result.document.hasSeenVersion(),
                    )
                }
                else -> StudioApplicationState.Unavailable(result)
            }
        state = next
        return next
    }

    private suspend fun startRotation(
        owner: StudioAppearanceStore,
        coordinator: StudioApplyCoordinator,
    ) {
        val bindings = rotationBindings ?: return
        val runtime = coordinator.bindRotation(bindings)
        val updates =
            bindings.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                owner.appearanceSettlements.collect { runtime.refreshRotation() }
            }
        val session = RotationSession(runtime, updates)
        try {
            runtime.refreshRotation()
            rotation = session
        } finally {
            if (rotation !== session) {
                withContext(NonCancellable) { session.dispose() }
            }
        }
    }

    private class RotationSession(
        val runtime: StudioRuntimeCoordinator,
        private val updates: Job,
    ) {
        suspend fun dispose() {
            updates.cancel()
            runtime.disposeRotation()
        }
    }

    private suspend fun recoverApply(pending: StudioBootstrapResult.Recovering): RecoveredStartup {
        val journal = pending.state.journal
        val operation = journal.applyRecoveryId() ?: return RecoveredStartup(pending)
        val coordinator = retainedCoordinator()
        val settlement = coordinator.retry(operation)?.settlement
        if (settlement !is ApplySettlement.Finished) return RecoveredStartup(pending)
        coordinator.acknowledge(operation)
        val acceptedPurpose = journal.recovery.purpose.takeIf { settlement is ApplySettlement.Accepted }
        return RecoveredStartup(withContext(ioDispatcher) { loadStore() }, acceptedPurpose)
    }

    private data class RecoveredStartup(
        val result: StudioBootstrapResult,
        val acceptedPurpose: RecoveryPurpose? = null,
    )

    private fun retainedCoordinator(): StudioApplyCoordinator {
        applyCoordinator?.let { return it }
        val owner = requireNotNull(store)
        return StudioApplyCoordinator(
            store = owner,
            queue = transactions,
            ioDispatcher = ioDispatcher,
            flush = retainedSettings()::saveDraft,
            observe = observations.applyInputs,
            leases = applyLeases,
        ).also { applyCoordinator = it }
    }

    private fun retainedSettings(): StudioSettingsPersistence =
        settingsPersistence
            ?: StudioSettingsPersistence(requireNotNull(store), transactions, ioDispatcher, transactionId)
                .also { settingsPersistence = it }

    private fun loadStore(retryMigration: Boolean = false): StudioBootstrapResult {
        val owner =
            try {
                store ?: openStore().also { store = it }
            } catch (failure: IOException) {
                val issue = (failure as? StoreDataException)?.issue ?: StoreIssue.IO
                return StudioBootstrapResult.ReadOnly(StoreLoad.ReadOnly(issue))
            }
        val result = bootstrap(owner).load(transactionId(), retryMigration)
        if (result is StudioBootstrapResult.ReadOnly && result.state.issue == StoreIssue.LOCKED) releaseStore()
        return result
    }

    private fun releaseStore() {
        val owner = store
        store = null
        applyCoordinator = null
        settingsPersistence = null
        owner?.close()
    }
}
