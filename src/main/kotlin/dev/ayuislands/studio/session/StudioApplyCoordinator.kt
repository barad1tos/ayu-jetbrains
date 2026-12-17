package dev.ayuislands.studio.session

import dev.ayuislands.rotation.RotationCompletionPlan
import dev.ayuislands.rotation.RotationHandoffKind
import dev.ayuislands.rotation.RotationStepBlock
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioApplyCommand
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.persistence.CommitResolution
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.PendingJournal
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.PreparedToken
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioMetadataPublisher
import dev.ayuislands.studio.persistence.StudioProjectStore
import dev.ayuislands.studio.persistence.publishImmediately
import dev.ayuislands.studio.persistence.recoveryPlanFor
import dev.ayuislands.studio.runtime.RotationApplyPreparation
import dev.ayuislands.studio.runtime.RotationCommandOutcome
import dev.ayuislands.studio.runtime.RotationEffectsOutcome
import dev.ayuislands.studio.runtime.RotationReadbackContext
import dev.ayuislands.studio.runtime.RotationScheduleWrite
import dev.ayuislands.studio.runtime.RotationStepAdmission
import dev.ayuislands.studio.runtime.RotationStepPhase
import dev.ayuislands.studio.runtime.RotationStepRestoration
import dev.ayuislands.studio.runtime.RotationStepWork
import dev.ayuislands.studio.runtime.StudioRotationApply
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.runtime.StudioRotationCommands
import dev.ayuislands.studio.runtime.StudioRotationReadback
import dev.ayuislands.studio.runtime.StudioRuntimeCoordinator
import dev.ayuislands.studio.runtime.admitRotationEffects
import dev.ayuislands.studio.runtime.commitRotationRetry
import dev.ayuislands.studio.runtime.qualifiesRotation
import dev.ayuislands.studio.runtime.rotationEffectPlan
import dev.ayuislands.studio.runtime.settleRotationEffects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Runs one user Apply on the application queue shared with the store's other writers. */
internal class StudioApplyCoordinator(
    private val store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
    flush: suspend (StudioSessionRecord) -> DraftWriteResult,
    observe: suspend (ApplyRequest, StudioDocument) -> ApplyInputs,
    private val leases: StudioApplyLeases,
    private val cancelSettlementTimeout: Duration = 5.seconds,
    private val rotationApply: StudioRotationApply = StudioRotationApply(resolveVariant = leases.rotationVariant),
) {
    fun interface FocusReadback {
        fun observe(): RotationReadbackContext?

        fun settled(submission: Submission<ApplyExecution>) = Unit
    }

    val projects = StudioProjectStore(store, queue, ioDispatcher)
    val liveSettings = StudioLiveSessions()
    private val metadata = StudioMetadataPublisher(store)
    private val admission =
        StudioSubmitAdmission(
            store,
            queue,
            flush,
            observe = { request, latest ->
                val inputs = observe(request, latest)
                inputs.copy(context = inputs.context.copy(liveSessions = liveSettings.snapshot()))
            },
            ioDispatcher = ioDispatcher,
        )
    private val owners = StudioOwnerJournal(store, ioDispatcher)
    private var activeApply: ActiveOperation? = null
    private val outcomes = mutableMapOf<UUID, RecordedApply>()

    /** Bind the Studio scheduler and its writer to this coordinator's authority and queue. */
    fun bindRotation(bindings: StudioRotationBindings): StudioRuntimeCoordinator {
        val readContext = checkNotNull(bindings.readContext)
        val readback =
            StudioRotationReadback(
                store,
                ioDispatcher,
                readContext,
                refreshContext = bindings.refreshContext,
            )
        val commands =
            StudioRotationCommands(
                store = store,
                submitSchedule = ::submitRotationSchedule,
                ioDispatcher = ioDispatcher,
                observe = readback::observe,
                submitStep = { prepare ->
                    submitRotation(prepare, readContext = readContext) { bindings.clock().epochMillis }
                },
            )
        return StudioRuntimeCoordinator(
            queue = queue,
            scope = bindings.scope,
            observeRotation = readback::observe,
            clock = bindings.clock,
            scheduler = bindings.scheduler,
            execute = commands::execute,
            reportFault = bindings.reportFault,
        )
    }

    suspend fun submit(
        command: StudioApplyCommand,
        operation: UUID,
        qualifyCommand: (() -> Boolean)? = null,
    ): Submission<ApplyExecution> =
        when (command) {
            is ApplyRequest ->
                admission.submit(
                    command,
                    operation,
                    consume = { plan -> execute(command, operation, plan, qualifyCommand) },
                    beforeAdmission = { settlePrior(command, operation) },
                )
            is StudioApplyCommand.Onboarding ->
                admission.submitImmediate(
                    operation = operation,
                    createRequest = { latest -> onboardingRequest(latest, operation, command) },
                    beforeAdmission = { settlePrior(command, operation) },
                ) { plan -> execute(command, operation, plan, qualifyCommand) }
        }

    suspend fun submitFont(
        command: StudioFontCommand,
        operation: UUID,
    ): Submission<ApplyExecution> =
        queue.withLock {
            settlePrior(null, operation)?.let { return@withLock it }
            val loaded = withContext(ioDispatcher) { metadata.load() }
            if (loaded !is StoreLoad.Ready) return@withLock checkNotNull(blockedSubmission(loaded))
            val plan =
                when (command) {
                    is StudioFontCommand.Remove -> planFontRemoval(loaded.document, command.change, operation)
                    is StudioFontCommand.Select -> planFontSelection(loaded.document, command, operation)
                }
            plan.submitAutomatic { commit -> Submission.Admitted(execute(null, operation, commit)) }
        }

    /** Accepts a change for the retained editor target using the latest in-memory observation. */
    suspend fun submitEntitlement(
        operation: UUID,
        initializeLicensedStartup: Boolean = false,
        observe: () -> StudioEntitlementObservation?,
    ): Submission<ApplyExecution> =
        queue.withLock {
            settlePrior(null, operation)?.let { return@withLock it }
            val loaded = withContext(ioDispatcher) { metadata.load() }
            if (loaded !is StoreLoad.Ready) return@withLock checkNotNull(blockedSubmission(loaded))
            val observed = observe() ?: return@withLock Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            val plan = planEntitlementChange(loaded.document, observed, operation, initializeLicensedStartup)
            plan.submitAutomatic { commit ->
                val qualifies = qualifyEntitlement(commit, observed, observe)
                if (commit.route.owners.isEmpty()) {
                    withContext(ioDispatcher) {
                        metadata.write(
                            commit.lease.documentRevision,
                            commit.document,
                            commit.target,
                            publish = { replace -> qualifies() && publishImmediately(replace) },
                        ) { accepted -> ApplyExecution(ApplySettlement.Accepted(accepted), failure = null) }
                    }
                } else {
                    Submission.Admitted(execute(null, operation, commit, qualifies))
                }
            }
        }

    /** Reproject accepted appearance. The context reader returns the latest in-memory observation. */
    suspend fun submitFocus(
        previous: RotationReadbackContext,
        incoming: RotationReadbackContext,
        operation: UUID,
        projection: StudioFocusProjection = StudioFocusProjection(),
        readback: FocusReadback,
    ): Submission<ApplyExecution> =
        queue.withLock {
            settlePrior(null, operation)?.let { return@withLock it }
            val loaded = withContext(ioDispatcher) { store.load() }
            if (loaded !is StoreLoad.Ready) return@withLock checkNotNull(blockedSubmission(loaded))
            val latest = readback.observe()
            if (latest == null || !latest.matchesFocusLease(incoming)) {
                return@withLock Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
            }
            val plan = planFocusHandoff(loaded.document, previous, latest, operation, projection)
            val submission =
                plan.submitAutomatic { commit ->
                    val qualifies = qualifyFocus(commit.document, latest, readback::observe)
                    Submission.Admitted(execute(null, operation, commit, qualifies))
                }
            readback.settled(submission)
            submission
        }

    suspend fun submitPreparedRotation(
        prepared: RotationStepAdmission.Prepared,
        acquire: suspend (RotationStepWork) -> StudioApplyLease,
        completedAt: () -> Long,
    ): ApplyExecution =
        queue.withLock {
            val operation = prepared.phase.work.operationId
            val retained = activeApply
            if (retained != null) {
                return@withLock if (retained is ActiveRotation && retained.token == prepared.journal.token) {
                    settle(retained)
                } else {
                    unsettledRotation()
                }
            }
            outcomes[operation]?.let { recorded ->
                return@withLock if (recorded.request == null) recorded.execution else unsettledRotation()
            }
            val observed = withContext(ioDispatcher) { store.load() }
            if (observed is StoreLoad.ReadOnly) {
                return@withLock unsettledRotation(SettlementProblem.Journal(observed.issue))
            }
            if (observed !is StoreLoad.Recovering ||
                observed.journal != prepared.journal ||
                observed.document?.header?.revision != observed.journal.token.baseRevision
            ) {
                return@withLock unsettledRotation()
            }
            val checkpoint = observed.document.runtime.rotation ?: return@withLock unsettledRotation()
            val context =
                prepared.phase.work.context
                    .copy(checkpoint = checkpoint)
            val phase = admitRotationEffects(prepared.phase, observed.journal, context)
            if (phase !is RotationStepPhase.Applying) return@withLock unsettledRotation()
            executeRotation(phase, observed.journal, acquire, completedAt = completedAt)
        }

    /** Keep preparation and ownership handoff on the same lane, including during cancellation. */
    suspend fun submitRotation(
        prepare: suspend () -> RotationStepAdmission,
        acquire: (suspend (RotationStepWork) -> StudioApplyLease)? = null,
        readContext: (() -> RotationReadbackContext?)? = null,
        completedAt: () -> Long,
    ): RotationCommandOutcome =
        submitRotationCommand {
            when (val prepared = withContext(NonCancellable) { prepare() }) {
                is RotationStepAdmission.Prepared -> {
                    val phase = RotationStepPhase.Applying(prepared.phase.work, prepared.journal.token)
                    val execution = executeRotation(phase, prepared.journal, acquire, readContext, completedAt)
                    if (execution.settlement is ApplySettlement.Finished) outcomes.remove(phase.work.operationId)
                    RotationCommandOutcome.Executed(execution, phase.work)
                }
                is RotationStepAdmission.StoreUnavailable -> {
                    val journal =
                        prepared.attemptedJournal
                            ?: return@submitRotationCommand RotationCommandOutcome.Rejected(prepared)
                    val active = PendingRotationWrite(journal, ApplyFailure.Prepare(prepared.issue))
                    activeApply = active
                    RotationCommandOutcome.Executed(settle(active))
                }
                else -> RotationCommandOutcome.Rejected(prepared)
            }
        }

    suspend fun submitRotationSchedule(write: suspend () -> RotationScheduleWrite?): RotationCommandOutcome =
        submitRotationCommand {
            withContext(NonCancellable) {
                val result = write() ?: return@withContext RotationCommandOutcome.Rejected(RotationStepAdmission.Stale)
                val recovery = result.recovery
                if (recovery != null) {
                    val journal = recovery.journal
                    val active = PendingRotationWrite(journal, result.execution.failure)
                    if (recovery.cleanup != null) {
                        active.settlement =
                            StudioApplySettlement(
                                store,
                                owners,
                                ioDispatcher,
                                StudioOwnerWork(journal),
                                confirmedCleanup = recovery.cleanup,
                            ) {}
                    }
                    activeApply = active
                    record(null, active.operation, result.execution)
                }
                RotationCommandOutcome.Executed(result.execution)
            }
        }

    /** All automatic commands settle earlier Apply work before reading authority. */
    private suspend fun submitRotationCommand(execute: suspend () -> RotationCommandOutcome): RotationCommandOutcome =
        queue.withLock {
            val retained = activeApply
            if (retained != null) {
                val settled = settle(retained)
                if (settled.settlement !is ApplySettlement.Finished) {
                    val unavailable = RotationStepAdmission.StoreUnavailable(StoreIssue.RECOVERY_REQUIRED)
                    return@withLock RotationCommandOutcome.Rejected(unavailable)
                }
                val automatic =
                    when (retained) {
                        is ActiveRotation -> true
                        is RecoveredApply -> retained.purpose is RecoveryPurpose.RotationStep
                        is ActiveApply, is PendingRotationWrite -> false
                    }
                if (automatic) outcomes.remove(retained.operation)
            }
            execute()
        }

    suspend fun outcome(operation: UUID): ApplyExecution? = queue.withLock { outcomes[operation]?.execution }

    /** The host retires a consumed outcome; unresolved work must remain reachable. */
    suspend fun acknowledge(operation: UUID): Boolean =
        queue.withLock {
            activeApply?.operation != operation && outcomes.remove(operation) != null
        }

    suspend fun retry(operation: UUID): ApplyExecution? =
        queue.withLock {
            val active = activeApply
            when {
                active?.operation == operation -> settle(active)
                else -> outcomes[operation]?.execution ?: if (active == null) recoverPending(operation) else null
            }
        }

    private suspend fun settlePrior(
        request: StudioApplyCommand?,
        operation: UUID,
    ): Submission<ApplyExecution>? {
        val recorded = outcomes[operation]
        if (recorded != null && recorded.request != request) return Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
        val retained = activeApply
        if (retained != null) {
            if (retained.operation == operation && retained.request != request) {
                return Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
            }
            val result = settle(retained)
            if (retained.operation == operation) return Submission.Admitted(result)
            if (result.settlement !is ApplySettlement.Finished) {
                return Submission.Retained(retained.operation, result)
            }
        }
        return recorded?.let { Submission.Admitted(it.execution) }
    }

    private suspend fun execute(
        request: StudioApplyCommand?,
        operation: UUID,
        plan: AcceptancePlan.Commit,
        qualifyContext: (() -> Boolean)? = null,
    ): ApplyExecution {
        val execution =
            try {
                when (val prepared = rotationApply.prepare(plan, operation)) {
                    is RotationApplyPreparation.Blocked -> {
                        val failure = rotationFailure(prepared.reason)
                        record(request, operation, ApplyExecution(ApplySettlement.NotAccepted, failure))
                    }
                    is RotationApplyPreparation.Ready -> {
                        val admitted = prepared.plan
                        val work =
                            withContext(NonCancellable) {
                                val native = leases.acquire(admitted)
                                val lease =
                                    if (qualifyContext == null) native else QualifiedApplyLease(native, qualifyContext)
                                val purpose = admitted.recoveryPurpose(operation)
                                ActiveApply(request, operation, admitted, lease, purpose).also { activeApply = it }
                            }
                        work.failure = apply(work)
                        settle(work)
                    }
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    val pending = activeApply as? ActiveApply
                    if (pending == null) {
                        record(request, operation, ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.Cancelled))
                    } else {
                        pending.failure = ApplyFailure.Cancelled
                        settleCancelled(pending)
                    }
                }
                throw cancelled
            } catch (failure: RuntimeException) {
                val pending = activeApply as? ActiveApply
                val problem = ApplyFailure.Native(failure)
                if (pending == null) {
                    record(request, operation, ApplyExecution(ApplySettlement.NotAccepted, problem))
                } else {
                    pending.failure = problem
                    settle(pending)
                }
            }
        if (request == null && execution.settlement is ApplySettlement.Finished) outcomes.remove(operation)
        return execution
    }

    private suspend fun apply(active: ActiveApply): ApplyFailure? {
        if (!qualifies(active.lease)) return ApplyFailure.LeaseLost
        val journal =
            when (val result = withContext(ioDispatcher) { store.prepare(active.plan, active.purpose) }) {
                is PrepareResult.Prepared -> result.journal
                is PrepareResult.Rejected -> return ApplyFailure.Prepare(result.issue)
            }
        val work = active.bind(journal, store, owners, ioDispatcher)
        owners.applyQualified(work, active.lease)?.let { return it }
        if (active.plan.route.themeChoice != null) {
            check(work.journal.receipts.any { StudioSystemThemeReceipt.owns(it) && it.status == RestoreStatus.OWNED }) {
                "Explicit theme choice did not complete its native switch"
            }
        }
        val runtime = active.lease.settledRuntime(journal.candidate)
        val completed =
            when (val rotation = rotationApply.complete(active.plan)) {
                is RotationCompletionPlan.Blocked -> return rotationFailure(rotation.reason)
                is RotationCompletionPlan.Ready -> runtime.copy(rotation = rotation.checkpoint)
                null -> runtime
            }
        return commit(journal.token, active.lease, completed)
    }

    private suspend fun executeRotation(
        phase: RotationStepPhase.Applying,
        journal: PendingJournal,
        acquire: (suspend (RotationStepWork) -> StudioApplyLease)?,
        readContext: (() -> RotationReadbackContext?)? = null,
        completedAt: () -> Long,
    ): ApplyExecution {
        val work = StudioOwnerWork(journal)
        val qualifyTarget =
            readContext?.let { read ->
                { read()?.qualifiesRotation(phase.work.context, journal.candidate) == true }
            }
        var captured: StudioApplyLease? = null
        val settlement =
            StudioApplySettlement(store, owners, ioDispatcher, work) { accepted -> captured?.release(accepted) }
        val active =
            ActiveRotation(phase.work.operationId, journal.token, settlement) { failure ->
                withContext(ioDispatcher) {
                    val canRetry = captured != null && failure.canRetryRotation() && qualifyTarget?.invoke() != false
                    commitRotationRetry(store, journal.token, canRetry, completedAt)
                }
            }
        activeApply = active
        return try {
            val lease =
                withContext(NonCancellable) {
                    val native = acquire?.invoke(phase.work) ?: leases.acquire(journal.rotationEffectPlan(phase.work))
                    val qualified = if (qualifyTarget == null) native else QualifiedApplyLease(native, qualifyTarget)
                    qualified.also { captured = it }
                }
            active.failure = applyRotation(phase, work, lease, completedAt)
            settle(active)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                active.failure = ApplyFailure.Cancelled
                settleCancelled(active)
            }
            throw cancelled
        } catch (_: StudioAccentContextChanged) {
            active.failure = ApplyFailure.LeaseLost
            settle(active)
        } catch (failure: RuntimeException) {
            active.failure = ApplyFailure.Native(failure)
            settle(active)
        }
    }

    private suspend fun applyRotation(
        phase: RotationStepPhase.Applying,
        work: StudioOwnerWork,
        lease: StudioApplyLease,
        completedAt: () -> Long,
    ): ApplyFailure? {
        if (!qualifies(lease)) return ApplyFailure.LeaseLost
        owners.applyQualified(work, lease)?.let { failure ->
            val lostDuringEffects = (failure as? ApplyFailure.Effects)?.result == OwnerApply.LeaseLost
            return if (lostDuringEffects || (failure.canRetryRotation() && !qualifies(lease))) {
                ApplyFailure.LeaseLost
            } else {
                failure
            }
        }
        val current =
            try {
                lease.settledRuntime(work.journal.candidate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RuntimeException) {
                if (!qualifies(lease)) return ApplyFailure.LeaseLost
                throw failure
            }
        val outcome = RotationEffectsOutcome.Applied(completedAt())
        return when (val proposal = settleRotationEffects(phase, phase.token, outcome, phase.work.context)) {
            is RotationStepPhase.Committing -> {
                val runtime =
                    current.copy(
                        rotation = proposal.checkpoint,
                        effectiveContinuation = current.effectiveContinuation?.copy(accent = null),
                    )
                commit(phase.token, lease, runtime)
            }
            is RotationStepPhase.Restoring -> ApplyFailure.Rotation(proposal.reason)
            else -> error("Applied rotation did not produce a settlement plan")
        }
    }

    private suspend fun commit(
        token: PreparedToken,
        lease: StudioApplyLease,
        runtime: StudioRuntimeState,
    ): ApplyFailure? =
        withContext(ioDispatcher) {
            if (!qualifies(lease)) return@withContext ApplyFailure.LeaseLost
            val transaction = currentCoroutineContext()
            var targetChanged = false
            val committed =
                store.commit(token, runtime) { replace ->
                    targetChanged = !lease.qualifiesPublication()
                    !targetChanged && transaction.isActive && publishImmediately(replace)
                }
            transaction.ensureActive()
            when (committed) {
                is CommitResult.Committed -> null
                is CommitResult.NotCommitted ->
                    if (targetChanged) ApplyFailure.LeaseLost else ApplyFailure.Commit(committed.issue)
                is CommitResult.OutcomeUnknown -> ApplyFailure.Commit(committed.issue)
            }
        }

    private suspend fun recoverPending(operation: UUID): ApplyExecution? {
        val observed =
            when (val loaded = withContext(ioDispatcher) { store.load() }) {
                is StoreLoad.Recovering -> loaded
                is StoreLoad.ReadOnly ->
                    return ApplyExecution(
                        ApplySettlement.RecoveryRequired(SettlementProblem.Journal(loaded.issue)),
                        null,
                    )

                StoreLoad.Empty, is StoreLoad.Ready -> return null
            }
        val journal = observed.journal
        if (!journal.matchesApplyRecovery(operation)) return null
        val decision = withContext(ioDispatcher) { store.resolveOutcome(journal.token) }
        val outcome =
            when (decision) {
                CommitResolution.Committed -> observed.document?.let(ApplySettlement::Accepted)
                CommitResolution.NotCommitted -> ApplySettlement.NotAccepted
                CommitResolution.Unknown -> null
            } ?: return ApplyExecution(ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed), null)
        val recovered =
            try {
                withContext(NonCancellable) {
                    val lease = leases.recover(journal, decision) ?: return@withContext null
                    val work = StudioOwnerWork(journal, lease::recover)
                    val settlement = StudioApplySettlement(store, owners, ioDispatcher, work, release = lease::release)
                    RecoveredApply(operation, journal.recovery.purpose, settlement).also { activeApply = it }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RuntimeException) {
                currentCoroutineContext().ensureActive()
                return ApplyExecution(outcome.pending(SettlementProblem.RecoveryLeaseFailed(failure)), null)
            } ?: return ApplyExecution(outcome.pending(SettlementProblem.RecoveryLeaseUnavailable), null)
        currentCoroutineContext().ensureActive()
        return settle(recovered)
    }

    private suspend fun settle(work: ActiveOperation): ApplyExecution {
        val result =
            when (work) {
                is ActiveApply -> work.settlement?.settle() ?: settleUnbound(work)
                is ActiveRotation -> work.settlement.settle { work.retry(work.failure) }
                is PendingRotationWrite -> work.settle(store, owners, ioDispatcher)
                is RecoveredApply -> work.settlement.settle()
            }
        return recordSettlement(work, result)
    }

    private suspend fun settleCancelled(work: ActiveOperation) {
        val result = withTimeoutOrNull(cancelSettlementTimeout) { settle(work) }
        if (result == null && activeApply === work) {
            val problem = SettlementProblem.TimedOut
            val pending = work.settlement?.interrupted(problem) ?: ApplySettlement.RecoveryRequired(problem)
            recordSettlement(work, pending)
        }
    }

    private fun recordSettlement(
        work: ActiveOperation,
        result: ApplySettlement,
    ): ApplyExecution {
        val failure =
            work.failure.takeUnless {
                result is ApplySettlement.Accepted ||
                    result is ApplySettlement.AcceptedCleanupPending
            }
        val limitations = if (work is ActiveApply) work.plan.limitations else StudioList(emptyList())
        val execution = ApplyExecution(result, failure, limitations)
        if (result is ApplySettlement.Finished) {
            activeApply = null
            if (work is PendingRotationWrite) {
                outcomes.remove(work.operation)
                return execution
            }
        }
        return record(work.request, work.operation, execution)
    }

    private suspend fun settleUnbound(work: ActiveApply): ApplySettlement {
        val observed = withContext(ioDispatcher) { store.load() }
        if (observed is StoreLoad.ReadOnly) {
            return ApplySettlement.RecoveryRequired(
                SettlementProblem.Journal(observed.issue),
            )
        }
        val journal = (observed as? StoreLoad.Recovering)?.journal
        if (journal != null && journal.token.transactionId == work.operation.toString()) {
            val plan = work.plan
            if (journal.candidate != plan.document ||
                journal.token.baseRevision != plan.lease.documentRevision ||
                journal.recovery != recoveryPlanFor(plan, work.purpose)
            ) {
                return ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed)
            }
            work.bind(journal, store, owners, ioDispatcher)
            return checkNotNull(work.settlement).settle()
        }
        return try {
            work.lease.release(null)
            ApplySettlement.NotAccepted
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: RuntimeException) {
            currentCoroutineContext().ensureActive()
            ApplySettlement.RecoveryRequired(SettlementProblem.Release(failure))
        }
    }

    private fun record(
        request: StudioApplyCommand?,
        operation: UUID,
        result: ApplyExecution,
    ): ApplyExecution {
        outcomes[operation] = RecordedApply(request, result)
        return result
    }

    private sealed interface ActiveOperation {
        val operation: UUID
        val request: StudioApplyCommand?
        val settlement: StudioApplySettlement?
        val failure: ApplyFailure? get() = null
    }

    private class ActiveApply(
        override val request: StudioApplyCommand?,
        override val operation: UUID,
        val plan: AcceptancePlan.Commit,
        val lease: StudioApplyLease,
        val purpose: RecoveryPurpose,
    ) : ActiveOperation {
        override var failure: ApplyFailure? = null
        override var settlement: StudioApplySettlement? = null

        fun bind(
            journal: PendingJournal,
            store: StudioAppearanceStore,
            owners: StudioOwnerJournal,
            ioDispatcher: CoroutineDispatcher,
        ): StudioOwnerWork {
            val work = StudioOwnerWork(journal)
            settlement = StudioApplySettlement(store, owners, ioDispatcher, work, release = lease::release)
            return work
        }
    }

    private class ActiveRotation(
        override val operation: UUID,
        val token: PreparedToken,
        override val settlement: StudioApplySettlement,
        val retry: suspend (ApplyFailure?) -> ApplySettlement,
    ) : ActiveOperation {
        override val request: StudioApplyCommand? get() = null
        override var failure: ApplyFailure? = null
    }

    private class PendingRotationWrite(
        private val journal: PendingJournal,
        override val failure: ApplyFailure?,
    ) : ActiveOperation {
        override val operation: UUID = UUID.fromString(journal.token.transactionId)
        override val request: StudioApplyCommand? get() = null
        override var settlement: StudioApplySettlement? = null

        suspend fun settle(
            store: StudioAppearanceStore,
            owners: StudioOwnerJournal,
            ioDispatcher: CoroutineDispatcher,
        ): ApplySettlement {
            settlement?.let { return it.settle() }
            return when (val observed = withContext(ioDispatcher) { store.load() }) {
                is StoreLoad.ReadOnly -> ApplySettlement.RecoveryRequired(SettlementProblem.Journal(observed.issue))
                is StoreLoad.Recovering -> {
                    if (observed.journal !=
                        journal
                    ) {
                        return ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed)
                    }
                    val attached = StudioApplySettlement(store, owners, ioDispatcher, StudioOwnerWork(journal)) {}
                    settlement = attached
                    attached.settle()
                }
                StoreLoad.Empty, is StoreLoad.Ready ->
                    if (failure is ApplyFailure.Prepare) {
                        ApplySettlement.NotAccepted
                    } else {
                        ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed)
                    }
            }
        }
    }

    private class RecoveredApply(
        override val operation: UUID,
        val purpose: RecoveryPurpose,
        override val settlement: StudioApplySettlement,
    ) : ActiveOperation {
        override val request: StudioApplyCommand? get() = null
    }

    private data class RecordedApply(
        val request: StudioApplyCommand?,
        val execution: ApplyExecution,
    )
}

private class QualifiedApplyLease(
    private val native: StudioApplyLease,
    private val qualifyContext: () -> Boolean,
) : StudioApplyLease by native {
    override suspend fun qualifies(): Boolean = native.qualifies() && qualifyContext()

    override fun qualifiesPublication(): Boolean = native.qualifiesPublication() && qualifyContext()
}

private suspend fun StudioOwnerJournal.applyQualified(
    work: StudioOwnerWork,
    lease: StudioApplyLease,
): ApplyFailure? {
    val result = apply(work, lease::qualifies, lease::capture)
    if (result != OwnerApply.Completed) return ApplyFailure.Effects(result)
    return if (qualifies(lease)) null else ApplyFailure.LeaseLost
}

private suspend fun qualifies(lease: StudioApplyLease): Boolean {
    currentCoroutineContext().ensureActive()
    val valid = lease.qualifies()
    currentCoroutineContext().ensureActive()
    return valid
}

private fun unsettledRotation(problem: SettlementProblem = SettlementProblem.Unconfirmed): ApplyExecution =
    ApplyExecution(ApplySettlement.RecoveryRequired(problem), null)

private fun rotationFailure(reason: RotationStepBlock): ApplyFailure =
    ApplyFailure.Rotation(RotationStepRestoration.CompletionBlocked(reason))

private fun ApplyFailure?.canRetryRotation(): Boolean =
    when (this) {
        is ApplyFailure.Native, is ApplyFailure.Commit -> true
        is ApplyFailure.Effects -> result is OwnerApply.OwnerFailed || result is OwnerApply.ReceiptFailed
        else -> false
    }

private suspend fun AcceptancePlan.submitAutomatic(
    execute: suspend (AcceptancePlan.Commit) -> Submission<ApplyExecution>,
): Submission<ApplyExecution> =
    when (this) {
        AcceptancePlan.NoChanges -> Submission.NoChanges
        is AcceptancePlan.Blocked -> Submission.Blocked(reason)
        is AcceptancePlan.Commit -> execute(this)
        is AcceptancePlan.Review -> error("An automatic appearance change has no editable draft")
    }

private fun AcceptancePlan.Commit.recoveryPurpose(operation: UUID): RecoveryPurpose =
    when (trigger) {
        AcceptanceTrigger.USER_APPLY -> RecoveryPurpose.UserAcceptance
        AcceptanceTrigger.FOCUS_HANDOFF -> RecoveryPurpose.ContextHandoff(operation, RotationHandoffKind.FOCUS)
        AcceptanceTrigger.ENTITLEMENT_CHANGE -> RecoveryPurpose.NativeChange(operation, StudioNativeChange.Appearance)
        AcceptanceTrigger.ROTATION_STEP -> RecoveryPurpose.RotationStep(operation)
        AcceptanceTrigger.FONT_REMOVAL -> RecoveryPurpose.NativeChange(operation, checkNotNull(route.fontRemoval))
        AcceptanceTrigger.FONT_SELECTION -> RecoveryPurpose.NativeChange(operation, StudioNativeChange.FontSelection)
    }

internal fun PendingJournal.applyRecoveryId(): UUID? {
    val operation =
        try {
            UUID.fromString(token.transactionId)
        } catch (_: IllegalArgumentException) {
            return null
        }
    return operation.takeIf { matchesApplyRecovery(it) }
}

private fun PendingJournal.matchesApplyRecovery(operation: UUID): Boolean {
    if (token.transactionId != operation.toString() || token.baseRevision < 0) return false
    return when (val purpose = recovery.purpose) {
        RecoveryPurpose.UserAcceptance -> true
        is RecoveryPurpose.RotationStep -> purpose.operationId == operation
        is RecoveryPurpose.ContextHandoff -> purpose.operationId == operation
        is RecoveryPurpose.NativeChange ->
            purpose.operationId == operation &&
                when (purpose.change) {
                    StudioNativeChange.Appearance,
                    StudioNativeChange.FontSelection,
                    is StudioNativeChange.FontRemoval,
                    -> true
                    else -> false
                }
        else -> false
    }
}

/** Reattaches durable handles without preparing or applying a new effect. */
internal interface StudioRecoveryLease {
    suspend fun recover(
        owner: EffectOwner,
        receipts: StudioList<PortableReceipt>,
    ): StudioOwnerOperation?

    suspend fun release(accepted: StudioDocument?)
}

/** A returned lease is retained even if it has already lost qualification. */
internal interface StudioApplyLease {
    suspend fun qualifies(): Boolean

    /** Rechecks previously captured evidence directly before the atomic state replacement. */
    fun qualifiesPublication(): Boolean = true

    suspend fun capture(owner: EffectOwner): StudioOwnerOperation?

    suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState

    suspend fun release(accepted: StudioDocument?)
}

internal data class ApplyExecution(
    val settlement: ApplySettlement,
    val failure: ApplyFailure?,
    val limitations: StudioList<EffectLimitation> = StudioList(emptyList()),
)

internal sealed interface ApplyFailure {
    data object Cancelled : ApplyFailure

    data object LeaseLost : ApplyFailure

    data class Prepare(
        val issue: StoreIssue,
    ) : ApplyFailure

    data class Commit(
        val issue: StoreIssue,
    ) : ApplyFailure

    data class Effects(
        val result: OwnerApply,
    ) : ApplyFailure

    data class Rotation(
        val reason: RotationStepRestoration,
    ) : ApplyFailure

    data class Native(
        val cause: RuntimeException,
    ) : ApplyFailure
}
