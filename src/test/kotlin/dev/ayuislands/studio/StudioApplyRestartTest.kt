package dev.ayuislands.studio

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.UiDefaultsOwnership
import dev.ayuislands.accent.accentUiPolicy
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.glow.GlowCheckpointPhase
import dev.ayuislands.glow.GlowFieldState
import dev.ayuislands.glow.GlowFocusAppearance
import dev.ayuislands.glow.GlowFocusField
import dev.ayuislands.glow.GlowFocusRecord
import dev.ayuislands.glow.GlowFocusRestore
import dev.ayuislands.glow.GlowPaneAppearance
import dev.ayuislands.glow.GlowPaneField
import dev.ayuislands.glow.GlowPaneRecord
import dev.ayuislands.glow.GlowPlacement
import dev.ayuislands.glow.GlowShape
import dev.ayuislands.glow.GlowStyle
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.rotation.RotationCompletionPlan
import dev.ayuislands.rotation.RotationIntent
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RotationRuntimeCommand
import dev.ayuislands.rotation.RotationRuntimeSnapshot
import dev.ayuislands.rotation.RotationStepPlanner
import dev.ayuislands.rotation.RotationTimerGeneration
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioGlowField
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.CommitResolution
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PendingJournal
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
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.RotationCommandOutcome
import dev.ayuislands.studio.runtime.RotationStepAdmission
import dev.ayuislands.studio.runtime.RotationStepAttempt
import dev.ayuislands.studio.runtime.prepareRotationStep
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.RestoreContinuation
import dev.ayuislands.studio.session.SettlementProblem
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentUiOperation
import dev.ayuislands.studio.session.StudioAccentUiOwner
import dev.ayuislands.studio.session.StudioAccentUiSelection
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioDraftPolicy
import dev.ayuislands.studio.session.StudioGlowFocusReceipts
import dev.ayuislands.studio.session.StudioGlowPaneReceipts
import dev.ayuislands.studio.session.StudioNativeEvidence
import dev.ayuislands.studio.session.StudioNativeTokens
import dev.ayuislands.studio.session.StudioNativeWrite
import dev.ayuislands.studio.session.StudioOwnerOperation
import dev.ayuislands.studio.session.StudioRecoveryLease
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioWorkspaceReceipts
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.WorkspaceNativeField
import dev.ayuislands.studio.session.glowFieldReceiptId
import dev.ayuislands.studio.session.withAccent
import dev.ayuislands.studio.session.withGlow
import dev.ayuislands.studio.session.withWorkspaceEffects
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.io.IOException
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.border.LineBorder
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioApplyRestartTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `application startup finishes accepted recovery before publishing settings`() {
        val owner = receipt(EffectOwner.GLOW)
        val accepted = prepare(listOf(owner), committed = true).second
        val effects = NativeState(owner to 1)
        reopenApplication(effects::resume) { application ->
            val ready = assertIs<StudioApplicationState.Ready>(application.start())
            assertEquals(accepted, ready.document)
            assertEquals(1, effects.values.getValue(owner.id))
            assertEquals(listOf("resume-accepted", "accept-GLOW", "release-accepted"), effects.events)
            assertNull(ready.coordinator.retry(APPLY))
        }
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            assertEquals(StoreLoad.Ready(accepted), store.load())
        }
    }

    @Test
    fun `application can retry rollback when the native owner becomes available`() {
        val owner = receipt(EffectOwner.GLOW)
        val before = prepare(listOf(owner)).first
        val effects = NativeState(owner to 1).apply { canReattach = { false } }
        reopenApplication(effects::resume) { application ->
            val unavailable = assertIs<StudioApplicationState.Unavailable>(application.start())
            val pending = assertIs<StudioBootstrapResult.Recovering>(unavailable.reason).state
            assertEquals(listOf(owner), pending.journal.receipts)
            assertEquals(1, effects.values.getValue(owner.id))
            assertEquals(unavailable, application.start())
            assertTrue(effects.events.isEmpty())

            effects.canReattach = { true }
            val ready = assertIs<StudioApplicationState.Ready>(application.retry())
            assertEquals(before, ready.document)
            assertEquals(0, effects.values.getValue(owner.id))
            assertEquals(listOf("resume-rollback", "restore-GLOW", "release-rollback"), effects.events)
            assertNull(ready.coordinator.retry(APPLY))
        }
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            assertEquals(StoreLoad.Ready(before), store.load())
        }
    }

    @Test
    fun `application Apply flushes the draft before a changed target blocks acceptance`() {
        val initial = catalogTestDocument()
        val draft = editedJournalRecord(initial)
        StudioAppearanceStore(openStudioFiles(directory)).use { store -> persistInitial(store, initial) }
        reopenApplication(
            resume = { _, _ -> error("A changed target must not start recovery") },
            observeApply = { request, latest ->
                assertEquals(draft, latest.sessions.single())
                ApplyInputs(
                    ApplyContext(
                        AcceptanceObservation(
                            AuthorityStatus.READY,
                            TargetObservation(request.session.target, 2, TargetPresence.ACTIVE),
                        ),
                        StudioList(emptyList()),
                    ),
                    EffectObservation(1),
                )
            },
        ) { application ->
            val ready = assertIs<StudioApplicationState.Ready>(application.start())
            val request = ApplyRequest(draft, 1)
            assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_REPLACED), ready.coordinator.submit(request, APPLY))
            application.close()
            assertEquals(Submission.StoreUnavailable(StoreIssue.CLOSED), ready.coordinator.submit(request, OTHER))
        }
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            val saved = assertIs<StoreLoad.Ready>(store.load()).document
            assertEquals(initial.currents, saved.currents)
            assertEquals(draft, saved.sessions.single())
        }
    }

    @Test
    fun `application recovers a committed draft without acquiring an Apply lease`() {
        val initial = catalogTestDocument()
        val draft = editedJournalRecord(initial)
        StudioAppearanceStore(openStudioFiles(directory)).use { store -> persistInitial(store, initial) }
        val files = openStudioFiles(directory)
        val interrupted =
            object : StudioFiles by files {
                override fun remove(name: String) {
                    if (name == "pending.xml") throw IOException("Draft cleanup interrupted")
                    files.remove(name)
                }
            }
        StudioAppearanceStore(interrupted).use { store ->
            assertIs<DraftWriteResult.Saved>(StudioDraftStore(store).save(draft, OTHER.toString()))
            val journal = assertIs<StoreLoad.Recovering>(store.load()).journal
            assertEquals(OTHER.toString(), journal.token.transactionId)
            assertEquals(RecoveryPurpose.DraftWrite, journal.recovery.purpose)
        }

        var requestedApplyRecovery = false
        reopenApplication(
            resume = { _, _ ->
                requestedApplyRecovery = true
                null
            },
        ) { application ->
            val ready = assertIs<StudioApplicationState.Ready>(application.start())
            val document = checkNotNull(ready.document)
            assertEquals(initial.currents, document.currents)
            assertEquals(draft, document.sessions.single())
        }
        assertFalse(requestedApplyRecovery)
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            assertIs<StoreLoad.Ready>(store.load())
        }
    }

    @Test
    fun `a new IDE process retires uncommitted Glow receipts and keeps the saved draft`() =
        verifyGlowRecovery(committed = false)

    @Test
    fun `a new IDE process completes committed Glow cleanup with the accepted document`() =
        verifyGlowRecovery(committed = true)

    @Test
    fun `Glow alone can finish rollback after restart with no other native lease`() {
        val initial = prepare(glowReceipts()).first
        reopenGlow({ GLOW_RESTART }, recordRelease = null) { coordinator, store ->
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(initial), store.load())
        }
    }

    @Test
    fun `mixed recovery keeps Glow records when another owner cannot attach`() {
        val receipts = glowReceipts() + receipt(EffectOwner.WORKSPACE)
        val initial = prepare(receipts).first
        reopenGlow({ GLOW_RESTART }, recordRelease = null) { coordinator, store ->
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            val pending = assertIs<StoreLoad.Recovering>(store.load())
            assertEquals(initial, pending.document)
            assertEquals(receipts, pending.journal.receipts)
        }
    }

    @Test
    fun `mixed recovery finishes Glow and the attached Workspace owner together`() {
        val workspace = receipt(EffectOwner.WORKSPACE)
        val initial = prepare(glowReceipts() + workspace).first
        val effects = NativeState(workspace to 1)
        reopen(
            resume = effects::resume,
            decorateLeases = { leases, dispatcher -> bindGlowRecovery(leases, dispatcher) { GLOW_RESTART } },
        ) { coordinator, store ->
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(initial), store.load())
            assertEquals(0, effects.values.getValue(workspace.id))
            assertEquals(listOf("resume-rollback", "restore-WORKSPACE", "release-rollback"), effects.events)
        }
    }

    @Test
    fun `Glow and Workspace settle one journal after their original process is gone`() {
        val receipts = glowReceipts() + workspaceScrollbarReceipt()
        val initial = prepare(receipts).first
        var process = GLOW_ORIGIN
        reopen(
            resume = { _, _ -> null },
            decorateLeases = { leases, dispatcher ->
                val glow = bindGlowRecovery(leases, dispatcher) { process }
                bindWorkspaceRecovery(glow, dispatcher) { process }
            },
        ) { coordinator, store ->
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            assertEquals(receipts, assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)
            process = GLOW_RESTART
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(initial), store.load())
        }
    }

    @Test
    fun `scrollbar recovery leaves persistent Workspace settings pending after restart`() {
        val owner = "workspace/$APPLY/root-path"
        val rootPath =
            StudioWorkspaceReceipts
                .create(
                    NativeFieldIdentity("$owner/0", WorkspaceNativeField.ROOT_PATH.name, owner),
                    GLOW_ORIGIN,
                    RawValue.BooleanValue(true),
                    RawValue.BooleanValue(false),
                ).copy(status = RestoreStatus.OWNED)
        assertWorkspaceJournalRetained(rootPath)
    }

    @Test
    fun `scrollbar recovery cannot settle a receipt from another transaction`() {
        assertWorkspaceJournalRetained(workspaceScrollbarReceipt(transaction = OTHER))
    }

    @Test
    fun `scrollbar recovery cannot settle one transaction from two original processes`() {
        val anotherOrigin = GLOW_ORIGIN.copy(pid = 41)
        assertWorkspaceJournalRetained(
            workspaceScrollbarReceipt(),
            workspaceScrollbarReceipt(resourceIndex = 1, process = anotherOrigin),
        )
    }

    private fun assertWorkspaceJournalRetained(vararg receipts: PortableReceipt) {
        val stored = receipts.toList()
        val initial = prepare(stored).first
        reopen(
            resume = { _, _ -> null },
            decorateLeases = { leases, dispatcher -> bindWorkspaceRecovery(leases, dispatcher) { GLOW_RESTART } },
        ) { coordinator, store ->
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            val pending = assertIs<StoreLoad.Recovering>(store.load())
            assertEquals(initial, pending.document)
            assertEquals(stored, pending.journal.receipts)
        }
    }

    private fun workspaceScrollbarReceipt(
        transaction: UUID = APPLY,
        resourceIndex: Int = 0,
        process: StudioProcess = GLOW_ORIGIN,
    ): PortableReceipt {
        val owner = "workspace/$transaction/scrollbars"
        val identity =
            NativeFieldIdentity("$owner/$resourceIndex", WorkspaceNativeField.PROJECT_SCROLLBAR_POLICY.name, owner)
        return StudioWorkspaceReceipts
            .create(
                identity,
                process,
                RawValue.Integer(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_ALWAYS),
                RawValue.Integer(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER),
            ).copy(status = RestoreStatus.OWNED)
    }

    @Test
    fun `Accent defaults wait for process evidence then settle without touching current Swing defaults`() =
        verifyAccentDefaultsRecovery(committed = false)

    @Test
    fun `restart cleans up accepted Accent defaults without replaying Swing writes`() =
        verifyAccentDefaultsRecovery(committed = true)

    @Test
    fun `Accent restart retains receipts from inconsistent processes`() {
        val before = capturedAccentDefaults()
        val later = capturedAccentDefaults(GLOW_RESTART).associateBy(PortableReceipt::id)
        assertAccentJournalRetained(listOf(later.getValue(before.first().id)) + before.drop(1))
    }

    @Test
    fun `Accent restart cannot take receipts from another Apply transaction`() {
        assertAccentJournalRetained(capturedAccentDefaults(transaction = OTHER))
    }

    @Test
    fun `Accent rollback already recorded can finish without a process probe`() {
        val receipts = capturedAccentDefaults(restored = true)
        assertTrue(receipts.all { it.status == RestoreStatus.RESTORED })
        val initial = prepare(receipts, applyingRecord = ::accentJournalRecord).first
        reopenAccentDefaults({ null }) { coordinator, store ->
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(initial, assertIs<StoreLoad.Ready>(store.load()).document)
        }
    }

    private fun assertAccentJournalRetained(receipts: List<PortableReceipt>) {
        val initial = prepare(receipts, applyingRecord = ::accentJournalRecord).first
        reopenAccentDefaults({ GLOW_RESTART }) { coordinator, store ->
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            val pending = assertIs<StoreLoad.Recovering>(store.load())
            assertEquals(initial, pending.document)
            assertEquals(receipts, pending.journal.receipts)
        }
    }

    private fun verifyAccentDefaultsRecovery(committed: Boolean) {
        val receipts = capturedAccentDefaults()
        val documents = prepare(receipts, committed, applyingRecord = ::accentJournalRecord)
        val initial = documents.first
        val candidate = documents.second
        var currentProcess: StudioProcess? = null
        reopenAccentDefaults({ currentProcess }) { coordinator, store ->
            val key = receipts.first().identity.field
            val currentDefault = Color(0x14708C)
            val previous =
                withContext(accentEdt) {
                    val raw = readRawUiDefault(UIManager.getDefaults(), key)
                    UIManager.put(key, currentDefault)
                    raw
                }
            try {
                if (!committed) {
                    for (process in listOf(null, GLOW_ORIGIN)) {
                        currentProcess = process
                        assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
                        assertEquals(receipts, assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)
                    }
                }
                currentProcess = GLOW_RESTART
                val settlement = coordinator.retry(APPLY)?.settlement
                if (committed) {
                    assertEquals(candidate, assertIs<ApplySettlement.Accepted>(settlement).document)
                } else {
                    assertEquals(ApplySettlement.NotAccepted, settlement)
                }
                assertEquals(if (committed) candidate else initial, assertIs<StoreLoad.Ready>(store.load()).document)
                withContext(accentEdt) {
                    assertSame(currentDefault, readRawUiDefault(UIManager.getDefaults(), key))
                }
            } finally {
                withContext(accentEdt) { UIManager.put(key, previous) }
            }
        }
    }

    private fun reopenAccentDefaults(
        process: () -> StudioProcess?,
        block: suspend (StudioApplyCoordinator, StudioAppearanceStore) -> Unit,
    ) = reopen(
        resume = { _, _ -> null },
        decorateLeases = { leases, _ ->
            leases.withAccent(
                nativeDispatcher = accentEdt,
                observeInput = { error("Recovery cannot observe a new Accent input") },
                observeProcess = {
                    process()?.let { Result.success(it) }
                        ?: Result.failure(IllegalStateException("Process observation unavailable"))
                },
            )
        },
        block = block,
    )

    private fun accentJournalRecord(document: StudioDocument): StudioSessionRecord {
        val record = journalRecord(document)
        val draft =
            StudioAccentEditing.choose(
                record.work.drafts.single(),
                AyuVariant.MIRAGE,
                restartAccent,
            )
        return record.copy(generation = 1, work = record.work.copy(drafts = StudioList(listOf(draft))))
    }

    private fun capturedAccentDefaults(
        process: StudioProcess = GLOW_ORIGIN,
        transaction: UUID = APPLY,
        restored: Boolean = false,
    ): List<PortableReceipt> =
        runBlocking {
            withContext(accentEdt) {
                val defaults = UIManager.getDefaults()
                val previous = AccentUiKeys.colors.associateWith { readRawUiDefault(defaults, it) }
                val mode = GlowTabMode.MINIMAL
                val policy =
                    accentUiPolicy(external = false, overrideEnabled = false, chromeAllowed = false, tabMode = mode)
                try {
                    val operation =
                        requireNotNull(
                            StudioAccentUiOperation.capture(
                                selection =
                                    StudioAccentUiSelection(
                                        AccentUiInput(
                                            Color.decode(restartAccent.value),
                                            null,
                                            mode,
                                            Color.WHITE.rgb,
                                            policy,
                                        ),
                                    ),
                                observeProcess = { process },
                                transactionId = transaction.toString(),
                                nativeDispatcher = accentEdt,
                                owner = StudioAccentUiOwner(UiDefaultsOwnership()),
                            ),
                        )
                    assertTrue(
                        operation.apply { _, write ->
                            write()
                            true
                        },
                    )
                    assertTrue(operation.receipts.all { it.status == RestoreStatus.OWNED })
                    if (restored) assertEquals(RestoreContinuation.COMPLETE, operation.restore(emptyList()))
                    operation.receipts
                } finally {
                    previous.forEach { (key, raw) -> UIManager.put(key, raw) }
                }
            }
        }

    @Test
    fun `restart restores Accent and Glow after interrupted rotation without advancing history`() {
        val accent = receipt(EffectOwner.ACCENT)
        val glow = receipt(EffectOwner.GLOW)
        val accepted = prepareRotationRestart(accent, glow)
        val effects = NativeState(accent to 1, glow to 1)
        reopen(effects::resume) { coordinator, store ->
            assertNull(coordinator.retry(OTHER))
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(accepted), store.load())
            assertEquals(mapOf(accent.id to 0, glow.id to 0), effects.values)
            val rollback = listOf("resume-rollback", "restore-GLOW", "restore-ACCENT", "release-rollback")
            assertEquals(rollback, effects.events)
        }
    }

    @Test
    fun `bootstrap rolls back a prepared rotation before any native writes`() {
        val accepted = prepareRotationRestart()
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            val bootstrap = StudioBootstrap(store, directory.resolve("options"), "/home/ayu")
            assertEquals(StudioBootstrapResult.Ready(accepted), bootstrap.load("bootstrap"))
            assertEquals(StoreLoad.Ready(accepted), store.load())
        }
    }

    @Test
    fun `restart cleans up committed rotation receipts without applying another step`() {
        val receipt = receipt(EffectOwner.ACCENT)
        val accepted = prepareRotationRestart(receipt, committed = true)
        val effects = NativeState(receipt to 1)
        reopen(effects::resume) { coordinator, store ->
            assertEquals(ApplySettlement.Accepted(accepted), coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(accepted), store.load())
            assertEquals(1, effects.values.getValue(receipt.id))
            assertEquals(1L, accepted.runtime.rotation?.successfulStepSerial)
            assertEquals(listOf("resume-accepted", "accept-ACCENT", "release-accepted"), effects.events)
        }
    }

    @Test
    fun `a new automatic command consumes the completed recovery of an older rotation`() {
        val receipt = receipt(EffectOwner.ACCENT)
        val accepted = prepareRotationRestart(receipt, committed = true)
        val effects = NativeState(receipt to 1)
        reopen(effects::resume, loseCleanup = true) { coordinator, store ->
            assertIs<ApplySettlement.AcceptedCleanupPending>(coordinator.retry(APPLY)?.settlement)
            val next =
                coordinator.submitRotation(
                    prepare = {
                        assertEquals(StoreLoad.Ready(accepted), store.load())
                        RotationStepAdmission.Stale
                    },
                    acquire = { error("The old rotation must not acquire native effects again") },
                    completedAt = { error("No new step was applied") },
                )
            assertEquals(RotationCommandOutcome.Rejected(RotationStepAdmission.Stale), next)
            assertNull(coordinator.outcome(APPLY))
            assertEquals(listOf("resume-accepted", "accept-ACCENT", "release-accepted"), effects.events)
        }
    }

    @Test
    fun `a lost Glow handle does not settle until a different process is confirmed`() {
        val receipts = glowReceipts()
        val initial = prepare(receipts).first
        val releases = mutableListOf<StudioDocument?>()
        var current: StudioProcess? = null
        reopenGlow({ current }, releases::add) { coordinator, store ->
            val settlement = coordinator.retry(APPLY)?.settlement
            assertIs<ApplySettlement.RecoveryRequired>(settlement)
            assertEquals(receipts, assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)

            current = GLOW_ORIGIN.copy(startedAt = null)
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            current = GLOW_ORIGIN
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            assertTrue(releases.isEmpty())
            assertEquals(receipts, assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)

            current = GLOW_RESTART
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(initial), store.load())
            assertEquals(listOf<StudioDocument?>(null), releases)
        }
    }

    @Test
    fun `terminal Glow receipts with a mismatched ID leave the journal recoverable`() {
        val pane = glowReceipts().first()
        assertGlowJournalRetained(listOf(pane.copy(id = "unrelated", status = RestoreStatus.RESTORED)))
    }

    @Test
    fun `a malformed Glow resource leaves its journal recoverable`() {
        val pane = glowReceipts().first()
        val malformed = pane.identity.copy(resource = "${pane.identity.ownerToken}/invalid")
        assertGlowJournalRetained(listOf(pane.copy(id = glowFieldReceiptId(malformed), identity = malformed)))
    }

    @Test
    fun `an unknown Glow field leaves its journal recoverable`() {
        val pane = glowReceipts().first()
        val unknown = pane.identity.copy(field = "glow/pane/UNKNOWN")
        assertGlowJournalRetained(listOf(pane.copy(id = glowFieldReceiptId(unknown), identity = unknown)))
    }

    @Test
    fun `an interrupted rollback can close a settled Glow journal in the same process`() {
        val foreign = glowReceipts(recordRestore = true).single { it.status == RestoreStatus.FOREIGN }
        val initial = prepare(listOf(foreign)).first
        val releases = mutableListOf<StudioDocument?>()
        reopenGlow({ GLOW_ORIGIN }, releases::add) { coordinator, store ->
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(initial), store.load())
            assertEquals(listOf<StudioDocument?>(null), releases)
        }
    }

    @Test
    fun `Glow receipts from two prior JVMs cannot retire the same journal`() {
        val anotherOrigin = GLOW_ORIGIN.copy(pid = 41)
        val records =
            glowReceipts(recordRestore = true).map { receipt ->
                if (receipt.status == RestoreStatus.FOREIGN) {
                    val before = StudioNativeEvidence.readValue(receipt.before)
                    val written = StudioNativeEvidence.readValue(receipt.lastWritten)
                    receipt.copy(
                        before = StudioNativeEvidence.envelope(anotherOrigin, before),
                        lastWritten = StudioNativeEvidence.envelope(anotherOrigin, written),
                    )
                } else {
                    receipt
                }
            }
        assertGlowJournalRetained(records)
    }

    @Test
    fun `restart restores only owned values and leaves the saved draft available`() {
        val older = receipt(EffectOwner.GLOW)
        val newer = receipt(EffectOwner.WORKSPACE)
        val prepared = prepare(listOf(older, newer))
        val effects = NativeState(older to 1, newer to 2)
        reopen(effects::resume) { coordinator, store ->
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(prepared.first), store.load())
            assertEquals(0, effects.values.getValue(older.id))
            assertEquals(2, effects.values.getValue(newer.id))
            assertEquals(
                listOf("resume-rollback", "foreign-WORKSPACE", "restore-GLOW", "release-rollback"),
                effects.events,
            )
        }
    }

    @Test
    fun `restart resumes accepted cleanup without applying or releasing twice after a lost acknowledgement`() {
        val owner = receipt(EffectOwner.GLOW)
        val accepted = prepare(listOf(owner), committed = true).second
        val effects = NativeState(owner to 1)
        reopen(effects::resume, loseCleanup = true) { coordinator, store ->
            val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(coordinator.retry(APPLY)?.settlement)
            assertEquals(accepted, pending.document)
            assertFalse(coordinator.acknowledge(APPLY))
            assertEquals(StoreLoad.Ready(accepted), store.load())

            val request = ApplyRequest(editedJournalRecord(accepted), 1)
            assertEquals(Submission.Blocked(AcceptanceBlock.INVALID_REQUEST), coordinator.submit(request, APPLY))
            assertEquals(ApplySettlement.Accepted(accepted), coordinator.retry(APPLY)?.settlement)
            assertEquals(ApplySettlement.Accepted(accepted), coordinator.outcome(APPLY)?.settlement)
            assertTrue(coordinator.acknowledge(APPLY))
            assertNull(coordinator.retry(APPLY))
            assertEquals(1, effects.values.getValue(owner.id))
            assertEquals(listOf("resume-accepted", "accept-GLOW", "release-accepted"), effects.events)
        }
    }

    @Test
    fun `accepted recovery remains retryable when its host cannot provide a lease`() {
        val owner = receipt(EffectOwner.GLOW)
        val accepted = prepare(listOf(owner), committed = true).second
        val effects = NativeState(owner to 1).apply { canReattach = { false } }
        val failure = IllegalStateException("Recovery host initialization failed")
        reopen(effects::resume) { coordinator, store ->
            assertEquals(
                ApplySettlement.AcceptedCleanupPending(accepted, SettlementProblem.RecoveryLeaseUnavailable),
                coordinator.retry(APPLY)?.settlement,
            )
            effects.canReattach = { throw failure }
            val failed = assertIs<ApplySettlement.AcceptedCleanupPending>(coordinator.retry(APPLY)?.settlement)
            assertEquals(accepted, failed.document)
            val cause = assertIs<SettlementProblem.RecoveryLeaseFailed>(failed.problem).cause
            assertEquals(failure.message, assertIs<IllegalStateException>(cause).message)
            val pending = assertIs<StoreLoad.Recovering>(store.load())
            assertEquals(accepted, pending.document)
            assertEquals(listOf(owner), pending.journal.receipts)
            assertEquals(1, effects.values.getValue(owner.id))
            assertTrue(effects.events.isEmpty())

            effects.canReattach = { true }
            assertEquals(ApplySettlement.Accepted(accepted), coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(accepted), store.load())
            assertEquals(listOf("resume-accepted", "accept-GLOW", "release-accepted"), effects.events)
        }
    }

    @Test
    fun `a missing restored owner keeps the journal until it can be attached`() {
        val owner = receipt(EffectOwner.GLOW)
        val initial = prepare(listOf(owner)).first
        val effects = NativeState(owner to 1).apply { unavailable = true }
        reopen(effects::resume) { coordinator, store ->
            assertNull(coordinator.retry(OTHER))
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            assertEquals(listOf(owner), assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)
            assertFalse(coordinator.acknowledge(APPLY))
            assertEquals(1, effects.values.getValue(owner.id))
            effects.unavailable = false

            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(initial), store.load())
            assertEquals(0, effects.values.getValue(owner.id))
            assertEquals(listOf("resume-rollback", "restore-GLOW", "release-rollback"), effects.events)
        }
    }

    @Test
    fun `failed journal read leaves the pending Apply retryable without touching native values`() {
        val owner = receipt(EffectOwner.GLOW)
        val initial = prepare(listOf(owner)).first
        val effects = NativeState(owner to 1)
        reopen(effects::resume, readFault = ReadFault.JOURNAL) { coordinator, store ->
            assertEquals(
                ApplySettlement.RecoveryRequired(SettlementProblem.Journal(StoreIssue.IO)),
                coordinator.retry(APPLY)?.settlement,
            )
            val pending = assertIs<StoreLoad.Recovering>(store.load())
            assertEquals(initial, pending.document)
            assertEquals(listOf(owner), pending.journal.receipts)
            assertEquals(1, effects.values.getValue(owner.id))
            assertTrue(effects.events.isEmpty())

            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
            assertEquals(StoreLoad.Ready(initial), store.load())
            assertEquals(0, effects.values.getValue(owner.id))
        }
    }

    @Test
    fun `restart with unreadable authority reports recovery and leaves native state untouched`() {
        val owner = receipt(EffectOwner.GLOW)
        val initial = prepare(listOf(owner)).first
        val effects = NativeState(owner to 1)
        reopen(effects::resume, readFault = ReadFault.OUTCOME) { coordinator, store ->
            assertIs<ApplySettlement.RecoveryRequired>(coordinator.retry(APPLY)?.settlement)
            assertEquals(1, effects.values.getValue(owner.id))
            assertTrue(effects.events.isEmpty())
            assertEquals(initial, assertIs<StoreLoad.Recovering>(store.load()).document)
            assertEquals(ApplySettlement.NotAccepted, coordinator.retry(APPLY)?.settlement)
        }
    }

    @Test
    fun `cancellation after recovery lease acquisition does not acquire it again`() {
        val owner = receipt(EffectOwner.GLOW)
        val accepted = prepare(listOf(owner), committed = true).second
        val effects = NativeState(owner to 1)
        val attached = CompletableDeferred<Unit>()
        val deliver = CompletableDeferred<Unit>()
        val resume: suspend (PendingJournal, CommitResolution) -> StudioRecoveryLease? = { journal, decision ->
            val lease = effects.resume(journal, decision)
            attached.complete(Unit)
            deliver.await()
            lease
        }
        reopen(resume) { coordinator, _ ->
            coroutineScope {
                val first = launch { coordinator.retry(APPLY) }
                attached.await()
                first.cancel()
                deliver.complete(Unit)
                first.join()
            }

            assertNull(coordinator.outcome(APPLY))
            assertEquals(listOf("resume-accepted"), effects.events)
            assertEquals(ApplySettlement.Accepted(accepted), coordinator.retry(APPLY)?.settlement)
            assertEquals(listOf("resume-accepted", "accept-GLOW", "release-accepted"), effects.events)
        }
    }

    @Test
    fun `Retry cannot claim a different operation or a draft store journal`() {
        val initial = prepare(emptyList(), purpose = RecoveryPurpose.Metadata).first
        val effects = NativeState()
        reopen(effects::resume) { coordinator, store ->
            assertNull(coordinator.retry(OTHER))
            assertNull(coordinator.retry(APPLY))
            assertEquals(initial, assertIs<StoreLoad.Recovering>(store.load()).document)
            assertEquals(emptyList(), effects.events)
        }
    }

    private fun verifyGlowRecovery(committed: Boolean) {
        val receipts = glowReceipts(recordRestore = !committed)
        val documents = prepare(receipts, committed)
        val initial = documents.first
        val candidate = documents.second
        val releases = mutableListOf<StudioDocument?>()
        var recoveredReceipts = emptyList<PortableReceipt>()
        lateinit var reopenedStore: StudioAppearanceStore
        reopenGlow(
            observeProcess = { GLOW_RESTART },
            recordRelease = { accepted ->
                releases.add(accepted)
                recoveredReceipts = assertIs<StoreLoad.Recovering>(reopenedStore.load()).journal.receipts
            },
        ) { coordinator, store ->
            reopenedStore = store
            val settlement = coordinator.retry(APPLY)?.settlement
            val expected = if (committed) ApplySettlement.Accepted(candidate) else ApplySettlement.NotAccepted
            assertEquals(expected, settlement)
            assertEquals(StoreLoad.Ready(if (committed) candidate else initial), store.load())
            assertEquals(listOf(candidate.takeIf { committed }), releases)
            val expectedReceipts =
                if (committed) {
                    receipts
                } else {
                    receipts.zip(
                        listOf(
                            RestoreStatus.RESTORED,
                            RestoreStatus.FOREIGN,
                            RestoreStatus.RESTORED,
                            RestoreStatus.RESTORED,
                            RestoreStatus.RESTORED,
                        ),
                    ) { receipt, status -> receipt.copy(status = status) }
                }
            assertEquals(expectedReceipts, recoveredReceipts)
        }
    }

    private fun assertGlowJournalRetained(receipts: List<PortableReceipt>) {
        val initial = prepare(receipts).first
        val releases = mutableListOf<StudioDocument?>()
        reopenGlow({ GLOW_RESTART }, releases::add) { coordinator, store ->
            val settlement = coordinator.retry(APPLY)?.settlement
            assertIs<ApplySettlement.RecoveryRequired>(settlement)
            val pending = assertIs<StoreLoad.Recovering>(store.load())
            assertEquals(initial, pending.document)
            assertEquals(receipts, pending.journal.receipts)
            assertTrue(releases.isEmpty())
        }
    }

    private fun reopenGlow(
        observeProcess: () -> StudioProcess?,
        recordRelease: ((StudioDocument?) -> Unit)?,
        block: suspend (StudioApplyCoordinator, StudioAppearanceStore) -> Unit,
    ) {
        reopen(
            resume = { _, _ ->
                recordRelease?.let { publishRelease ->
                    object : StudioRecoveryLease {
                        override suspend fun recover(
                            owner: EffectOwner,
                            receipts: StudioList<PortableReceipt>,
                        ): StudioOwnerOperation = error("Unexpected delegated recovery owner: $owner")

                        override suspend fun release(accepted: StudioDocument?) = publishRelease(accepted)
                    }
                }
            },
            decorateLeases = { leases, dispatcher -> bindGlowRecovery(leases, dispatcher, observeProcess) },
            block = block,
        )
    }

    private fun bindGlowRecovery(
        leases: StudioApplyLeases,
        dispatcher: CoroutineDispatcher,
        observeProcess: () -> StudioProcess?,
    ): StudioApplyLeases =
        leases.withGlow(
            nativeContext = dispatcher,
            observeTargets = { error("Recovery must not observe live Glow targets") },
            refresh = { _, _ -> error("Recovery must not refresh a lost widget") },
            observeProcess = {
                observeProcess()?.let { Result.success(it) }
                    ?: Result.failure(IllegalStateException("Process observation unavailable"))
            },
        )

    private fun bindWorkspaceRecovery(
        leases: StudioApplyLeases,
        dispatcher: CoroutineDispatcher,
        observeProcess: () -> StudioProcess,
    ): StudioApplyLeases =
        leases.withWorkspaceEffects(
            dispatcher,
            observeTargets = { error("Recovery must not observe live scrollbars") },
            observeEntitlement = { error("Recovery must not check the current license") },
            observeProcess = { Result.success(observeProcess()) },
        )

    private fun glowReceipts(recordRestore: Boolean = false): List<PortableReceipt> {
        val paneOwner = "glow/$APPLY"
        val paneTokens = StudioNativeTokens(paneOwner)
        val pane =
            GlowPaneAppearance(
                Color.CYAN,
                GlowStyle.SOFT,
                50,
                4,
                GlowPlacement.ISLAND,
                GlowShape.SOLID,
                WaveformConfig(),
                true,
            )
        val paneRecord =
            GlowPaneRecord(
                pane,
                pane.copy(width = 9),
                GlowCheckpointPhase.APPLIED,
                mapOf(GlowPaneField.WIDTH to GlowFieldState.WRITING),
            )
        val beforePane =
            StudioGlowPaneReceipts.capture(paneTokens.token(pane), paneOwner, GLOW_ORIGIN, paneRecord, paneTokens)
        val paneReceipt = StudioGlowPaneReceipts.observe(beforePane, paneRecord).single()

        val focusOwner = "glow-focus/$APPLY"
        val focusTokens = StudioNativeTokens(focusOwner)
        val before = GlowFocusAppearance(Color.CYAN, GlowStyle.SOFT, 50, true)
        val after = before.copy(enabled = false)
        val border = LineBorder(Color.CYAN)
        val focusRecord =
            GlowFocusRecord(
                before,
                after,
                beforeBorder = null,
                plannedBorder = border,
                baselineBorder = null,
                phase = GlowCheckpointPhase.APPLIED,
                fields =
                    mapOf(
                        GlowFocusField.APPEARANCE to GlowFieldState.WRITING,
                        GlowFocusField.BORDER to GlowFieldState.WRITING,
                    ),
                restoration = null,
            )
        val focusRecords = StudioGlowFocusReceipts(focusOwner, GLOW_ORIGIN, focusTokens)
        val focus = focusRecords.capture(focusTokens.token(before), focusTokens.token(after), focusRecord)
        val appearanceStatus = if (recordRestore) RestoreStatus.FOREIGN else RestoreStatus.OWNED
        val focusAppearance = focus.getValue(GlowFocusField.APPEARANCE).copy(status = appearanceStatus)
        val focusBorder = focus.getValue(GlowFocusField.BORDER).copy(status = RestoreStatus.OWNED)
        val restore =
            if (recordRestore) {
                focusRecords.restoration(focusBorder, 0, GlowFocusRestore(border, null, false, GlowFieldState.WRITING))
            } else {
                null
            }

        val membershipOwner = "glow-membership/$APPLY"
        val resource = StudioNativeTokens(membershipOwner).token(pane)
        val identity = NativeFieldIdentity(resource, "glow/overlay/membership", membershipOwner)
        val planned = StudioNativeEvidence.record("id" to RawValue.Text("Terminal"))
        val membership =
            PortableReceipt(
                "$resource/membership",
                EffectOwner.GLOW,
                identity,
                StudioNativeEvidence.envelope(GLOW_ORIGIN, RawValue.Null),
                StudioNativeEvidence.envelope(GLOW_ORIGIN, planned),
                RestoreStatus.PENDING,
            )
        return listOfNotNull(paneReceipt, focusAppearance, focusBorder, restore, membership)
    }

    private fun prepare(
        receipts: List<PortableReceipt>,
        committed: Boolean = false,
        purpose: RecoveryPurpose = RecoveryPurpose.UserAcceptance,
        applyingRecord: (StudioDocument) -> StudioSessionRecord = ::editedJournalRecord,
    ): Pair<StudioDocument, StudioDocument> {
        val fresh = catalogTestDocument()
        val applying = applyingRecord(fresh)
        val independent =
            requireNotNull(
                StudioSessionRecords.current(fresh, StudioTarget.Global, "other-session", DraftId("other-draft")),
            )
        val independentDraft =
            StudioDraftPolicy.edit(
                independent.work.drafts.single(),
                FieldAddress(StudioGlowField.SOFT_WIDTH.key),
                FieldValue.Present(RawValue.Integer(9)),
            )
        val saved =
            independent.copy(
                generation = 1,
                work = independent.work.copy(drafts = StudioList(listOf(independentDraft))),
            )
        val initial = fresh.copy(sessions = StudioList(listOf(applying, saved)))
        val global =
            initial.currents.global.copy(
                appearance =
                    applying.work.drafts
                        .single()
                        .appearance,
                revision = initial.currents.global.revision + 1,
            )
        val accepted =
            initial.copy(
                header = initial.header.copy(revision = 1, transactionId = APPLY.toString()),
                currents = initial.currents.copy(global = global),
                sessions = StudioList(listOf(saved)),
            )
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            persistInitial(store, initial)
            val plan =
                RecoveryPlan(StudioTarget.Global, StudioList(receipts.map { it.owner }.distinct()), purpose = purpose)
            val pending = assertIs<PrepareResult.Prepared>(store.prepare(0, accepted, plan)).token
            assertEquals(JournalResult.Acknowledged, store.recordRecovery(pending, receipts))
            if (committed) assertIs<CommitResult.Committed>(store.commit(pending, accepted.runtime))
        }
        return initial to accepted
    }

    private fun prepareRotationRestart(
        vararg receipts: PortableReceipt,
        committed: Boolean = false,
    ): StudioDocument {
        val fresh = catalogTestDocument()
        val checkpoint =
            RotationRuntimeCheckpoint(
                owner = RuntimeOwner(StudioTarget.Global, fresh.currents.global.revision),
                sequenceCursorRaw = 0,
                successfulStepSerial = 0,
                resume = RotationResume.NoHistory,
            )
        val initial = fresh.copy(runtime = fresh.runtime.copy(rotation = checkpoint))
        val snapshot =
            RotationRuntimeSnapshot(
                checkpoint = checkpoint,
                intent = RotationIntent(true, "PRESET", 6),
                availability =
                    RotationAvailability(
                        entitlement = LicenseEntitlement.LICENSED,
                        effectiveFollowSystem = false,
                        variant = AyuVariant.MIRAGE,
                        targetValid = true,
                        recoveryPending = false,
                    ),
                generation = RotationTimerGeneration(service = 1, target = 1),
            )
        val request = RotationRuntimeCommand.StepDue(snapshot)
        val lease = AcceptanceLease(initial.header.revision, targetGeneration = 1, capabilityRevision = 1)
        return StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            persistInitial(store, initial)
            val prepared =
                assertIs<RotationStepAdmission.Prepared>(
                    prepareRotationStep(store, request, snapshot, lease, RotationStepAttempt(APPLY)),
                )
            val token = prepared.journal.token
            if (receipts.isNotEmpty()) {
                assertEquals(JournalResult.Acknowledged, store.recordRecovery(token, receipts.toList()))
            }
            if (!committed) return@use initial
            val work = prepared.phase.work
            val proposal =
                assertIs<RotationCompletionPlan.Ready>(
                    RotationStepPlanner.planCompletion(checkpoint, work.context.inputs, work.candidate, 2_000L),
                )
            assertIs<CommitResult.Committed>(store.commit(token, initial.runtime.copy(rotation = proposal.checkpoint)))
                .document
        }
    }

    private fun persistInitial(
        store: StudioAppearanceStore,
        initial: StudioDocument,
    ) {
        assertEquals(StoreLoad.Empty, store.load())
        assertEquals(JournalResult.Acknowledged, store.preserveSource(initial.header.migration))
        val bootstrap = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
        val first = assertIs<PrepareResult.Prepared>(store.prepare(-1, initial, bootstrap)).token
        assertIs<CommitResult.Committed>(store.commit(first, initial.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(first))
    }

    private fun reopenApplication(
        resume: (PendingJournal, CommitResolution) -> StudioRecoveryLease?,
        observeApply: suspend (ApplyRequest, StudioDocument) -> ApplyInputs = { _, _ ->
            error("Startup recovery must not plan a new Apply")
        },
        block: suspend (StudioApplication) -> Unit,
    ) {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            val application =
                StudioApplication(
                    openStore = { StudioAppearanceStore(openStudioFiles(directory)) },
                    bootstrap = { store -> StudioBootstrap(store, directory.resolve("options"), "/home/ayu") },
                    ioDispatcher = dispatcher,
                    observations = StudioObservations(applyInputs = observeApply),
                    applyLeases =
                        StudioApplyLeases(
                            acquire = { error("Startup recovery must not acquire a new Apply") },
                            recover = { journal, decision -> resume(journal, decision) },
                        ),
                    transactionId = { "bootstrap" },
                )
            runBlocking {
                try {
                    block(application)
                } finally {
                    application.close()
                }
            }
        }
    }

    private fun reopen(
        resume: suspend (PendingJournal, CommitResolution) -> StudioRecoveryLease?,
        loseCleanup: Boolean = false,
        readFault: ReadFault? = null,
        decorateLeases: (StudioApplyLeases, CoroutineDispatcher) -> StudioApplyLeases = { leases, _ -> leases },
        block: suspend (StudioApplyCoordinator, StudioAppearanceStore) -> Unit,
    ) {
        val queue = Mutex()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            val files = Faults(openStudioFiles(directory), loseCleanup, readFault)
            StudioAppearanceStore(files).use { store ->
                runBlocking { block(coordinator(store, dispatcher, queue, resume, decorateLeases), store) }
            }
        }
    }

    private fun coordinator(
        store: StudioAppearanceStore,
        dispatcher: CoroutineDispatcher,
        queue: Mutex,
        resume: suspend (PendingJournal, CommitResolution) -> StudioRecoveryLease?,
        decorateLeases: (StudioApplyLeases, CoroutineDispatcher) -> StudioApplyLeases,
    ): StudioApplyCoordinator =
        StudioApplyCoordinator(
            store,
            queue,
            dispatcher,
            flush = { error("Recovery must not flush another draft") },
            observe = { _, _ -> error("Recovery must not plan a new Apply") },
            leases =
                decorateLeases(
                    StudioApplyLeases(
                        acquire = { error("Recovery must not acquire a new Apply") },
                        recover = { journal, decision ->
                            assertTrue(queue.isLocked)
                            resume(journal, decision)
                        },
                    ),
                    dispatcher,
                ),
        )

    private class NativeState(
        vararg initial: Pair<PortableReceipt, Int>,
    ) {
        val values = initial.associate { it.first.id to it.second }.toMutableMap()
        val events = mutableListOf<String>()
        var unavailable = false
        var canReattach: () -> Boolean = { true }

        fun resume(
            journal: PendingJournal,
            decision: CommitResolution,
        ): StudioRecoveryLease? {
            if (!canReattach()) return null
            val outcome =
                when (decision) {
                    CommitResolution.Committed -> "accepted"
                    CommitResolution.NotCommitted -> "rollback"
                    CommitResolution.Unknown -> error("Native owners cannot decide the durable outcome")
                }
            assertEquals(APPLY.toString(), journal.token.transactionId)
            events.add("resume-$outcome")
            return object : StudioRecoveryLease {
                override suspend fun recover(
                    owner: EffectOwner,
                    receipts: StudioList<PortableReceipt>,
                ): StudioOwnerOperation? = if (unavailable) null else operation(owner, receipts.single())

                override suspend fun release(accepted: StudioDocument?) {
                    assertEquals(decision == CommitResolution.Committed, accepted != null)
                    events.add("release-$outcome")
                }
            }
        }

        private fun operation(
            owner: EffectOwner,
            durable: PortableReceipt,
        ): StudioOwnerOperation =
            object : StudioOwnerOperation {
                private var receipt = durable
                override val receipts: List<PortableReceipt> get() = listOf(receipt)

                override suspend fun apply(writes: StudioNativeWrite): Boolean =
                    error("Recovery must not replay the original native setter")

                override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
                    assertTrue(blocked.isEmpty())
                    if (values.getValue(receipt.id) == 1) {
                        values[receipt.id] = 0
                        receipt = receipt.copy(status = RestoreStatus.RESTORED)
                        events.add("restore-${owner.name}")
                    } else {
                        receipt = receipt.copy(status = RestoreStatus.FOREIGN)
                        events.add("foreign-${owner.name}")
                    }
                    return RestoreContinuation.COMPLETE
                }

                override suspend fun accept() {
                    events.add("accept-${owner.name}")
                }
            }
    }

    private class Faults(
        private val delegate: StudioFiles,
        private var loseCleanup: Boolean,
        private var readFault: ReadFault?,
    ) : StudioFiles by delegate {
        override fun read(name: String): ByteArray? {
            if (name == "pending.xml") {
                val fault = readFault
                readFault = null
                when (fault) {
                    ReadFault.JOURNAL -> throw IOException("Could not read the pending Apply journal")
                    ReadFault.OUTCOME -> rejectStateRead = true
                    null -> Unit
                }
            } else if (name == "state.xml" && rejectStateRead) {
                rejectStateRead = false
                throw IOException("Could not confirm authoritative settings during recovery")
            }
            return delegate.read(name)
        }

        private var rejectStateRead = false

        override fun remove(name: String) {
            delegate.remove(name)
            if (name == "pending.xml" && loseCleanup) {
                loseCleanup = false
                throw IOException("Lost the journal removal acknowledgement")
            }
        }
    }

    private enum class ReadFault {
        JOURNAL,
        OUTCOME,
    }

    private companion object {
        val GLOW_ORIGIN = StudioProcess(17, Instant.EPOCH)
        val GLOW_RESTART = StudioProcess(17, Instant.EPOCH.plusSeconds(1))
        val APPLY: UUID = UUID.fromString("00000000-0000-4000-8000-000000000401")
        val OTHER: UUID = UUID.fromString("00000000-0000-4000-8000-000000000402")
        val restartAccent = AccentHex.unsafeOf("#00FFFF")
        val accentEdt =
            object : CoroutineDispatcher() {
                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) = SwingUtilities.invokeLater(block)
            }
    }
}

private fun receipt(owner: EffectOwner): PortableReceipt =
    PortableReceipt(
        owner.name,
        owner,
        NativeFieldIdentity("test-$owner", "enabled", "previous-ide-process"),
        NativeValue.Present(RawValue.Integer(0)),
        NativeValue.Present(RawValue.Integer(1)),
        RestoreStatus.OWNED,
    )
