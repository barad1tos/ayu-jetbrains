package dev.ayuislands.studio

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.glow.GlowAnimation
import dev.ayuislands.glow.GlowShape
import dev.ayuislands.glow.GlowStyle
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.AccentRotationMode
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.rotation.FullIntervalReason
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.rotation.RotationCandidate
import dev.ayuislands.rotation.RotationHandoffKind
import dev.ayuislands.rotation.RotationIntent
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RotationRuntimeCommand
import dev.ayuislands.rotation.RotationRuntimeEvent
import dev.ayuislands.rotation.RotationRuntimeSnapshot
import dev.ayuislands.rotation.RotationRuntimeState
import dev.ayuislands.rotation.RotationStepBlock
import dev.ayuislands.rotation.RotationTimerGeneration
import dev.ayuislands.rotation.RotationTimingPlan
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.rotation.planRotationTiming
import dev.ayuislands.rotation.transitionRotationRuntime
import dev.ayuislands.settings.PanelWidthMode
import dev.ayuislands.settings.WorkspacePanelEvent
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.settings.WorkspaceToggle
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.fields.editUiBoolean
import dev.ayuislands.studio.fields.observeEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftTracking
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.LimitationReason
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioAccentContinuation
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectiveContinuation
import dev.ayuislands.studio.model.StudioGlowField
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioNativeChange
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioDraftStore
import dev.ayuislands.studio.persistence.StudioFiles
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.RotationCommandOutcome
import dev.ayuislands.studio.runtime.RotationObservation
import dev.ayuislands.studio.runtime.RotationReadbackContext
import dev.ayuislands.studio.runtime.RotationStepAdmission
import dev.ayuislands.studio.runtime.RotationStepAttempt
import dev.ayuislands.studio.runtime.RotationStepRestoration
import dev.ayuislands.studio.runtime.StudioRotationApply
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.runtime.StudioRotationCommands
import dev.ayuislands.studio.runtime.StudioRotationReadback
import dev.ayuislands.studio.runtime.StudioRuntimeCoordinator
import dev.ayuislands.studio.runtime.prepareRotationStep
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.OwnerApply
import dev.ayuislands.studio.session.RestoreContinuation
import dev.ayuislands.studio.session.SettlementProblem
import dev.ayuislands.studio.session.StudioAccentContextChanged
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioDraftPolicy
import dev.ayuislands.studio.session.StudioEntitlementObservation
import dev.ayuislands.studio.session.StudioFocusProjection
import dev.ayuislands.studio.session.StudioNativeWrite
import dev.ayuislands.studio.session.StudioOwnerOperation
import dev.ayuislands.studio.session.StudioThemeEdit
import dev.ayuislands.studio.session.StudioThemeEditing
import dev.ayuislands.studio.session.StudioWorkspaceEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.appearanceRefreshProblem
import dev.ayuislands.studio.session.applyRecoveryId
import dev.ayuislands.studio.session.awaitsAppearance
import dev.ayuislands.studio.session.canRetryAppearanceRefresh
import dev.ayuislands.studio.session.planFocusHandoff
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class StudioApplyCoordinatorTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `flush shares the queue and native checkpoints accept after durable commit`() =
        exercise { fixture ->
            val edit = editedJournalRecord(fixture.initial)
            val execution = fixture.applyDraft(edit)
            assertEquals(execution, fixture.applyDraft(edit))
            assertEquals(
                Submission.Blocked(AcceptanceBlock.INVALID_REQUEST),
                fixture.coordinator.submit(ApplyRequest(edit, 2), APPLY),
            )
            fixture.assertAccepted(edit, execution)
            assertTrue(fixture.coordinator.acknowledge(APPLY))
            assertNull(fixture.coordinator.outcome(APPLY))
        }

    @Test
    fun `a native mutation followed by failure restores the old appearance and keeps the draft`() =
        exercise { fixture ->
            fixture.failApply = true
            assertIs<ApplyFailure.Effects>(fixture.applyAndAssertRollback())
        }

    @Test
    fun `cancellation after commit retains the accepted appearance and settles without a second write`() =
        exercise { fixture ->
            fixture.cancelAcceptance = true
            val edit = editedJournalRecord(fixture.initial)
            assertFailsWith<CancellationException> { fixture.coordinator.submit(ApplyRequest(edit, 1), APPLY) }
            val outcome = requireNotNull(fixture.coordinator.outcome(APPLY))
            val settlement = outcome.settlement
            val completed =
                if (settlement is ApplySettlement.AcceptedCleanupPending) {
                    fixture.finishTimedOutCleanup(settlement)
                } else {
                    outcome
                }
            fixture.assertAccepted(edit, completed)
        }

    @Test
    fun `cancelled cleanup can finish after the pending journal is already gone`() =
        exercise(cancelSettlementTimeout = 250.milliseconds) { fixture ->
            fixture.cancelAfterJournalRemoval = true
            val edit = editedJournalRecord(fixture.initial)
            assertFailsWith<CancellationException> { fixture.coordinator.submit(ApplyRequest(edit, 1), APPLY) }
            val pending =
                assertIs<ApplySettlement.AcceptedCleanupPending>(fixture.coordinator.outcome(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(pending.document), fixture.store.load())
            fixture.assertAccepted(edit, fixture.finishTimedOutCleanup(pending))
        }

    @Test
    fun `new Apply settles retained cleanup even when the store already looks ready`() =
        exercise { fixture ->
            fixture.loseApplyCleanup = true
            val first = ApplyRequest(editedJournalRecord(fixture.initial), 1)
            val admitted = assertIs<Submission.Admitted<ApplyExecution>>(fixture.coordinator.submit(first, APPLY))
            assertIs<ApplySettlement.AcceptedCleanupPending>(admitted.result.settlement)
            assertFalse(fixture.coordinator.acknowledge(APPLY))
            val committed = assertIs<StoreLoad.Ready>(fixture.store.load()).document
            val next = ApplyRequest(committed.sessions.single(), 1)
            val settledEvents = fixture.events.toList()
            fixture.failNextCleanupRead()
            val (operation, execution) = assertIs<Submission.Retained>(fixture.coordinator.submit(next, NEXT))
            assertEquals(APPLY, operation)
            assertIs<ApplySettlement.AcceptedCleanupPending>(execution.settlement)
            assertEquals(settledEvents, fixture.events)
            assertNull(fixture.coordinator.outcome(NEXT))
            fixture.expectPriorSettledOnFlush = true
            assertEquals(Submission.NoChanges, fixture.coordinator.submit(next, NEXT))
            val recovered = assertIs<ApplySettlement.Accepted>(fixture.coordinator.retry(APPLY)?.settlement)
            assertEquals(committed, recovered.document)
            assertTrue(fixture.coordinator.acknowledge(APPLY))
            assertEquals(listOf("flush", "acquire", "apply", "accept", "release", "flush"), fixture.events)
        }

    @Test
    fun `lost prepare acknowledgement binds only the exact journal and does not write a native field`() =
        exercise { fixture ->
            fixture.loseApplyPrepare = true
            val edit = editedJournalRecord(fixture.initial)
            val (settlement, failure) = fixture.applyDraft(edit)
            assertEquals(ApplySettlement.NotAccepted, settlement)
            assertIs<ApplyFailure.Prepare>(failure)
            assertEquals(listOf("flush", "acquire", "release"), fixture.events)
            fixture.assertUnchanged(edit)
        }

    @Test
    fun `lease loss during runtime projection restores native settings before publication`() =
        exercise { fixture ->
            fixture.loseLeaseBeforeCommit = true
            assertEquals(ApplyFailure.LeaseLost, fixture.applyAndAssertRollback())
        }

    @Test
    fun `lease loss on the commit dispatcher preserves the draft and old appearance`() =
        exercise { fixture ->
            fixture.loseLeaseOnCommitDispatch = true
            assertEquals(ApplyFailure.LeaseLost, fixture.applyAndAssertRollback())
        }

    @Test
    fun `lease loss after state staging preserves the draft and restores native settings`() =
        exercise { fixture ->
            fixture.loseLeaseAfterStateStaging = true
            assertEquals(ApplyFailure.LeaseLost, fixture.applyAndAssertRollback())
        }

    @Test
    fun `runtime projection failure restores native settings and retains the saved draft`() =
        exercise { fixture ->
            val failure = IllegalStateException("Host closed during runtime projection")
            fixture.projectionFailure = failure
            assertEquals(ApplyFailure.Native(failure), fixture.applyAndAssertRollback())
        }

    @Test
    fun `a failed state replacement leaves the previous appearance and draft intact`() =
        exercise { fixture ->
            fixture.publicationFault = PublicationFault.REJECTED
            assertEquals(ApplyFailure.Commit(StoreIssue.IO), fixture.applyAndAssertRollback())
        }

    @Test
    fun `unknown write acknowledgement settles the accepted state once it is readable`() =
        exercise { fixture ->
            fixture.publicationFault = PublicationFault.ACKNOWLEDGEMENT_LOST
            val edit = editedJournalRecord(fixture.initial)
            fixture.assertAccepted(edit, fixture.applyDraft(edit))
        }

    @Test
    fun `enabling rotation journals the color before the native write and commits it once with Current`() =
        exercise(document = rotationDocument(retainAccent = true)) { fixture ->
            val edit = fixture.enableRotation()

            val execution = fixture.applyDraft(edit)

            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val frozen = requireNotNull(fixture.preparedRotation) { "The Accent write had no frozen candidate" }
            val expectedOwner = RuntimeOwner(edit.target, accepted.currents.global.revision)
            with(frozen) {
                assertEquals(APPLY, operationId)
                assertEquals(expectedOwner, owner)
            }
            with(accepted.requireRotation()) {
                assertEquals(expectedOwner, owner)
                assertEquals(frozen.hex, output?.hex)
                assertEquals(frozen.hex, fixture.nativeAccentHex)
                assertEquals(frozen.nextCursor, sequenceCursorRaw)
                assertEquals(1L, successfulStepSerial)
                val (scheduledAtEpochMillis, deadlineEpochMillis) = requireNotNull(schedule)
                assertEquals(ROTATION_COMPLETED_AT, scheduledAtEpochMillis)
                assertEquals(scheduledAtEpochMillis + 21_600_000, deadlineEpochMillis)
            }
            val draft = edit.work.drafts.single()
            assertEquals(draft.appearance, accepted.currents.global.appearance)
            val continuation = requireNotNull(fixture.initial.runtime.effectiveContinuation)
            assertEquals(continuation.copy(accent = null), accepted.runtime.effectiveContinuation)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertEquals(execution, fixture.applyDraft(edit))
            assertEquals(1, fixture.events.count { it == "apply" })
        }

    @Test
    fun `first enable seeds the missing history for an older Studio document`() {
        val initial = catalogTestDocument()
        val document = initial.copy(runtime = initial.runtime.copy(rotation = null))
        exercise(document) { fixture ->
            val edit = fixture.enableRotation()
            val execution = fixture.applyDraft(edit)

            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val expectedOwner = RuntimeOwner(edit.target, accepted.currents.global.revision)
            with(accepted.requireRotation()) {
                assertEquals(expectedOwner, owner)
                assertEquals(1L, successfulStepSerial)
                assertEquals(requireNotNull(fixture.preparedRotation).hex, output?.hex)
            }
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
        }
    }

    @Test
    fun `profile selection does not run a ready deferred step of the outgoing profile`() {
        val base = rotationDocument(resume = RotationResume.ImmediateConfiguration)
        val session = journalRecord(base)
        val enabled = editRotation(session, "accentRotationEnabled", RawValue.BooleanValue(true))
        val draft = enabled.work.drafts.single()
        val profile = ProfileDefinition.User(ProfileId("handoff"), "Handoff", draft.appearance, 1)
        val initial =
            base.copy(
                catalog = StudioList(base.catalog + profile),
                currents = base.currents.copy(global = base.currents.global.copy(appearance = draft.appearance)),
            )
        exercise(initial) { fixture ->
            val opened = fixture.enableRotation()
            val work = StudioDraftPolicy.select(opened.work, profile, DraftId("handoff"), initial.currents.global)
            val request = opened.copy(work = work)

            val execution = fixture.applyDraft(request)

            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            with(accepted.requireRotation()) {
                assertNull(fixture.preparedRotation)
                assertEquals(RotationResume.FullInterval(FullIntervalReason.INTERRUPTED_HANDOFF), resume)
                assertEquals(RuntimeOwner(StudioTarget.Global, accepted.currents.global.revision), owner)
            }
        }
    }

    @Test
    fun `rejected Apply restores the prepared rotation without an automatic retry`() =
        exercise(document = rotationDocument(retainAccent = true)) { fixture ->
            val edit = fixture.enableRotation()
            fixture.publicationFault = PublicationFault.REJECTED

            val execution = fixture.applyDraft(edit)

            assertEquals(ApplySettlement.NotAccepted, execution.settlement)
            requireNotNull(fixture.preparedRotation) { "The Accent write had no frozen candidate" }
            fixture.assertUnchanged(edit)
            assertNull(fixture.nativeAccentHex)
            val stored = assertIs<StoreLoad.Ready>(fixture.store.load()).document
            assertEquals(fixture.initial.runtime, stored.runtime)
            assertEquals(listOf("flush", "acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `accepted mode and interval edits use one random color and the new appointment`() =
        exercise { fixture ->
            val enabled = fixture.applyDraft(fixture.enableRotation())
            val previous = assertIs<ApplySettlement.Accepted>(enabled.settlement).document
            val session = previous.sessions.single()
            val randomMode = editRotation(session, "accentRotationMode", RawValue.Text("RANDOM"))
            val edit = editRotation(randomMode, "accentRotationIntervalHours", RawValue.Integer(1))

            val execution = fixture.applyDraft(edit, NEXT)

            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            with(requireNotNull(fixture.preparedRotation)) {
                assertEquals(NEXT, operationId)
                assertEquals(AccentRotationMode.RANDOM, mode)
            }
            assertEquals(FIXTURE_ROTATION_COLOR, fixture.nativeAccentHex)
            with(accepted.requireRotation()) {
                assertEquals(FIXTURE_ROTATION_COLOR, output?.hex)
                assertEquals(previous.requireRotation().sequenceCursorRaw, sequenceCursorRaw)
                assertEquals(2L, successfulStepSerial)
                assertEquals(ROTATION_COMPLETED_AT + 3_600_000, schedule?.deadlineEpochMillis)
            }
            assertEquals(execution, fixture.applyDraft(edit, NEXT))
            assertEquals(1, fixture.colorDraws)
        }

    @Test
    fun `enable with Follow already required saves the requested preference without a step`() =
        exercise { fixture ->
            val enabled = fixture.enableRotation()
            val edit = editRotation(enabled, "followSystemAccent", RawValue.BooleanValue(true))

            val execution = fixture.applyDraft(edit)

            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val accent = accepted.currents.global.appearance.accent
            val follow = accent.records.single { it.key.name == "followSystemAccent" }
            assertEquals(RawValue.BooleanValue(true), follow.value)
            assertNull(fixture.preparedRotation)
            with(accepted.requireRotation()) {
                assertNull(output)
                assertEquals(RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM), resume)
            }
            assertEquals(0, fixture.colorDraws)
        }

    @Test
    fun `paused first enable survives reopening and remains due when Pro returns`() {
        exercise { fixture ->
            val edit = fixture.enableRotation(entitlement = LicenseEntitlement.UNLICENSED)
            val accepted = fixture.acceptDraft(edit)
            with(accepted.requireRotation()) {
                assertEquals(RotationResume.ImmediateEnable, resume)
                assertEquals(RuntimeOwner(edit.target, accepted.currents.global.revision), owner)
            }
            assertNull(fixture.preparedRotation)
            assertEquals(0, fixture.colorDraws)
        }

        StudioAppearanceStore(openStudioFiles(directory)).use { reopened ->
            val document = assertIs<StoreLoad.Ready>(reopened.load()).document
            val checkpoint = document.requireRotation()
            assertEquals(RotationResume.ImmediateEnable, checkpoint.resume)
            assertEquals(RotationTimingPlan.StepDue, planRotationTiming(checkpoint, 6, ROTATION_COMPLETED_AT))
        }
    }

    @Test
    fun `enabled profile handoff retains the appointment and discards the outgoing color`() =
        exercise(document = rotationProfilesDocument()) { fixture ->
            val before = fixture.acceptDraft(fixture.enableRotation())
            val previous = before.requireRotation()
            requireNotNull(previous.output)

            val incoming = fixture.acceptDraft(selectRotationProfile(before, ENABLED_PROFILE), NEXT)

            with(incoming.requireRotation()) {
                assertEquals(previous.schedule, schedule)
                assertRotationPosition(previous, this)
                assertEquals(RuntimeOwner(StudioTarget.Global, incoming.currents.global.revision), owner)
                assertNull(output)
            }
            assertNull(fixture.preparedRotation)
        }

    @Test
    fun `profile Off then On switches to a full interval without an immediate step`() =
        withApplyFixture(rotationProfilesDocument()) { fixture ->
            val before = withTimeout(APPLY_TIMEOUT) { fixture.acceptDraft(fixture.enableRotation()) }
            val off =
                withTimeout(APPLY_TIMEOUT) {
                    fixture.acceptDraft(selectRotationProfile(before, DISABLED_PROFILE), NEXT)
                }
            val on =
                withTimeout(APPLY_TIMEOUT) {
                    fixture.acceptDraft(selectRotationProfile(off, ENABLED_PROFILE), AFTER)
                }

            val checkpoint = on.requireRotation()
            val previous = before.requireRotation()
            assertRotationPosition(previous, checkpoint)
            assertEquals(RotationResume.FullInterval(FullIntervalReason.INTERRUPTED_HANDOFF), checkpoint.resume)
            assertNull(fixture.preparedRotation)
            val resumed = assertIs<RotationTimingPlan.Persist>(planRotationTiming(checkpoint, 1, ROTATION_COMPLETED_AT))
            assertEquals(ROTATION_COMPLETED_AT + 3_600_000, resumed.checkpoint.schedule?.deadlineEpochMillis)
        }

    @Test
    fun `Follow release leaves the full interval for the eligible scheduler`() =
        exercise { fixture ->
            val enabled = fixture.enableRotation()
            val followEdit = editRotation(enabled, "followSystemAccent", RawValue.BooleanValue(true))
            val following = fixture.acceptDraft(followEdit)
            val session = following.sessions.single()
            val edit = editRotation(session, "followSystemAccent", RawValue.BooleanValue(false))

            val accepted = fixture.acceptDraft(edit, NEXT)

            val checkpoint = accepted.requireRotation()
            assertEquals(RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM), checkpoint.resume)
            assertNull(fixture.preparedRotation)
            assertEquals(0L, checkpoint.successfulStepSerial)
            val resumed = assertIs<RotationTimingPlan.Persist>(planRotationTiming(checkpoint, 6, ROTATION_COMPLETED_AT))
            assertEquals(ROTATION_COMPLETED_AT + 21_600_000, resumed.checkpoint.schedule?.deadlineEpochMillis)
        }

    @Test
    fun `enabling on another theme accepts a cadence without drawing a color`() =
        exercise { fixture ->
            val edit = fixture.enableRotation(variant = null)
            val accepted = fixture.acceptDraft(edit)

            with(accepted.requireRotation()) {
                assertEquals(RotationResume.ExternalCadence, resume)
                val (scheduledAtEpochMillis, deadlineEpochMillis) = requireNotNull(schedule)
                assertEquals(ROTATION_COMPLETED_AT, scheduledAtEpochMillis)
                assertEquals(ROTATION_COMPLETED_AT + 21_600_000, deadlineEpochMillis)
            }
            assertNull(fixture.preparedRotation)
            assertEquals(0, fixture.colorDraws)
        }

    @Test
    fun `choosing an enabled profile under an external theme defers the full interval`() =
        exercise(document = rotationProfilesDocument()) { fixture ->
            fixture.enableRotation(variant = null)
            val opened = journalRecord(fixture.initial)
            val profile = fixture.initial.catalog.single { it.id == ENABLED_PROFILE }
            val current = fixture.initial.currents.global
            val work = StudioDraftPolicy.select(opened.work, profile, DraftId(profile.id.value), current)

            val accepted = fixture.acceptDraft(opened.copy(work = work))

            with(accepted.requireRotation()) {
                assertEquals(RotationResume.FullInterval(FullIntervalReason.INTERRUPTED_HANDOFF), resume)
                assertNull(schedule)
            }
            assertNull(fixture.preparedRotation)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
        }

    @Test
    fun `disabling rotation after a manual accent keeps the last appointment and color preference`() =
        exercise { fixture ->
            val rotating = fixture.acceptDraft(fixture.enableRotation())
            val checkpoint = rotating.requireRotation()
            val color = AccentHex.unsafeOf("#5CCFE6")
            val edited = chooseAccent(rotating.sessions.single(), AyuVariant.MIRAGE, color)
            val recolored = fixture.acceptDraft(edited, NEXT)
            val acceptedSession = recolored.sessions.single()
            val disable = editRotation(acceptedSession, "accentRotationEnabled", RawValue.BooleanValue(false))

            val disabled = fixture.acceptDraft(disable, AFTER)

            with(recolored.requireRotation()) {
                assertNull(output)
                assertEquals(RuntimeOwner(StudioTarget.Global, recolored.currents.global.revision), owner)
            }
            with(disabled.requireRotation()) {
                assertEquals(RuntimeOwner(StudioTarget.Global, disabled.currents.global.revision), owner)
                assertEquals(checkpoint.schedule, schedule)
                assertRotationPosition(checkpoint, this)
                assertNull(output)
            }
            assertEquals(color, StudioAccentEditing.sample(disabled.currents.global.appearance, AyuVariant.MIRAGE))
            assertEquals(StoreLoad.Ready(disabled), fixture.store.load())
        }

    @Test
    fun `editing another variant keeps the generated accent bound to the accepted appearance`() =
        exercise { fixture ->
            val rotating = fixture.acceptDraft(fixture.enableRotation())
            val checkpoint = rotating.requireRotation()
            val previous = requireNotNull(checkpoint.output)
            val color = AccentHex.unsafeOf("#DFBFFF")
            val edited = chooseAccent(rotating.sessions.single(), AyuVariant.DARK, color)

            val accepted = fixture.acceptDraft(edited, NEXT)

            val updated = accepted.requireRotation()
            val owner = RuntimeOwner(StudioTarget.Global, accepted.currents.global.revision)
            assertEquals(checkpoint.copy(owner = owner, output = previous.copy(owner = owner)), updated)
            assertEquals(color, StudioAccentEditing.sample(accepted.currents.global.appearance, AyuVariant.DARK))
            assertNull(fixture.preparedRotation)
        }

    @Test
    fun `a checkpoint for the previously focused project cannot drive a new Apply`() {
        val initial = rotationDocument()
        val project = StudioProjectRecord(StudioProjectKey("previous"), "Previous", initial.currents.global)
        val owner = RuntimeOwner(StudioTarget.Project(project.key), project.current.revision)
        val checkpoint = initial.requireRotation().copy(owner = owner)
        val document =
            initial.copy(
                currents = initial.currents.copy(projects = StudioList(listOf(project))),
                runtime = initial.runtime.copy(rotation = checkpoint),
            )
        exercise(document) { fixture ->
            val enabled = fixture.enableRotation()
            val edit = editRotation(enabled, "accentRotationMode", RawValue.Text("RANDOM"))

            val execution = fixture.applyDraft(edit)

            val reason = RotationStepRestoration.CompletionBlocked(RotationStepBlock.OWNER_CHANGED)
            assertEquals(ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.Rotation(reason)), execution)
            assertEquals(listOf("flush"), fixture.events)
            assertEquals(0, fixture.colorDraws)
            assertNull(fixture.preparedRotation)
            fixture.assertUnchanged(edit)
            val stored = assertIs<StoreLoad.Ready>(fixture.store.load()).document
            assertEquals(document.runtime, stored.runtime)
        }
    }

    @Test
    fun `a journaled rotation keeps its output after a lost commit acknowledgement and applies once`() =
        exercise(document = rotationDocument(retainAccent = true)) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.publicationFault = PublicationFault.ACKNOWLEDGEMENT_LOST

            val execution = fixture.applyRotation(prepared)
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            assertNull(execution.failure)
            val checkpoint = accepted.requireRotation()
            with(prepared.phase.work.candidate) {
                assertEquals(hex, checkpoint.output?.hex)
                assertEquals(nextCursor, checkpoint.sequenceCursorRaw)
            }
            with(checkpoint) {
                assertEquals(1L, successfulStepSerial)
                assertEquals(ROTATION_COMPLETED_AT, lastSuccessfulStepEpochMillis)
                assertEquals(ROTATION_COMPLETED_AT, schedule?.scheduledAtEpochMillis)
            }
            assertEquals(
                fixture.initial,
                accepted.copy(header = fixture.initial.header, runtime = fixture.initial.runtime),
            )
            assertEquals(
                requireNotNull(fixture.initial.runtime.effectiveContinuation).copy(accent = null),
                accepted.runtime.effectiveContinuation,
            )
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertEquals(execution, fixture.applyRotation(prepared))
            assertTrue(fixture.native)
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
        }

    @Test
    fun `applying Glow after a rotation keeps its color with the new Current revision`() =
        verifyGlowApplyKeepsRotation(restoreStep = false)

    @Test
    fun `applying Glow after a restored rotation keeps the same retry and retained Accent`() =
        verifyGlowApplyKeepsRotation(restoreStep = true)

    private fun verifyGlowApplyKeepsRotation(restoreStep: Boolean) =
        exercise(document = rotationDocument(retainAccent = true)) { fixture ->
            fixture.failApply = restoreStep
            val step = fixture.applyRotation(fixture.prepareRotation())
            val before = assertIs<ApplySettlement.Accepted>(step.settlement).document
            val previous = before.requireRotation()
            if (restoreStep) {
                requireNotNull(previous.retry)
                requireNotNull(before.runtime.effectiveContinuation?.accent)
            } else {
                requireNotNull(previous.output)
            }

            fixture.failApply = false
            val result = fixture.applyDraft(editedJournalRecord(before), NEXT)
            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val revision = accepted.currents.global.revision
            assertEquals(before.currents.global.revision + 1, revision)
            assertEquals(before.currents.global.appearance.accent, accepted.currents.global.appearance.accent)
            val owner = RuntimeOwner(StudioTarget.Global, revision)
            val expected =
                previous.copy(
                    owner = owner,
                    output = previous.output?.copy(owner = owner),
                    retry = previous.retry?.let { it.copy(candidate = it.candidate.copy(owner = owner)) },
                )
            assertEquals(before.runtime.copy(rotation = expected), accepted.runtime)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
        }

    @Test
    fun `a failed Accent write restores the recorded field and leaves accepted rotation history alone`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.failApply = true

            val execution = fixture.applyRotation(prepared)
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val rotation = accepted.requireRotation()
            val previous = fixture.initial.requireRotation()
            assertEquals(
                previous,
                rotation.copy(schedule = previous.schedule, resume = previous.resume, retry = previous.retry),
            )
            assertEquals(
                fixture.initial,
                accepted.copy(header = fixture.initial.header, runtime = accepted.runtime.copy(rotation = previous)),
            )
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `rotation whose runtime projection fails rolls back without advancing history`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.projectionFailure = IllegalStateException("Integration state became unavailable")

            val execution = fixture.applyRotation(prepared)

            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            assertPendingRetry(
                prepared.phase.work.candidate,
                fixture.initial.requireRotation(),
                accepted.requireRotation(),
            )
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `rotation whose native theme changed before capture discards the stale step`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.captureFailure = StudioAccentContextChanged("IDE theme changed before Accent capture")

            val execution = fixture.applyRotation(prepared)

            assertEquals(ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost), execution)
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertEquals(listOf("acquire", "release"), fixture.events)
        }

    @Test
    fun `rotation whose native lease expired during projection rolls back without scheduling a retry`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.projectionFailure = IllegalStateException("Integration target was replaced")
            fixture.loseLeaseBeforeCommit = true

            val execution = fixture.applyRotation(prepared)

            assertEquals(ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost), execution)
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `rotation cancelled while staging preserves the previous accepted appearance`() =
        exercise(document = rotationDocument()) { fixture ->
            coroutineScope {
                val prepared = fixture.prepareRotation()
                val attempt = launch(start = CoroutineStart.LAZY) { fixture.applyRotation(prepared) }
                fixture.afterNextStateStaging { attempt.cancel() }
                attempt.start()
                attempt.join()

                assertTrue(attempt.isCancelled)
                assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
                assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
            }
        }

    @Test
    fun `a failed Accent write whose lease was lost does not admit a retry`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.loseLeaseBeforeCommit = true
            fixture.failApply = true

            val result = fixture.applyRotation(prepared)
            assertEquals(ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost), result)
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `a rejected rotation commit retries without recording a successful step`() =
        exercise(document = rotationDocument(retainAccent = true)) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.publicationFault = PublicationFault.REJECTED

            val execution = fixture.applyRotation(prepared)
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val previous = fixture.initial.requireRotation()
            val restored = accepted.requireRotation()
            assertPendingRetry(prepared.phase.work.candidate, previous, restored)
            assertEquals(previous.sequenceCursorRaw, restored.sequenceCursorRaw)
            assertEquals(previous.lastSuccessfulStepEpochMillis, restored.lastSuccessfulStepEpochMillis)
            assertEquals(fixture.initial.runtime.effectiveContinuation, accepted.runtime.effectiveContinuation)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `a journaled Accent step whose lease has expired releases it before the first write`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.expireLeaseBeforePrepare = true

            val execution = fixture.applyRotation(prepared)
            assertEquals(ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost), execution)
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "release"), fixture.events)
        }

    @Test
    fun `pending rotation cleanup settles the same commit without reacquiring its Accent operation`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.loseApplyCleanup = true
            val first = fixture.applyRotation(prepared)
            val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(first.settlement)
            assertFalse(fixture.coordinator.acknowledge(APPLY))

            val finished = assertIs<ApplySettlement.Accepted>(fixture.applyRotation(prepared).settlement)
            assertEquals(pending.document, finished.document)
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
            assertEquals(StoreLoad.Ready(finished.document), fixture.store.load())
        }

    @Test
    fun `a committed Accent step cannot become a retry while its journal still needs cleanup`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.rejectNextCleanup()
            val first = fixture.applyRotation(prepared)
            val accepted = assertIs<ApplySettlement.AcceptedCleanupPending>(first.settlement).document
            val pending = assertIs<StoreLoad.Recovering>(fixture.store.load())

            assertEquals(
                JournalResult.Rejected(StoreIssue.RECOVERY_REQUIRED),
                fixture.store.recordRotationRetry(prepared.journal.token, ROTATION_COMPLETED_AT + 1_000),
            )
            assertEquals(pending, fixture.store.load())
            assertEquals(ApplySettlement.Accepted(accepted), fixture.applyRotation(prepared).settlement)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertTrue(fixture.native)
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
        }

    @Test
    fun `a previously aborted journal cannot reacquire the Accent lease`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            assertEquals(JournalResult.Acknowledged, fixture.store.finishRollback(prepared.journal.token))

            assertIs<ApplySettlement.RecoveryRequired>(fixture.applyRotation(prepared).settlement)
            assertEquals(emptyList(), fixture.events)
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
        }

    @Test
    fun `closing the owner during post-commit settlement keeps the accepted rotation`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.cancelAcceptance = true

            assertFailsWith<CancellationException> { fixture.applyRotation(prepared) }
            val accepted = assertIs<ApplySettlement.Accepted>(fixture.coordinator.outcome(APPLY)?.settlement).document
            assertEquals(
                prepared.phase.work.candidate.hex,
                accepted.runtime.rotation
                    ?.output
                    ?.hex,
            )
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertTrue(fixture.native)
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
        }

    @Test
    fun `failure to capture an Accent lease rolls back the untouched journal`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            val captureFailure = IllegalStateException("The captured window closed before acquiring the lease")
            val (settlement, failure) =
                fixture.coordinator.submitPreparedRotation(
                    prepared,
                    acquire = { throw captureFailure },
                    completedAt = { error("An unstarted step cannot complete") },
                )
            assertEquals(ApplySettlement.NotAccepted, settlement)
            val reported = assertIs<ApplyFailure.Native>(failure).cause
            assertEquals(captureFailure.message, assertIs<IllegalStateException>(reported).message)
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertEquals(emptyList(), fixture.events)
        }

    @Test
    fun `focus moving after the Accent write restores that field before committing rotation history`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.loseLeaseBeforeCommit = true

            val execution = fixture.applyRotation(prepared)
            assertEquals(ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost), execution)
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `expired lease keeps its draft when the state file is temporarily unreadable`() =
        exercise { fixture ->
            fixture.expireLeaseBeforePrepare = true
            val edit = editedJournalRecord(fixture.initial)
            val (settlement, failure) = fixture.applyDraft(edit)
            assertIs<SettlementProblem.Journal>(assertIs<ApplySettlement.RecoveryRequired>(settlement).problem)
            assertEquals(ApplyFailure.LeaseLost, failure)
            assertFalse(fixture.coordinator.acknowledge(APPLY))
            assertEquals(ApplySettlement.NotAccepted, fixture.applyDraft(edit).settlement)
            assertEquals(listOf("flush", "acquire", "release"), fixture.events)
            fixture.assertUnchanged(edit)
            assertTrue(fixture.coordinator.acknowledge(APPLY))
            assertNull(fixture.coordinator.retry(APPLY))
        }

    @Test
    fun `a reducer appointment command writes its checkpoint without acquiring native effects`() =
        exercise(
            document = rotationDocument(resume = RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM)),
        ) { fixture ->
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.PersistCheckpoint>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) })

            val (execution, step) = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            assertNull(step)
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            assertEquals(command.proposed.checkpoint, accepted.runtime.rotation)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertEquals(emptyList(), fixture.events)
        }

    @Test
    fun `a due random command uses one draw and applies the frozen candidate through shared Apply`() =
        exercise(document = rotationDocument()) { fixture ->
            val mode = AccentRotationMode.RANDOM
            val command = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))
            var drawn = 0
            val commands =
                fixture.rotationCommands(
                    observe = { fixture.observeRotation(mode) },
                    randomColor = { variant ->
                        assertEquals(AyuVariant.MIRAGE, variant)
                        drawn++
                        "#AABBCC"
                    },
                )

            val (execution, step) = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            assertEquals("#AABBCC", step?.candidate?.hex)
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            assertEquals(
                "#AABBCC",
                accepted.runtime.rotation
                    ?.output
                    ?.hex,
            )
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertEquals(RotationCommandOutcome.Rejected(RotationStepAdmission.Stale), commands.execute(command))
            assertNull(fixture.coordinator.outcome(APPLY))
            assertEquals(1, drawn)
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
        }

    @Test
    fun `a restored random step saves its candidate and retries it on the next appointment`() =
        exercise(document = rotationDocument(retainAccent = true)) { fixture ->
            val mode = AccentRotationMode.RANDOM
            var operation = APPLY
            var draws = 0
            val commands =
                fixture.rotationCommands(
                    observe = { fixture.observeRotation(mode) },
                    operationId = { operation },
                    randomColor = {
                        draws++
                        "#AABBCC"
                    },
                )
            fixture.failApply = true
            val due = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))

            val (execution, step) = assertIs<RotationCommandOutcome.Executed>(commands.execute(due))
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val rotation = accepted.requireRotation()
            val (candidate, restoredAttempt) = requireNotNull(rotation.retry)
            assertEquals(step?.candidate, candidate)
            assertEquals(APPLY, restoredAttempt)
            with(rotation) {
                assertEquals(due.source.checkpoint.sequenceCursorRaw, sequenceCursorRaw)
                assertEquals(due.source.checkpoint.output, output)
            }
            assertEquals(fixture.initial.currents, accepted.currents)
            assertEquals(fixture.initial.runtime.effectiveContinuation, accepted.runtime.effectiveContinuation)
            assertFalse(fixture.native)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)

            operation = NEXT
            fixture.failApply = false
            val appointment = requireNotNull(rotation.schedule)
            val next =
                assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode, appointment.deadlineEpochMillis))
            val saved =
                with(assertIs<RotationCommandOutcome.Executed>(commands.execute(next))) {
                    val committed = assertIs<ApplySettlement.Accepted>(this.execution.settlement).document
                    assertEquals(candidate, this.step?.candidate)
                    committed
                }
            assertEquals(
                "#AABBCC",
                saved.runtime.rotation
                    ?.output
                    ?.hex,
            )
            assertNull(saved.runtime.rotation?.retry)
            assertEquals(1, draws)
        }

    @Test
    fun `retrying failed publication reuses the same restored attempt`() =
        exercisePendingRotationRetry { fixture, expected ->
            val pending = assertIs<StoreLoad.Recovering>(fixture.store.load())
            assertEquals(
                JournalResult.Acknowledged,
                fixture.store.recordRotationRetry(pending.journal.token, ROTATION_COMPLETED_AT + 1_000),
            )
            assertEquals(pending, fixture.store.load())
            val execution = requireNotNull(fixture.coordinator.retry(APPLY))
            assertEquals(ApplySettlement.Accepted(expected), execution.settlement)
            assertEquals(StoreLoad.Ready(expected), fixture.store.load())
        }

    @Test
    fun `a failed read after native rollback leaves the same rotation ready for recovery`() =
        verifyRotationRetryRecovery(SettlementProblem.Unconfirmed) {
            arm(IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE))
        }

    @Test
    fun `a failed retry journal write keeps the preceding Accent and can resume`() =
        verifyRotationRetryRecovery(SettlementProblem.Journal(StoreIssue.IO)) {
            arm(IoEvent(IoOperation.REPLACE, "pending.xml", IoBoundary.BEFORE))
        }

    @Test
    fun `a written retry survives the readback between journal and state publication`() =
        verifyRotationRetryRecovery(SettlementProblem.Unconfirmed) {
            armAfter(
                IoEvent(IoOperation.REPLACE, "pending.xml", IoBoundary.AFTER),
                IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
            )
        }

    @Test
    fun `a lost acknowledgement after retry publication keeps the same accepted appointment`() =
        exercise(document = rotationDocument()) { fixture ->
            val prepared = fixture.prepareRotation()
            fixture.failApply = true
            fixture.publicationFault = PublicationFault.ACKNOWLEDGEMENT_LOST

            val first = fixture.applyRotation(prepared)
            assertEquals(ApplySettlement.RecoveryRequired(SettlementProblem.Journal(StoreIssue.IO)), first.settlement)
            val published = requireNotNull(assertIs<StoreLoad.Recovering>(fixture.store.load()).document)
            assertEquals(
                prepared.phase.work.candidate,
                published.runtime.rotation
                    ?.retry
                    ?.candidate,
            )

            val recovered = requireNotNull(fixture.coordinator.retry(APPLY))
            assertEquals(ApplySettlement.Accepted(published), recovered.settlement)
            assertEquals(StoreLoad.Ready(published), fixture.store.load())
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    private fun verifyRotationRetryRecovery(
        expected: SettlementProblem,
        inject: FaultingStudioFiles.() -> Unit,
    ) = exercise(document = rotationDocument(retainAccent = true)) { fixture ->
        val prepared = fixture.prepareRotation()
        fixture.failApply = true
        fixture.afterRelease = inject

        val first = fixture.applyRotation(prepared)
        assertEquals(ApplySettlement.RecoveryRequired(expected), first.settlement)
        assertEquals(fixture.initial, assertIs<StoreLoad.Recovering>(fixture.store.load()).document)
        assertFalse(fixture.native)

        val recovered = requireNotNull(fixture.coordinator.retry(APPLY))
        val accepted = assertIs<ApplySettlement.Accepted>(recovered.settlement).document
        assertEquals(
            prepared.phase.work.candidate,
            accepted.runtime.rotation
                ?.retry
                ?.candidate,
        )
        assertEquals(fixture.initial.runtime.effectiveContinuation, accepted.runtime.effectiveContinuation)
        assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
        assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
    }

    @Test
    fun `starting Studio can finish a restored retry whose state replacement was interrupted`() =
        exercisePendingRotationRetry { fixture, expected ->
            fixture.close()
            val files = FaultingStudioFiles(openStudioFiles(directory))
            StudioAppearanceStore(files).use { reopened ->
                val bootstrap = StudioBootstrap(reopened, directory, "/work")
                files.arm(IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.BEFORE))
                val blocked = assertIs<StudioBootstrapResult.Recovering>(bootstrap.load("retry"))
                assertEquals(expected, blocked.state.journal.candidate)

                val boot = assertIs<StudioBootstrapResult.Ready>(bootstrap.load("retry"))
                assertEquals(expected, boot.document)
                assertEquals(StoreLoad.Ready(expected), reopened.load())
            }
        }

    private fun exercisePendingRotationRetry(recover: suspend (Fixture, StudioDocument) -> Unit) =
        exercise(document = rotationDocument()) { fixture ->
            val mode = AccentRotationMode.RANDOM
            fixture.failApply = true
            fixture.publicationFault = PublicationFault.REJECTED
            val due = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))
            val commands =
                fixture.rotationCommands(
                    observe = { fixture.observeRotation(mode) },
                    randomColor = { "#AABBCC" },
                )

            val (execution, step) = assertIs<RotationCommandOutcome.Executed>(commands.execute(due))
            assertIs<ApplySettlement.RecoveryRequired>(execution.settlement)
            val (document, journal) = assertIs<StoreLoad.Recovering>(fixture.store.load())
            assertEquals(fixture.initial, document)
            val expected = journal.candidate
            assertEquals(
                step?.candidate,
                expected.runtime.rotation
                    ?.retry
                    ?.candidate,
            )
            assertFalse(fixture.native)
            recover(fixture, expected)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
        }

    @Test
    fun `the scheduler reads the accepted Accent step before arming its next wake`() =
        exercise(document = rotationDocument()) { fixture ->
            coroutineScope {
                val armed = CompletableDeferred<Long>()
                val scheduler =
                    object : ScheduledThreadPoolExecutor(1) {
                        override fun schedule(
                            command: Runnable,
                            delay: Long,
                            unit: TimeUnit,
                        ): ScheduledFuture<*> =
                            super.schedule(command, delay, unit).also {
                                armed.complete(unit.toMillis(delay))
                            }
                    }
                val mode = AccentRotationMode.PRESET
                val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) })
                var now = ROTATION_COMPLETED_AT
                val runtime =
                    StudioRuntimeCoordinator(
                        queue = fixture.queue,
                        scope = this,
                        observeRotation = { fixture.observeRotation(mode) },
                        clock = { ClockSample(now, 0L) },
                        scheduler = scheduler,
                        execute = { command ->
                            val outcome = commands.execute(command)
                            now += TimeUnit.HOURS.toMillis(1)
                            outcome
                        },
                        reportFault = { error("Unexpected rotation fault: $it") },
                    )
                try {
                    runtime.refreshRotation()
                    assertEquals(TimeUnit.HOURS.toMillis(5), armed.await())
                    val accepted = assertIs<StoreLoad.Ready>(fixture.store.load()).document
                    with(accepted.requireRotation()) {
                        assertEquals(1L, successfulStepSerial)
                        assertEquals(ROTATION_COMPLETED_AT, schedule?.scheduledAtEpochMillis)
                    }
                    assertEquals(fixture.initial.currents, accepted.currents)
                    assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
                } finally {
                    runtime.disposeRotation()
                    scheduler.shutdownNow()
                }
            }
        }

    @Test
    fun `a changed effective context during color generation rejects the old command before writing`() =
        exercise(document = rotationDocument()) { fixture ->
            val mode = AccentRotationMode.RANDOM
            val command = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))
            var followingSystem = false
            val commands =
                fixture.rotationCommands(
                    observe = { fixture.observeRotation(mode, followingSystem) },
                    randomColor = {
                        followingSystem = true
                        "#AABBCC"
                    },
                )
            assertEquals(RotationCommandOutcome.Rejected(RotationStepAdmission.Stale), commands.execute(command))
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertEquals(emptyList(), fixture.events)
        }

    @Test
    fun `cancellation just after preparing a command settles its untouched journal`() =
        exercise(document = rotationDocument()) { fixture ->
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) })

            coroutineScope {
                val running = launch(start = CoroutineStart.LAZY) { commands.execute(command) }
                fixture.afterNextPreparation { running.cancel() }
                running.start()
                running.join()
                assertTrue(running.isCancelled)
            }
            assertEquals(
                ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.Cancelled),
                fixture.coordinator.outcome(APPLY),
            )
            assertEquals(StoreLoad.Ready(fixture.initial), fixture.store.load())
            assertFalse(fixture.native)
            assertEquals(listOf("acquire", "release"), fixture.events)
        }

    @Test
    fun `rotation waits for retained Settings cleanup and admits work once it settles`() =
        exercise(document = rotationDocument()) { fixture ->
            fixture.loseApplyCleanup = true
            val prior = fixture.applyDraft(editedJournalRecord(fixture.initial))
            val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(prior.settlement)
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) }, operationId = { NEXT })
            val earlierEvents = fixture.events.toList()

            fixture.failNextCleanupRead()
            assertEquals(
                RotationCommandOutcome.Rejected(RotationStepAdmission.StoreUnavailable(StoreIssue.RECOVERY_REQUIRED)),
                commands.execute(command),
            )
            assertEquals(earlierEvents, fixture.events)
            fixture.loseApplyCleanup = false
            val result = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            val accepted = assertIs<ApplySettlement.Accepted>(result.execution.settlement).document
            assertEquals(pending.document.currents, accepted.currents)
            assertEquals(ApplySettlement.Accepted(pending.document), fixture.coordinator.outcome(APPLY)?.settlement)
            assertNull(fixture.coordinator.outcome(NEXT))
            assertEquals(2, fixture.events.count { it == "apply" })
        }

    @Test
    fun `an appointment settles retained Settings Apply cleanup before reading authority`() =
        exercise(
            document = rotationDocument(resume = RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM)),
        ) { fixture ->
            fixture.loseApplyCleanup = true
            val prior = fixture.applyDraft(editedJournalRecord(fixture.initial))
            val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(prior.settlement)
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.PersistCheckpoint>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) }, operationId = { NEXT })
            val earlierEvents = fixture.events.toList()

            val result = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            with(assertIs<ApplySettlement.Accepted>(result.execution.settlement).document) {
                assertEquals(command.proposed.checkpoint, runtime.rotation)
                assertEquals(pending.document.currents, currents)
            }
            assertEquals(ApplySettlement.Accepted(pending.document), fixture.coordinator.outcome(APPLY)?.settlement)
            assertEquals(earlierEvents, fixture.events)
        }

    @Test
    fun `the next command settles an accepted appointment with a retained journal`() =
        exercise(
            document = rotationDocument(resume = RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM)),
        ) { fixture ->
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.PersistCheckpoint>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) })
            fixture.rejectNextCleanup()

            val first = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(first.execution.settlement)
            val surviving = assertIs<StoreLoad.Recovering>(fixture.store.load())
            assertEquals(pending.document, surviving.document)
            val repeat = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            assertEquals(ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost), repeat.execution)
            val ready = assertIs<StoreLoad.Ready>(fixture.store.load())
            assertEquals(pending.document, ready.document)
            assertNull(fixture.coordinator.outcome(APPLY))
            assertEquals(emptyList(), fixture.events)
        }

    @Test
    fun `retry settles an appointment whose commit acknowledgement was lost`() =
        exercise(
            document = rotationDocument(resume = RotationResume.FullInterval(FullIntervalReason.FOLLOW_SYSTEM)),
        ) { fixture ->
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.PersistCheckpoint>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) })
            fixture.loseNextCommitAcknowledgement()

            val first = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            assertIs<ApplySettlement.RecoveryRequired>(first.execution.settlement)
            val retried = requireNotNull(fixture.coordinator.retry(APPLY))
            val accepted = assertIs<ApplySettlement.Accepted>(retried.settlement).document
            assertEquals(command.proposed.checkpoint, accepted.runtime.rotation)
            assertEquals(fixture.initial.currents, accepted.currents)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertNull(fixture.coordinator.outcome(APPLY))
            assertEquals(emptyList(), fixture.events)
        }

    @Test
    fun `rotation retains an unreadable preparation and rolls it back before the next command`() =
        exercise(document = rotationDocument()) { fixture ->
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) })
            fixture.loseNextPrepareAcknowledgement()

            val first = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            assertIs<ApplySettlement.RecoveryRequired>(first.execution.settlement)
            assertIs<ApplyFailure.Prepare>(first.execution.failure)
            val pending = assertIs<StoreLoad.Recovering>(fixture.store.load())
            assertEquals(fixture.initial, pending.document)
            assertEquals(emptyList(), fixture.events)

            val second = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            val accepted = assertIs<ApplySettlement.Accepted>(second.execution.settlement).document
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertNull(fixture.coordinator.outcome(APPLY))
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
        }

    @Test
    fun `an unresolved rotation stays reachable until a later command settles it without replay`() =
        exercise(document = rotationDocument()) { fixture ->
            fixture.loseApplyCleanup = true
            val mode = AccentRotationMode.PRESET
            val command = assertIs<RotationRuntimeCommand.StepDue>(fixture.issueRotation(mode))
            val commands = fixture.rotationCommands(observe = { fixture.observeRotation(mode) })
            val result = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(result.execution.settlement)
            assertEquals(pending, fixture.coordinator.outcome(APPLY)?.settlement)

            assertEquals(RotationCommandOutcome.Rejected(RotationStepAdmission.Stale), commands.execute(command))
            assertEquals(StoreLoad.Ready(pending.document), fixture.store.load())
            assertNull(fixture.coordinator.outcome(APPLY))
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
        }

    @Test
    fun `scheduled rotation reads accepted parameters and executes through the store`() =
        exercise { fixture ->
            fixture.capabilityRevision = 4
            val draft = fixture.enableRotation()
            val edited = editRotation(draft, "accentRotationIntervalHours", RawValue.Integer(1))
            val readback = fixture.rotationReadback(context = fixture::rotationContext)
            val initial = requireNotNull(readback.observe())
            assertFalse(initial.snapshot.intent.enabled)

            val accepted = fixture.acceptDraft(edited)
            val (snapshot, lease) = requireNotNull(readback.observe())
            val checkpoint = accepted.requireRotation()
            assertEquals(checkpoint, snapshot.checkpoint)
            assertEquals(RotationIntent(true, "PRESET", 1), snapshot.intent)
            assertEquals(AcceptanceLease(accepted.header.revision, 1, 4), lease)

            val due = requireNotNull(checkpoint.schedule).deadlineEpochMillis
            val result = assertIs<RotationCommandOutcome.Executed>(fixture.runDueRotation(readback, due))
            val settled = assertIs<ApplySettlement.Accepted>(result.execution.settlement).document
            with(requireNotNull(readback.observe())) {
                assertEquals(checkpoint.successfulStepSerial + 1, this.snapshot.checkpoint.successfulStepSerial)
                assertEquals(settled.header.revision, this.lease.documentRevision)
            }
            assertEquals(StoreLoad.Ready(settled), fixture.store.load())
        }

    @Test
    fun `capability change after rotation state staging preserves the accepted appearance without a retry`() =
        exercise { fixture ->
            coroutineScope {
                val accepted = fixture.acceptDraft(fixture.enableRotation())
                val deadline = requireNotNull(accepted.runtime.rotation?.schedule).deadlineEpochMillis
                val context = fixture.rotationContext()
                val observed = AtomicReference<RotationReadbackContext?>(context)
                val released = CompletableDeferred<Unit>()
                fixture.events.clear()
                fixture.afterNextStateStaging {
                    observed.set(context.copy(capabilityRevision = context.capabilityRevision + 1))
                }
                fixture.afterRelease = {
                    observed.set(null)
                    released.complete(Unit)
                }
                val scheduler = ScheduledThreadPoolExecutor(1)
                val runtime =
                    fixture.coordinator.bindRotation(
                        StudioRotationBindings(
                            scope = this,
                            clock = { ClockSample(deadline, 0) },
                            scheduler = scheduler,
                            readContext = observed::get,
                            reportFault = { released.completeExceptionally(AssertionError(it)) },
                        ),
                    )
                try {
                    runtime.refreshRotation()
                    withTimeout(5.seconds) { released.await() }
                    fixture.queue.withLock {
                        assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
                        assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
                    }
                } finally {
                    runtime.disposeRotation()
                    scheduler.shutdownNow()
                }
            }
        }

    @Test
    fun `readback uses accepted Follow and the last confirmed entitlement`() =
        exercise { fixture ->
            val enabled = fixture.enableRotation()
            val following = editRotation(enabled, "followSystemAccent", RawValue.BooleanValue(true))
            val accepted = fixture.acceptDraft(following)
            val context = fixture.rotationContext()
            val observation = context.availability
            val unknown = observation.current.copy(entitlement = LicenseEntitlement.UNKNOWN)
            val refreshed = context.copy(availability = observation.copy(current = unknown))
            val readback = fixture.rotationReadback { refreshed }

            val observed = requireNotNull(readback.observe())

            assertEquals(accepted.runtime.rotation, observed.snapshot.checkpoint)
            assertEquals(LicenseEntitlement.LICENSED, observed.snapshot.availability.entitlement)
            assertTrue(observed.snapshot.availability.effectiveFollowSystem)
        }

    @Test
    fun `readback rejects an observation superseded by a new focus generation`() =
        exercise { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val original = fixture.rotationContext()
            val moved = original.copy(target = original.target.copy(generation = 2))
            var observed = original
            val readback = fixture.rotationReadback { observed.also { observed = moved } }

            assertNull(readback.observe())

            val (snapshot, lease) = requireNotNull(readback.observe())
            assertEquals(accepted.runtime.rotation, snapshot.checkpoint)
            assertEquals(RotationTimerGeneration(service = 1, target = 2), snapshot.generation)
            assertEquals(2L, lease.targetGeneration)

            val unavailable = moved.copy(target = moved.target.copy(presence = TargetPresence.UNAVAILABLE))
            val paused = requireNotNull(fixture.rotationReadback { unavailable }.observe())
            assertFalse(paused.snapshot.availability.targetValid)
            assertEquals(snapshot.checkpoint, paused.snapshot.checkpoint)
        }

    @Test
    fun `a fresh Marketplace check renews grace without rewriting editor effects`() {
        val (document, target) = licensedProject(hasSeenPremiumWizard = true)
        exercise(document) { fixture ->
            val renewed = entitlementLoss(target).copy(rawLicense = true)
            val result =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(NEXT) { renewed },
                ).result
            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val runtime = document.runtime.observeEntitlement(true, renewed.observedAtMs)
            assertEquals(document.copy(header = accepted.header, runtime = runtime), accepted)
            assertEquals(document.header.revision + 1, accepted.header.revision)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())

            val offline = renewed.copy(rawLicense = false, observedAtMs = renewed.observedAtMs + 1)
            assertEquals(Submission.NoChanges, fixture.coordinator.submitEntitlement(AFTER) { offline })
            assertTrue(fixture.events.isEmpty())
        }
    }

    @Test
    fun `licensed startup initializes absent defaults even when the license stamp is unchanged`() {
        val (document, target) = licensedProject()
        val workspace = document.shared.workspace
        val (before, after) =
            StudioWorkspaceEditing
                .edits(workspace, WorkspacePanelEvent.Mode(WorkspaceSurface.PROJECT, PanelWidthMode.FIXED))
                .single()
        val records = workspace.records.map { if (it == before) after else it }
        val savedWorkspace = workspace.copy(records = StudioList(records))
        val project = document.currents.projects.single()
        val appearance = project.current.appearance
        val shape = appearance.glow.records.single { it.key == StudioGlowField.SHAPE.key }
        val waveform =
            StudioFieldEdits.edit(shape, FieldPart.Value, FieldValue.Present(RawValue.Text(GlowShape.WAVEFORM.name)))
        val glowRecords = appearance.glow.records.map { if (it == shape) waveform else it }
        val savedGlow = appearance.glow.copy(records = StudioList(glowRecords))
        val savedProject = project.copy(current = project.current.copy(appearance = appearance.copy(glow = savedGlow)))
        val configuredDocument =
            document.copy(
                shared = document.shared.copy(workspace = savedWorkspace),
                currents = document.currents.copy(projects = StudioList(listOf(savedProject))),
            )
        val startup = entitlementLoss(target).copy(rawLicense = true, observedAtMs = 1_000)

        exercise(configuredDocument) { fixture ->
            fixture.captureAllOwners = true
            val execution =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(NEXT, initializeLicensedStartup = true) { startup },
                ).result
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val settings = requireNotNull(StudioLegacyProjection.project(accepted, target)).settings
            assertTrue(settings.everBeenPro)
            assertTrue(settings.proDefaultsApplied)
            assertTrue(settings.workspaceDefaultsApplied)
            assertTrue(settings.hideProjectRootPath)
            assertTrue(settings.hideProjectViewHScrollbar)
            assertEquals(PanelWidthMode.FIXED.name, settings.projectPanelWidthMode)
            assertEquals(PanelWidthMode.AUTO_FIT.name, settings.commitPanelWidthMode)
            assertEquals(PanelWidthMode.AUTO_FIT.name, settings.gitPanelWidthMode)
            val workspaceFields = accepted.shared.workspace.records
            assertEquals(after, workspaceFields.single { it.key == after.key })
            assertTrue(settings.glowSettings().enabled)
            assertEquals(GlowShape.WAVEFORM, settings.glowSettings().shape)
            assertEquals(GlowStyle.SHARP_NEON, settings.glowSettings().style)
            assertEquals(GlowAnimation.BREATHE, settings.glowSettings().animation)
            assertEquals(100, settings.sharpNeonIntensity)
            assertEquals(2, settings.sharpNeonWidth)
            assertEquals(setOf(EffectOwner.GLOW, EffectOwner.WORKSPACE), fixture.appliedOwners.toSet())
            assertEquals(configuredDocument.catalog, accepted.catalog)
            assertEquals(configuredDocument.sessions, accepted.sessions)
            assertEquals(
                configuredDocument.runtime.rotation?.copy(
                    owner = RuntimeOwner(StudioTarget.Global, accepted.currents.global.revision),
                ),
                accepted.runtime.rotation,
            )
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertEquals(
                Submission.NoChanges,
                fixture.coordinator.submitEntitlement(AFTER, initializeLicensedStartup = true) { startup },
            )
        }
    }

    @Test
    fun `a confirmed renewal retains grace when Marketplace goes offline during the native write`() {
        val (document, target) = licensedProject()
        val expired = document.copy(runtime = document.runtime.observeEntitlement(false, 200_000_000))
        exercise(expired) { fixture ->
            val renewed = entitlementLoss(target).copy(rawLicense = true, observedAtMs = 200_001_000)
            val offline = renewed.copy(rawLicense = false, observedAtMs = renewed.observedAtMs + 1)
            val result =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(NEXT) { if (fixture.native) offline else renewed },
                ).result
            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val runtime = expired.runtime.observeEntitlement(true, renewed.observedAtMs)
            assertEquals(expired.copy(header = accepted.header, runtime = runtime), accepted)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertTrue(fixture.native)
        }
    }

    @Test
    fun `entitlement loss reconciles the retained project and accepts recovery with the native state`() {
        val (document, target) = licensedProject()
        exercise(document) { fixture ->
            val loss = entitlementLoss(target).copy(limitations = StudioList(emptyList()))
            assertEquals(
                Submission.NoChanges,
                fixture.coordinator.submitEntitlement(NEXT) { loss.copy(rawLicense = null) },
            )
            assertEquals(
                Submission.NoChanges,
                fixture.coordinator.submitEntitlement(NEXT) { loss.copy(rawLicense = true, observedAtMs = 1_000) },
            )
            assertTrue(fixture.events.isEmpty())

            fixture.captureAllOwners = true
            fixture.rejectNextCleanup()
            val execution =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(NEXT) { loss },
                ).result
            val accepted = assertIs<ApplySettlement.AcceptedCleanupPending>(execution.settlement).document
            assertEquals(LicenseEntitlement.UNLICENSED, accepted.runtime.confirmedEntitlement())
            val header = accepted.header
            assertEquals(document.header.revision + 1, header.revision)
            val runtime = document.runtime.observeEntitlement(false, loss.observedAtMs)
            assertEquals(document.copy(header = header, runtime = runtime), accepted)
            assertEquals(
                listOf(EffectOwner.ACCENT, EffectOwner.SYNTAX, EffectOwner.VCS, EffectOwner.GLOW),
                fixture.appliedOwners,
            )
            val pending = assertIs<StoreLoad.Recovering>(fixture.store.load()).journal
            assertEquals(RecoveryPurpose.NativeChange(NEXT, StudioNativeChange.Appearance), pending.recovery.purpose)
            assertEquals(NEXT, pending.applyRecoveryId())

            val settled = requireNotNull(fixture.coordinator.retry(NEXT))
            assertEquals(ApplySettlement.Accepted(accepted), settled.settlement)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
        }
    }

    @Test
    fun `confirmed entitlement changes reconcile an enabled Workspace effect without rewriting preferences`() {
        val (document, target) = licensedProject(hasSeenPremiumWizard = true)
        val workspace = document.shared.workspace
        val (before, after) =
            StudioWorkspaceEditing
                .edits(workspace, WorkspacePanelEvent.Toggle(WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR, true))
                .single()
        val records = workspace.records.map { if (it == before) after else it }
        val configured = workspace.copy(records = StudioList(records))
        val configuredDocument = document.copy(shared = document.shared.copy(workspace = configured))

        exercise(configuredDocument) { fixture ->
            fixture.captureAllOwners = true
            val loss = entitlementLoss(target).copy(limitations = StudioList(emptyList()))
            val lost =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(NEXT) { loss },
                ).result
            val unlicensed = assertIs<ApplySettlement.Accepted>(lost.settlement).document
            assertEquals(configured, unlicensed.shared.workspace)
            assertEquals(configuredDocument.auxiliary, unlicensed.auxiliary)
            assertEquals(LicenseEntitlement.UNLICENSED, unlicensed.runtime.confirmedEntitlement())
            assertEquals(1, fixture.appliedOwners.count { it == EffectOwner.WORKSPACE })

            val renewal = loss.copy(rawLicense = true, observedAtMs = loss.observedAtMs + 1)
            val regained =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(AFTER) { renewal },
                ).result
            val licensed = assertIs<ApplySettlement.Accepted>(regained.settlement).document
            val expected =
                unlicensed
                    .editUiBoolean("premiumOnboardingShown", false, AFTER.toString())
                    .copy(runtime = unlicensed.runtime.observeEntitlement(true, renewal.observedAtMs))
            assertEquals(expected, licensed)
            assertEquals(configured, licensed.shared.workspace)
            assertEquals(LicenseEntitlement.LICENSED, licensed.runtime.confirmedEntitlement())
            assertEquals(2, fixture.appliedOwners.count { it == EffectOwner.WORKSPACE })
            assertEquals(StoreLoad.Ready(licensed), fixture.store.load())
        }
    }

    @Test
    fun `a rejected renewal preserves the premium wizard history until a later acceptance`() {
        val (document, target) = licensedProject(hasSeenPremiumWizard = true)
        val previous = document.copy(runtime = document.runtime.observeEntitlement(false, 200_000_000))
        val renewal = entitlementLoss(target).copy(rawLicense = true, observedAtMs = 200_001_000)

        exercise(previous) { fixture ->
            fixture.publicationFault = PublicationFault.REJECTED
            val rejected =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(NEXT) { renewal },
                ).result
            assertEquals(ApplySettlement.NotAccepted, rejected.settlement)
            assertEquals(StoreLoad.Ready(previous), fixture.store.load())

            fixture.publicationFault = null
            val retried =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(AFTER) { renewal },
                ).result
            val expected =
                previous
                    .editUiBoolean("premiumOnboardingShown", false, AFTER.toString())
                    .copy(runtime = previous.runtime.observeEntitlement(true, renewal.observedAtMs))
            assertEquals(ApplySettlement.Accepted(expected), retried.settlement)
            assertEquals(StoreLoad.Ready(expected), fixture.store.load())
        }
    }

    @Test
    fun `entitlement observation that changes during the native write keeps the accepted user state`() {
        val (document, target) = licensedProject()
        exercise(document) { fixture ->
            val loss = entitlementLoss(target)
            val renewed = loss.copy(rawLicense = true)
            val execution =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitEntitlement(NEXT) { if (fixture.native) renewed else loss },
                ).result
            assertEquals(ApplySettlement.NotAccepted, execution.settlement)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
            assertFalse(fixture.native)
            assertEquals(StoreLoad.Ready(document), fixture.store.load())
        }
    }

    private fun licensedProject(hasSeenPremiumWizard: Boolean = false): ProjectDocument {
        val (document, target) = focusDocument()
        val runtime = document.runtime.observeEntitlement(true, 1_000L)
        val auxiliary =
            if (hasSeenPremiumWizard) {
                document.editUiBoolean("premiumOnboardingShown", true, document.header.transactionId).auxiliary
            } else {
                document.auxiliary
            }
        return ProjectDocument(document.copy(runtime = runtime, auxiliary = auxiliary), target)
    }

    private fun entitlementLoss(target: StudioTarget.Project): StudioEntitlementObservation =
        StudioEntitlementObservation(
            target = TargetObservation(target, 1, TargetPresence.ACTIVE),
            capabilityRevision = 1,
            rawLicense = false,
            observedAtMs = 200_000_000,
            limitations =
                StudioList(
                    listOf(EffectOwner.ACCENT, EffectOwner.SYNTAX, EffectOwner.VCS).map {
                        EffectLimitation(it, LimitationReason.UNSUPPORTED_PLATFORM)
                    },
                ),
        )

    @Test
    fun `only a refresh for a new project waits for registration`() {
        val first = StudioTarget.Project(StudioProjectKey("Ayu Islands"))
        val second = StudioTarget.Project(StudioProjectKey("Ayu Tools"))
        assertTrue(awaitsAppearance(true, null, first, null))
        assertTrue(awaitsAppearance(true, StudioTarget.Global, first, null))
        assertTrue(awaitsAppearance(true, first, second, null))
        assertFalse(awaitsAppearance(false, null, first, null))
        assertFalse(awaitsAppearance(false, first, second, null))
        assertFalse(awaitsAppearance(true, first, first, null))
        assertFalse(awaitsAppearance(true, first, StudioTarget.Global, null))
    }

    @Test
    fun `only the initial appearance refresh waits for a definitive license`() {
        val project = StudioTarget.Project(StudioProjectKey("Ayu Islands"))
        val global = StudioTarget.Global
        assertTrue(awaitsAppearance(true, null, project, LicenseEntitlement.UNKNOWN))
        assertTrue(awaitsAppearance(true, null, global, LicenseEntitlement.UNKNOWN))
        assertFalse(awaitsAppearance(false, null, project, LicenseEntitlement.UNKNOWN))
        assertFalse(awaitsAppearance(true, global, project, LicenseEntitlement.UNKNOWN))
        assertFalse(awaitsAppearance(true, null, project, LicenseEntitlement.LICENSED))
        assertFalse(awaitsAppearance(true, null, project, LicenseEntitlement.UNLICENSED))
    }

    @Test
    fun `native refresh may retry a lost target or transient read but waits for unsettled recovery`() {
        assertTrue(Submission.Blocked(AcceptanceBlock.TARGET_REPLACED).canRetryAppearanceRefresh())
        assertTrue(Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE).canRetryAppearanceRefresh())
        assertTrue(Submission.StoreUnavailable(StoreIssue.IO).canRetryAppearanceRefresh())
        assertFalse(Submission.Blocked(AcceptanceBlock.READ_ONLY).canRetryAppearanceRefresh())
        assertFalse(Submission.StoreUnavailable(StoreIssue.INVALID_DATA).canRetryAppearanceRefresh())
        assertFalse(Submission.NoChanges.canRetryAppearanceRefresh())
        val rejected = ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost)
        assertTrue(Submission.Admitted(rejected).canRetryAppearanceRefresh())
        assertFalse(Submission.Admitted(rejected.copy(failure = ApplyFailure.Cancelled)).canRetryAppearanceRefresh())
        val unsettled = rejected.copy(settlement = ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed))
        assertFalse(Submission.Admitted(unsettled).canRetryAppearanceRefresh())
    }

    @Test
    fun `appearance refresh retries only a lost owner lease after rollback`() {
        val lost = ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.Effects(OwnerApply.LeaseLost))
        val recovery = ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed)
        assertTrue(Submission.Admitted(lost).canRetryAppearanceRefresh())
        assertFalse(Submission.Admitted(lost.copy(settlement = recovery)).canRetryAppearanceRefresh())

        val write = OwnerApply.OwnerFailed(EffectOwner.ACCENT, IllegalStateException("Failed native write"))
        val receipt = OwnerApply.ReceiptFailed(EffectOwner.ACCENT, StoreIssue.IO)
        for (problem in listOf(write, receipt)) {
            val rejected = Submission.Admitted(lost.copy(failure = ApplyFailure.Effects(problem)))
            assertFalse(rejected.canRetryAppearanceRefresh())
            assertEquals("Effects", rejected.appearanceRefreshProblem())
        }
    }

    @Test
    fun `appearance refresh problems expose the reason without including saved data`() {
        val document = focusDocument().document
        val accepted = ApplyExecution(ApplySettlement.Accepted(document), failure = null)
        val rejected = ApplyExecution(ApplySettlement.NotAccepted, ApplyFailure.LeaseLost)
        val unsettled = ApplyExecution(ApplySettlement.RecoveryRequired(SettlementProblem.Unconfirmed), failure = null)

        val unavailable = Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        assertNull(Submission.NoChanges.appearanceRefreshProblem())
        assertNull(Submission.Admitted(accepted).appearanceRefreshProblem())
        assertEquals("TARGET_UNAVAILABLE", unavailable.appearanceRefreshProblem())
        assertEquals("IO", Submission.StoreUnavailable(StoreIssue.IO).appearanceRefreshProblem())
        assertEquals("LeaseLost", Submission.Admitted(rejected).appearanceRefreshProblem())
        assertEquals("RecoveryRequired", Submission.Admitted(unsettled).appearanceRefreshProblem())
        assertEquals("Recovery", Submission.Recovery("operation-id").appearanceRefreshProblem())
    }

    @Test
    fun `system appearance schedules the native owner for an already active target without editing preferences`() {
        val initial = focusDocument().document
        exercise(initial) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val active = fixture.rotationContext()
            val projection = StudioFocusProjection(syncAppearance = true)
            assertEquals(AcceptancePlan.NoChanges, planFocusHandoff(accepted, active, active, NEXT, projection))

            val system = accepted.shared.system
            val edits = StudioThemeEditing.edit(system, StudioList(emptyList()), StudioThemeEdit.FollowAppearance(true))
            val field = assertIs<SharedIntent.Field>(edits.single())
            val records = system.records.map { if (it.key == field.after.key) field.after else it }
            val shared = accepted.shared.copy(system = system.copy(records = StudioList(records)))
            val following = accepted.copy(shared = shared)
            with(assertIs<AcceptancePlan.Commit>(planFocusHandoff(following, active, active, NEXT, projection))) {
                assertEquals(EffectOwner.SYSTEM, route.owners.first())
                assertTrue(route.syncAppearance)
                assertEquals(following.copy(header = document.header), document)
            }

            val choice = "Ayu Dark (Islands UI)"
            val previous = StudioList(listOf("Ayu Mirage", "Ayu Light"))
            val observed = StudioThemeEditing.observeNativeSelection(previous, choice)
            assertEquals(listOf("Ayu Light", choice), observed)
            assertEquals(observed, StudioThemeEditing.observeNativeSelection(observed, null))
            val manual = StudioFocusProjection(reapplyAccepted = true, observedThemes = observed)
            val disabled = assertIs<AcceptancePlan.Commit>(planFocusHandoff(accepted, active, active, AFTER, manual))
            assertEquals(accepted.shared, disabled.document.shared)
            val confirmed = assertIs<AcceptancePlan.Commit>(planFocusHandoff(following, active, active, AFTER, manual))
            with(confirmed) {
                assertFalse(route.syncAppearance)
                val projected = requireNotNull(StudioLegacyProjection.project(document, StudioTarget.Global))
                assertEquals(choice, projected.settings.lastDarkAppearanceTheme)
                assertEquals("Ayu Light", projected.settings.lastLightAppearanceTheme)
                assertEquals(following.currents, document.currents)
            }

            val external = StudioThemeEditing.observeNativeSelection(observed, "External theme")
            assertEquals(listOf("Ayu Light", choice, "External theme"), external)
            val saved = confirmed.document.shared.system
            assertEquals(saved, StudioThemeEditing.rememberNativeSelections(shared.system, external))
            assertEquals(saved, StudioThemeEditing.rememberNativeSelections(saved, external))
        }
    }

    @Test
    fun `focus hands the retained appointment to the incoming project without changing saved choices`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val checkpoint = accepted.requireRotation()
            requireNotNull(checkpoint.output)
            val previous = fixture.rotationContext()
            val focused = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))
            val readback = fixture.rotationReadback { focused }

            assertNull(readback.observe())
            val execution =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitFocus(previous, focused, NEXT) { focused },
                ).result
            val handedOff = assertIs<ApplySettlement.Accepted>(execution.settlement).document
            val current = requireNotNull(readback.observe()).snapshot
            assertEquals(
                checkpoint.copy(
                    owner =
                        RuntimeOwner(
                            target,
                            document.currents.projects
                                .single()
                                .current.revision,
                        ),
                    output = null,
                ),
                current.checkpoint,
            )
            assertEquals(1, current.intent.intervalHoursRaw)
            with(accepted) {
                assertEquals(currents, handedOff.currents)
                assertEquals(sessions, handedOff.sessions)
                assertEquals(shared, handedOff.shared)
            }
            assertEquals(StoreLoad.Ready(handedOff), fixture.store.load())
            assertNull(fixture.preparedRotation)
            assertEquals(Submission.NoChanges, fixture.coordinator.submitFocus(previous, focused, AFTER) { focused })

            val reapply =
                assertIs<AcceptancePlan.Commit>(
                    planFocusHandoff(handedOff, focused, focused, AFTER, StudioFocusProjection(reapplyAccepted = true)),
                )
            with(reapply) {
                assertEquals(handedOff.copy(header = this.document.header), this.document)
                assertTrue(EffectOwner.ACCENT in route.owners)
                assertNull(rotation)
            }

            val deadline = requireNotNull(checkpoint.schedule).deadlineEpochMillis
            val due =
                transitionRotationRuntime(
                    RotationRuntimeState.Loading,
                    RotationRuntimeEvent.Reconcile(current),
                    ClockSample(deadline, 0),
                )
            val command = assertIs<RotationRuntimeCommand.StepDue>(due.commands.single())
            val commands =
                fixture.rotationCommands(
                    observe = readback::observe,
                    operationId = { AFTER },
                    completedAt = { deadline },
                )
            val step = assertIs<RotationCommandOutcome.Executed>(commands.execute(command))
            val stepped = assertIs<ApplySettlement.Accepted>(step.execution.settlement).document
            with(stepped.requireRotation()) {
                assertEquals(current.checkpoint.owner, owner)
                assertEquals(checkpoint.successfulStepSerial + 1, successfulStepSerial)
                assertEquals(deadline + 3_600_000, schedule?.deadlineEpochMillis)
            }
            assertEquals(handedOff.currents, stepped.currents)
        }
    }

    @Test
    fun `focus after an external theme pause starts a full interval from the incoming profile`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation(variant = null))
            val previous = fixture.rotationContext()
            val available =
                previous.availability.copy(
                    current = previous.availability.current.copy(variant = AyuVariant.MIRAGE),
                )
            val focused =
                previous.copy(
                    target = TargetObservation(target, 2, TargetPresence.ACTIVE),
                    availability = available,
                )

            val result =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitFocus(previous, focused, NEXT) { focused },
                ).result

            val handedOff = assertIs<ApplySettlement.Accepted>(result.settlement).document
            val checkpoint = handedOff.requireRotation()
            assertEquals(RotationResume.FullInterval(FullIntervalReason.INTERRUPTED_HANDOFF), checkpoint.resume)
            assertEquals(accepted.runtime.rotation?.successfulStepSerial, checkpoint.successfulStepSerial)
            assertNull(checkpoint.output)
            assertNull(fixture.preparedRotation)
            val resumed = assertIs<RotationTimingPlan.Persist>(planRotationTiming(checkpoint, 1, ROTATION_COMPLETED_AT))
            assertEquals(ROTATION_COMPLETED_AT + 3_600_000, resumed.checkpoint.schedule?.deadlineEpochMillis)
        }
    }

    @Test
    fun `focus that moves again after prepare changes neither native appearance nor the appointment`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val previous = fixture.rotationContext()
            val requested = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))
            var focused = requested
            fixture.events.clear()
            fixture.afterNextPreparation {
                val journal = assertIs<StoreLoad.Recovering>(fixture.store.load()).journal
                assertEquals(RecoveryPurpose.ContextHandoff(NEXT, RotationHandoffKind.FOCUS), journal.recovery.purpose)
                focused = previous.copy(target = previous.target.copy(generation = 3))
            }

            val execution =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitFocus(previous, requested, NEXT) { focused },
                ).result

            assertEquals(ApplySettlement.NotAccepted, execution.settlement)
            assertEquals(listOf("acquire", "release"), fixture.events)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
        }
    }

    @Test
    fun `late focus change discards the staged state and restores native effects`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val previous = fixture.rotationContext()
            val requested = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))
            var focused = requested
            fixture.events.clear()
            fixture.afterNextStateStaging { focused = previous.copy(target = previous.target.copy(generation = 3)) }

            val result =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitFocus(previous, requested, NEXT) { focused },
                ).result

            assertEquals(ApplySettlement.NotAccepted, result.settlement)
            assertEquals(listOf("acquire", "apply", "restore", "release"), fixture.events)
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
        }
    }

    @Test
    fun `pending license observation does not interrupt focus with the same confirmed entitlement`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val previous = fixture.rotationContext()
            val requested = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))
            val availability = requested.availability
            val refreshing =
                availability.copy(
                    current = availability.current.copy(entitlement = LicenseEntitlement.UNKNOWN),
                )
            var focused = requested
            fixture.afterNextPreparation { focused = requested.copy(availability = refreshing) }

            val result =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitFocus(previous, requested, NEXT) { focused },
                ).result

            val handedOff = assertIs<ApplySettlement.Accepted>(result.settlement).document
            assertRotationSchedule(accepted, handedOff)
        }
    }

    @Test
    fun `focus onto a project with rotation Off retains the last appointment without issuing a step`() {
        val (document, target) = focusDocument(DISABLED_PROFILE)
        exercise(document) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val previous = fixture.rotationContext()
            val focused = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))

            val result =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitFocus(previous, focused, NEXT) { focused },
                ).result

            val handedOff = assertIs<ApplySettlement.Accepted>(result.settlement).document
            with(handedOff.requireRotation()) {
                assertRotationSchedule(accepted, handedOff)
                assertEquals(accepted.runtime.rotation?.successfulStepSerial, successfulStepSerial)
                assertNull(output)
            }
            assertNull(fixture.preparedRotation)
            val readback = requireNotNull(fixture.rotationReadback { focused }.observe())
            assertFalse(readback.snapshot.intent.enabled)
            assertEquals(handedOff.currents, accepted.currents)
        }
    }

    @Test
    fun `focus applies supported effects when the incoming font cannot be applied`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            val before = fixture.acceptDraft(fixture.enableRotation())
            val previous = fixture.rotationContext()
            val focused = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))
            val limitation = EffectLimitation(EffectOwner.FONT, LimitationReason.UNSUPPORTED_PLATFORM)
            val limitations = StudioList(listOf(limitation))
            fixture.events.clear()
            fixture.afterNextPreparation {
                val journal = assertIs<StoreLoad.Recovering>(fixture.store.load()).journal
                assertEquals(listOf(limitation), journal.recovery.limitations.toList())
                assertTrue(EffectOwner.ACCENT in journal.recovery.owners)
                assertFalse(EffectOwner.FONT in journal.recovery.owners)
            }

            val result =
                assertIs<Submission.Admitted<ApplyExecution>>(
                    fixture.coordinator.submitFocus(
                        previous,
                        focused,
                        NEXT,
                        StudioFocusProjection(limitations = limitations),
                    ) { focused },
                ).result

            val accepted = assertIs<ApplySettlement.Accepted>(result.settlement).document
            assertEquals(before.currents, accepted.currents)
            assertRotationSchedule(before, accepted)
            assertEquals(listOf("acquire", "apply", "accept", "release"), fixture.events)
        }
    }

    @Test
    fun `focus rejects an obsolete or unavailable window before preparing effects`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val previous = fixture.rotationContext()
            val focused = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))
            val active = previous.copy(target = previous.target.copy(generation = 3))
            fixture.events.clear()
            assertEquals(
                Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                fixture.coordinator.submitFocus(previous, focused, NEXT) { active },
            )
            val restarted = focused.copy(serviceGeneration = previous.serviceGeneration + 1)
            assertEquals(
                Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                fixture.coordinator.submitFocus(previous, restarted, NEXT) { restarted },
            )
            val unavailable = focused.copy(target = focused.target.copy(presence = TargetPresence.UNAVAILABLE))
            assertEquals(
                Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE),
                fixture.coordinator.submitFocus(previous, unavailable, NEXT) { unavailable },
            )
            assertEquals(StoreLoad.Ready(accepted), fixture.store.load())
            assertTrue(fixture.events.isEmpty())
        }
    }

    private data class ProjectDocument(
        val document: StudioDocument,
        val target: StudioTarget.Project,
    )

    private fun focusDocument(profileId: ProfileId = ENABLED_PROFILE): ProjectDocument {
        val initial = rotationProfilesDocument()
        val profile = initial.catalog.single { it.id == profileId }
        val key = StudioProjectKey("focused")
        val project = StudioProjectRecord(key, "Focused", initial.currents.global.copy(appearance = profile.appearance))
        val document = initial.copy(currents = initial.currents.copy(projects = StudioList(listOf(project))))
        return ProjectDocument(document, StudioTarget.Project(key))
    }

    @Test
    fun `readback and focus wait while an actual rotation is pending recovery`() {
        val (document, target) = focusDocument()
        exercise(document) { fixture ->
            fixture.acceptDraft(fixture.enableRotation())
            val reader = fixture.rotationReadback(context = fixture::rotationContext)
            val (snapshot, lease) = requireNotNull(reader.observe())
            val due = requireNotNull(snapshot.checkpoint.schedule).deadlineEpochMillis
            val transition =
                transitionRotationRuntime(
                    RotationRuntimeState.Loading,
                    RotationRuntimeEvent.Reconcile(snapshot),
                    ClockSample(due, 0),
                )
            val command = assertIs<RotationRuntimeCommand.StepDue>(transition.commands.single())
            val prepared =
                prepareRotationStep(
                    fixture.store,
                    command,
                    snapshot,
                    lease,
                    RotationStepAttempt(NEXT),
                )
            val pending = assertIs<RotationStepAdmission.Prepared>(prepared).journal

            assertNull(reader.observe())
            val previous = fixture.rotationContext()
            val focused = previous.copy(target = TargetObservation(target, 2, TargetPresence.ACTIVE))
            fixture.events.clear()
            val result = fixture.coordinator.submitFocus(previous, focused, AFTER) { focused }
            assertEquals(Submission.Recovery(pending.token.transactionId), result)
            assertEquals(pending, assertIs<StoreLoad.Recovering>(fixture.store.load()).journal)
            assertTrue(fixture.events.isEmpty())
        }
    }

    @Test
    fun `a read only rotation store reports the issue without a lease`() =
        exercise { fixture ->
            val accepted = fixture.acceptDraft(fixture.enableRotation())
            val issues = mutableListOf<StoreIssue>()
            val reader = fixture.rotationReadback(issues::add, fixture::rotationContext)
            fixture.failNextCleanupRead()

            assertNull(reader.observe())

            assertEquals(listOf(StoreIssue.IO), issues)
            assertEquals(accepted.runtime.rotation, requireNotNull(reader.observe()).snapshot.checkpoint)
        }

    private suspend fun Fixture.applyDraft(
        edit: StudioSessionRecord,
        operation: UUID = APPLY,
    ): ApplyExecution =
        assertIs<Submission.Admitted<ApplyExecution>>(coordinator.submit(ApplyRequest(edit, 1), operation)).result

    private suspend fun Fixture.acceptDraft(
        edit: StudioSessionRecord,
        operation: UUID = APPLY,
    ): StudioDocument = assertIs<ApplySettlement.Accepted>(applyDraft(edit, operation).settlement).document

    private fun rotationProfilesDocument(): StudioDocument {
        val initial = rotationDocument()
        val session = journalRecord(initial)
        val enabled = editRotation(session, "accentRotationEnabled", RawValue.BooleanValue(true))
        val shorter = editRotation(enabled, "accentRotationIntervalHours", RawValue.Integer(1))
        val draft = shorter.work.drafts.single()
        val enabledProfile = ProfileDefinition.User(ENABLED_PROFILE, "Active", draft.appearance, 1)
        val disabledProfile = ProfileDefinition.User(DISABLED_PROFILE, "Paused", initial.currents.global.appearance, 1)
        return initial.copy(catalog = StudioList(initial.catalog + listOf(enabledProfile, disabledProfile)))
    }

    private fun selectRotationProfile(
        document: StudioDocument,
        profileId: ProfileId,
    ): StudioSessionRecord {
        val session = document.sessions.single()
        val profile = document.catalog.single { it.id == profileId }
        val work = StudioDraftPolicy.select(session.work, profile, DraftId(profileId.value), document.currents.global)
        return session.copy(generation = session.generation + 1, work = work)
    }

    private fun Fixture.enableRotation(
        entitlement: LicenseEntitlement = LicenseEntitlement.LICENSED,
        variant: AyuVariant? = AyuVariant.MIRAGE,
    ): StudioSessionRecord {
        val availability =
            RotationAvailability(
                entitlement = entitlement,
                effectiveFollowSystem = false,
                variant = variant,
                targetValid = true,
                recoveryPending = false,
            )
        rotationAvailability = RotationAvailabilityObservation(availability, entitlement)
        return editRotation(
            journalRecord(initial),
            "accentRotationEnabled",
            RawValue.BooleanValue(true),
            RotationAcceptanceOrigin.EXPLICIT_ROTATION_ENABLE,
        )
    }

    private fun editRotation(
        session: StudioSessionRecord,
        field: String,
        value: RawValue,
        origin: RotationAcceptanceOrigin = RotationAcceptanceOrigin.LOCAL_ROTATION_EDIT,
    ): StudioSessionRecord {
        val edited =
            StudioDraftPolicy.edit(
                session.work.drafts.single(),
                FieldAddress(LegacyFieldKey(LegacyStore.SETTINGS, field)),
                FieldValue.Present(value),
                origin,
            )
        return session.copy(
            generation = session.generation + 1,
            work = session.work.copy(drafts = StudioList(listOf(edited))),
        )
    }

    private fun chooseAccent(
        session: StudioSessionRecord,
        variant: AyuVariant,
        color: AccentHex,
    ): StudioSessionRecord {
        val draft = StudioAccentEditing.choose(session.work.drafts.single(), variant, color)
        return session.copy(
            generation = session.generation + 1,
            work = session.work.copy(drafts = StudioList(listOf(draft))),
        )
    }

    private suspend fun Fixture.applyAndAssertRollback(): ApplyFailure? {
        val edit = editedJournalRecord(initial)
        val (settlement, failure) = applyDraft(edit)
        assertEquals(ApplySettlement.NotAccepted, settlement)
        assertEquals(listOf("flush", "acquire", "apply", "restore", "release"), events)
        assertUnchanged(edit)
        return failure
    }

    private fun Fixture.assertUnchanged(edit: StudioSessionRecord) {
        with(assertIs<StoreLoad.Ready>(store.load()).document) {
            assertEquals(initial.currents, currents)
            assertEquals(listOf(edit), sessions)
        }
        assertFalse(native)
    }

    private fun Fixture.assertAccepted(
        edit: StudioSessionRecord,
        execution: ApplyExecution,
    ) {
        val stored = assertIs<StoreLoad.Ready>(store.load()).document
        assertEquals(assertIs<ApplySettlement.Accepted>(execution.settlement).document, stored)
        assertNull(execution.failure)
        assertTrue(native)
        assertEquals(listOf("flush", "acquire", "apply", "accept", "release"), events)
        val draft = edit.work.drafts.single()
        val expected =
            initial.currents.global.appearance
                .copy(glow = draft.appearance.glow)
        assertEquals(expected, stored.currents.global.appearance)
        assertEquals(initial.currents.projects, stored.currents.projects)
        assertEquals(initial.catalog, stored.catalog)
        assertEquals(initial.shared, stored.shared)
        assertEquals(initial.auxiliary, stored.auxiliary)
        with(stored.sessions.single()) {
            assertEquals(edit.id, id)
            assertEquals(edit.target, target)
            assertEquals(edit.generation + 1, generation)
            assertEquals(stored.header.revision, baseDocumentRevision)
            assertEquals(edit.work.selected, work.selected)
            assertEquals(
                draft.copy(base = stored.currents.global, appearance = expected, tracking = DraftTracking(expected)),
                work.drafts.single(),
            )
        }
    }

    private fun exercise(
        document: StudioDocument = catalogTestDocument(),
        cancelSettlementTimeout: Duration = DEFAULT_SETTLEMENT_TIMEOUT,
        block: suspend (Fixture) -> Unit,
    ) = withApplyFixture(document, cancelSettlementTimeout) { fixture ->
        withTimeout(APPLY_TIMEOUT) { block(fixture) }
    }

    private fun withApplyFixture(
        document: StudioDocument,
        cancelSettlementTimeout: Duration = DEFAULT_SETTLEMENT_TIMEOUT,
        block: suspend (Fixture) -> Unit,
    ) {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            Fixture(directory, dispatcher, document, cancelSettlementTimeout).use { fixture ->
                runBlocking { block(fixture) }
            }
        }
    }

    @Test
    fun `cancelled Apply releases the queue after bounded recovery and retains committed state`() =
        exercise(cancelSettlementTimeout = 250.milliseconds) { fixture ->
            fixture.pauseRelease = true
            val edit = editedJournalRecord(fixture.initial)
            coroutineScope {
                val apply = launch { fixture.coordinator.submit(ApplyRequest(edit, 1), APPLY) }
                fixture.releaseStarted.await()
                apply.cancel()
                val finished =
                    withTimeoutOrNull(2.seconds) {
                        apply.join()
                        true
                    }
                fixture.resumeRelease.complete(Unit)
                assertEquals(true, finished)
            }
            val pending =
                assertIs<ApplySettlement.AcceptedCleanupPending>(fixture.coordinator.outcome(APPLY)?.settlement)
            fixture.pauseRelease = false
            fixture.assertAccepted(edit, fixture.finishTimedOutCleanup(pending))
        }

    private suspend fun Fixture.finishTimedOutCleanup(pending: ApplySettlement.AcceptedCleanupPending): ApplyExecution {
        assertEquals(SettlementProblem.TimedOut, pending.problem)
        assertFalse(coordinator.acknowledge(APPLY))
        val completed = requireNotNull(coordinator.retry(APPLY))
        assertEquals(ApplySettlement.Accepted(pending.document), completed.settlement)
        return completed
    }

    private class Fixture(
        directory: Path,
        private val dispatcher: CoroutineDispatcher,
        val initial: StudioDocument,
        cancelSettlementTimeout: Duration,
    ) : AutoCloseable {
        private val faultingFiles = FaultingStudioFiles(openStudioFiles(directory))
        private val files = Faults(faultingFiles)
        val store = StudioAppearanceStore(files)
        val events = mutableListOf<String>()
        val appliedOwners = mutableListOf<EffectOwner>()
        var captureAllOwners = false
        var native = false
        var rotationAvailability: RotationAvailabilityObservation? = null
        var preparedRotation: RotationCandidate? = null
        var nativeAccentHex: String? = null
        var capabilityRevision = 1L
        var colorDraws = 0
        var failApply = false
        var cancelAcceptance = false
        var loseApplyCleanup = false
        var loseApplyPrepare = false
        var loseLeaseBeforeCommit = false
        var loseLeaseOnCommitDispatch = false
        var loseLeaseAfterStateStaging = false
        var expireLeaseBeforePrepare = false
        var captureFailure: RuntimeException? = null
        var projectionFailure: RuntimeException? = null
        var publicationFault: PublicationFault? = null
        var afterRelease: (FaultingStudioFiles.() -> Unit)? = null
        var cancelAfterJournalRemoval = false
        private val holdCleanupRetry = AtomicBoolean()
        var pauseRelease = false
        val releaseStarted = CompletableDeferred<Unit>()
        val resumeRelease = CompletableDeferred<Unit>()
        var expectPriorSettledOnFlush = false
        val queue = Mutex()
        private var leaseValid = true
        private val invalidateOnNextIo = AtomicBoolean()
        private val ioDispatcher =
            object : CoroutineDispatcher() {
                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) {
                    dispatcher.dispatch(context) {
                        if (holdCleanupRetry.getAndSet(false)) {
                            val cancellation = Job(context.job)
                            runBlocking { withTimeoutOrNull(2.seconds) { cancellation.join() } }
                            cancellation.cancel()
                        }
                        if (invalidateOnNextIo.getAndSet(false)) leaseValid = false
                        block.run()
                    }
                }
            }
        private val drafts = StudioDraftStore(store)
        val coordinator: StudioApplyCoordinator

        init {
            assertEquals(StoreLoad.Empty, store.load())
            assertEquals(JournalResult.Acknowledged, store.preserveSource(initial.header.migration))
            val bootstrap = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
            val token = assertIs<PrepareResult.Prepared>(store.prepare(-1, initial, bootstrap)).token
            assertIs<CommitResult.Committed>(store.commit(token, initial.runtime))
            assertEquals(JournalResult.Acknowledged, store.finishAccepted(token))
            coordinator =
                StudioApplyCoordinator(
                    store,
                    queue,
                    ioDispatcher,
                    flush = { record ->
                        if (expectPriorSettledOnFlush) {
                            assertIs<ApplySettlement.Accepted>(
                                coordinator.outcome(APPLY)?.settlement,
                            )
                        }
                        queue.withLock {
                            events.add("flush")
                            drafts.save(record, "draft-${events.size}")
                        }
                    },
                    observe = { request, _ ->
                        ApplyInputs(
                            ApplyContext(
                                AcceptanceObservation(
                                    AuthorityStatus.READY,
                                    TargetObservation(request.session.target, 1, TargetPresence.ACTIVE),
                                ),
                                StudioList(emptyList()),
                            ),
                            EffectObservation(capabilityRevision, rotationAvailability = rotationAvailability),
                        )
                    },
                    leases =
                        StudioApplyLeases(
                            acquire = { plan ->
                                assertTrue(queue.isLocked)
                                events.add("acquire")
                                files.losePrepare = loseApplyPrepare
                                if (expireLeaseBeforePrepare) {
                                    leaseValid = false
                                    files.readFailurePath = "state.xml"
                                }
                                if (rotationAvailability == null) {
                                    lease()
                                } else {
                                    val checkpoint = plan.document.runtime.rotation
                                    val output = checkpoint?.output
                                    lease(EffectOwner.ACCENT, output?.hex, onlyAccent = true)
                                }
                            },
                            recover = { _, _ -> error("Live Apply still owns the recovery handles") },
                        ),
                    cancelSettlementTimeout = cancelSettlementTimeout,
                    rotationApply =
                        StudioRotationApply(
                            wallTime = { ROTATION_COMPLETED_AT },
                            randomColor = {
                                colorDraws += 1
                                FIXTURE_ROTATION_COLOR
                            },
                        ),
                )
        }

        fun prepareRotation(): RotationStepAdmission.Prepared {
            val (snapshot, lease) = requireNotNull(observeRotation(AccentRotationMode.PRESET))
            val request = assertIs<RotationRuntimeCommand.StepDue>(issueRotation(AccentRotationMode.PRESET))
            return assertIs<RotationStepAdmission.Prepared>(
                prepareRotationStep(
                    store,
                    request,
                    snapshot,
                    lease,
                    RotationStepAttempt(APPLY),
                ),
            )
        }

        fun observeRotation(
            mode: AccentRotationMode,
            followingSystem: Boolean = false,
        ): RotationObservation? {
            val accepted = (store.load() as? StoreLoad.Ready)?.document ?: return null
            val snapshot =
                RotationRuntimeSnapshot(
                    checkpoint = accepted.requireRotation(),
                    intent = RotationIntent(true, mode.name, 6),
                    availability =
                        RotationAvailability(
                            LicenseEntitlement.LICENSED,
                            followingSystem,
                            AyuVariant.MIRAGE,
                            targetValid = true,
                            recoveryPending = false,
                        ),
                    generation = RotationTimerGeneration(service = 1, target = 1),
                )
            val stamp = AcceptanceLease(accepted.header.revision, targetGeneration = 1, capabilityRevision = 1)
            return RotationObservation(snapshot, stamp)
        }

        fun rotationContext(): RotationReadbackContext =
            RotationReadbackContext(
                target = TargetObservation(StudioTarget.Global, 1, TargetPresence.ACTIVE),
                capabilityRevision = capabilityRevision,
                availability = requireNotNull(rotationAvailability),
                serviceGeneration = 1,
            )

        fun rotationReadback(
            reportUnavailable: (StoreIssue) -> Unit = {},
            context: suspend () -> RotationReadbackContext?,
        ) = StudioRotationReadback(store, ioDispatcher, context, reportUnavailable)

        fun issueRotation(
            mode: AccentRotationMode,
            epochMillis: Long = 0L,
        ): RotationRuntimeCommand {
            val snapshot = requireNotNull(observeRotation(mode)).snapshot
            val transition =
                transitionRotationRuntime(
                    RotationRuntimeState.Loading,
                    RotationRuntimeEvent.Reconcile(snapshot),
                    ClockSample(epochMillis, 0L),
                )
            return transition.commands.single()
        }

        fun rotationCommands(
            observe: suspend () -> RotationObservation?,
            randomColor: (AyuVariant) -> String = { error("Preset rotation does not require a color draw") },
            operationId: () -> UUID = { APPLY },
            completedAt: () -> Long = { ROTATION_COMPLETED_AT },
        ): StudioRotationCommands =
            StudioRotationCommands(
                store = store,
                submitSchedule = coordinator::submitRotationSchedule,
                ioDispatcher = ioDispatcher,
                observe = observe,
                submitStep = { prepare ->
                    coordinator.submitRotation(
                        prepare,
                        acquire = { rotationLease() },
                        completedAt = completedAt,
                    )
                },
                operationId = operationId,
                randomColor = randomColor,
            )

        suspend fun runDueRotation(
            readback: StudioRotationReadback,
            deadline: Long,
        ): RotationCommandOutcome =
            coroutineScope {
                val settled = CompletableDeferred<RotationCommandOutcome>()
                val commands = rotationCommands(readback::observe, operationId = { NEXT }, completedAt = { deadline })
                val scheduler = ScheduledThreadPoolExecutor(1)
                val runtime =
                    StudioRuntimeCoordinator(
                        queue = queue,
                        scope = this,
                        observeRotation = readback::observe,
                        clock = { ClockSample(deadline, 0) },
                        scheduler = scheduler,
                        execute = { command -> commands.execute(command).also(settled::complete) },
                        reportFault = { fault -> settled.completeExceptionally(AssertionError(fault)) },
                    )
                try {
                    runtime.refreshRotation()
                    settled.await()
                } finally {
                    runtime.disposeRotation()
                    scheduler.shutdownNow()
                }
            }

        suspend fun applyRotation(prepared: RotationStepAdmission.Prepared): ApplyExecution =
            coordinator.submitPreparedRotation(
                prepared,
                acquire = { work ->
                    assertEquals(prepared.phase.work, work)
                    rotationLease()
                },
                completedAt = { ROTATION_COMPLETED_AT },
            )

        private fun rotationLease(): StudioApplyLease {
            assertTrue(queue.isLocked)
            events.add("acquire")
            files.publicationFault = publicationFault
            leaseValid = !expireLeaseBeforePrepare
            return lease(EffectOwner.ACCENT, onlyAccent = true)
        }

        private fun lease(
            effect: EffectOwner = EffectOwner.GLOW,
            accentHex: String? = null,
            onlyAccent: Boolean = false,
        ): StudioApplyLease =
            object : StudioApplyLease {
                override suspend fun qualifies(): Boolean = leaseValid

                override fun qualifiesPublication(): Boolean = leaseValid

                override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
                    if (onlyAccent && owner != EffectOwner.ACCENT) return null
                    if (!captureAllOwners) assertEquals(effect, owner)
                    captureFailure?.let { throw it }
                    return nativeOperation(owner, accentHex)
                }

                override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState {
                    files.publicationFault = publicationFault
                    leaseValid = !loseLeaseBeforeCommit
                    invalidateOnNextIo.set(loseLeaseOnCommitDispatch)
                    if (loseLeaseAfterStateStaging) afterNextStateStaging { leaseValid = false }
                    projectionFailure?.let { throw it }
                    return candidate.runtime
                }

                override suspend fun release(accepted: StudioDocument?) {
                    if (pauseRelease) {
                        releaseStarted.complete(Unit)
                        resumeRelease.await()
                    }
                    events.add("release")
                    afterRelease?.invoke(faultingFiles)
                }
            }

        private fun nativeOperation(
            owner: EffectOwner,
            accentHex: String?,
        ): StudioOwnerOperation =
            object : StudioOwnerOperation {
                private var receipt =
                    PortableReceipt(
                        id = owner.name.lowercase(),
                        owner = owner,
                        identity = NativeFieldIdentity("editor", owner.name.lowercase(), "test-window"),
                        before = NativeValue.Present(RawValue.BooleanValue(false)),
                        lastWritten = NativeValue.Present(RawValue.BooleanValue(true)),
                        status = RestoreStatus.PENDING,
                    )
                override val receipts: List<PortableReceipt> get() = listOf(receipt)

                override suspend fun apply(writes: StudioNativeWrite): Boolean =
                    writes.execute(dispatcher) {
                        val pending = assertIs<StoreLoad.Recovering>(store.load())
                        assertEquals(receipt, pending.journal.receipts.single { it.owner == owner })
                        if (owner == EffectOwner.ACCENT) {
                            preparedRotation = pending.journal.recovery.rotationStep
                            nativeAccentHex = accentHex
                        }
                        events.add("apply")
                        appliedOwners.add(owner)
                        native = true
                        if (owner == EffectOwner.ACCENT && loseLeaseBeforeCommit) leaseValid = false
                        if (failApply) error("Native mutation failed after changing the value")
                        receipt = receipt.copy(status = RestoreStatus.OWNED)
                    }

                override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
                    events.add("restore")
                    native = false
                    if (owner == EffectOwner.ACCENT) nativeAccentHex = null
                    receipt = receipt.copy(status = RestoreStatus.RESTORED)
                    return RestoreContinuation.COMPLETE
                }

                override suspend fun accept() {
                    val (document, journal) = assertIs<StoreLoad.Recovering>(store.load())
                    assertEquals(journal.candidate, document)
                    if (cancelAcceptance) {
                        cancelAcceptance = false
                        throw CancellationException("Host closed after commit")
                    }
                    events.add("accept")
                    if (cancelAfterJournalRemoval) {
                        files.onJournalRemoved = {
                            holdCleanupRetry.set(true)
                            throw CancellationException("Host closed after journal removal")
                        }
                    }
                    files.loseCleanup = loseApplyCleanup
                }
            }

        fun failNextCleanupRead() {
            files.readFailurePath = "pending.xml"
        }

        fun rejectNextCleanup() {
            files.rejectCleanup = true
        }

        fun loseNextCommitAcknowledgement() {
            files.publicationFault = PublicationFault.ACKNOWLEDGEMENT_LOST
        }

        fun loseNextPrepareAcknowledgement() {
            files.losePrepare = true
            afterNextPreparation(::failNextCleanupRead)
        }

        fun afterNextPreparation(onPrepared: () -> Unit) {
            files.onPrepared = onPrepared
        }

        fun afterNextStateStaging(onStaged: () -> Unit) {
            files.onStateStaged = onStaged
        }

        override fun close() = store.close()
    }

    private class Faults(
        private val delegate: StudioFiles,
    ) : StudioFiles by delegate {
        var rejectCleanup = false
        var loseCleanup = false
        var losePrepare = false
        var readFailurePath: String? = null
        var publicationFault: PublicationFault? = null
        var onPrepared: (() -> Unit)? = null
        var onStateStaged: (() -> Unit)? = null
        var onJournalRemoved: (() -> Unit)? = null

        override fun read(name: String): ByteArray? {
            if (name == readFailurePath) {
                readFailurePath = null
                throw IOException("State or journal read unavailable")
            }
            val bytes = delegate.read(name)
            if (bytes != null && name.startsWith("state.xml.tmp.")) {
                val staged = onStateStaged
                onStateStaged = null
                staged?.invoke()
            }
            return bytes
        }

        override fun replace(
            source: String,
            destination: String,
        ) {
            val fault = publicationFault.takeIf { destination == "state.xml" }
            if (fault != null) publicationFault = null
            if (fault == PublicationFault.REJECTED) throw IOException("State replacement unavailable")
            delegate.replace(source, destination)
            if (destination == "pending.xml") {
                val prepared = onPrepared
                onPrepared = null
                prepared?.invoke()
            }
            if (fault == PublicationFault.ACKNOWLEDGEMENT_LOST) {
                readFailurePath = destination
                throw IOException("Lost state replacement acknowledgement")
            }
            if (losePrepare && destination == "pending.xml") {
                losePrepare = false
                throw IOException("Lost prepare acknowledgement")
            }
        }

        override fun remove(name: String) {
            if (rejectCleanup && name == "pending.xml") {
                rejectCleanup = false
                throw IOException("Journal removal unavailable")
            }
            delegate.remove(name)
            if (name == "pending.xml") onJournalRemoved?.invoke()
            if (loseCleanup && name == "pending.xml") {
                loseCleanup = false
                throw IOException("Lost deletion acknowledgement")
            }
        }
    }

    private enum class PublicationFault {
        REJECTED,
        ACKNOWLEDGEMENT_LOST,
    }

    private companion object {
        const val FIXTURE_ROTATION_COLOR = "#7D9AE8"
        const val ROTATION_COMPLETED_AT = 2_000L
        val APPLY_TIMEOUT = 5.seconds
        val DEFAULT_SETTLEMENT_TIMEOUT = 5.seconds
        val APPLY: UUID = UUID.fromString("0b4677ae-29f5-4c0d-993d-63e0122c2839")
        val NEXT: UUID = UUID.fromString("1b4677ae-29f5-4c0d-993d-63e0122c2839")
        val AFTER: UUID = UUID.fromString("2b4677ae-29f5-4c0d-993d-63e0122c2839")
        val ENABLED_PROFILE = ProfileId("enabled-rotation")
        val DISABLED_PROFILE = ProfileId("disabled-rotation")

        fun assertPendingRetry(
            candidate: RotationCandidate,
            previous: RotationRuntimeCheckpoint,
            restored: RotationRuntimeCheckpoint,
        ) {
            assertEquals(candidate, restored.retry?.candidate)
            assertEquals(previous.successfulStepSerial, restored.successfulStepSerial)
            assertEquals(previous.output, restored.output)
        }

        fun assertRotationPosition(
            expected: RotationRuntimeCheckpoint,
            actual: RotationRuntimeCheckpoint,
        ) {
            assertEquals(expected.sequenceCursorRaw, actual.sequenceCursorRaw)
            assertEquals(expected.successfulStepSerial, actual.successfulStepSerial)
        }

        fun assertRotationSchedule(
            before: StudioDocument,
            after: StudioDocument,
        ) {
            assertEquals(before.runtime.rotation?.schedule, after.runtime.rotation?.schedule)
        }

        fun rotationDocument(
            retainAccent: Boolean = false,
            resume: RotationResume = RotationResume.NoHistory,
        ): StudioDocument {
            val document = catalogTestDocument()
            val checkpoint =
                RotationRuntimeCheckpoint(
                    owner = RuntimeOwner(StudioTarget.Global, document.currents.global.revision),
                    sequenceCursorRaw = 0,
                    successfulStepSerial = 0,
                    resume = resume,
                )
            val runtime = document.runtime.copy(rotation = checkpoint)
            if (!retainAccent) return document.copy(runtime = runtime)
            val retainedAccent =
                StudioAccentContinuation(
                    AyuVariant.MIRAGE,
                    ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, "#5CCFE6"),
                    StudioList(emptyList()),
                )
            val continuation =
                StudioEffectiveContinuation(
                    RuntimeOwner(StudioTarget.Project(StudioProjectKey("previous-project")), 1),
                    document.currents.global.appearance,
                    retainedAccent,
                )
            return document.copy(runtime = runtime.copy(effectiveContinuation = continuation))
        }
    }
}

private fun StudioDocument.requireRotation(): RotationRuntimeCheckpoint = requireNotNull(runtime.rotation)
