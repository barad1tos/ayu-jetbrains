package dev.ayuislands.studio

import dev.ayuislands.settings.StartupVersionChange
import dev.ayuislands.studio.model.DraftDiscard
import dev.ayuislands.studio.model.DraftDiscardReadback
import dev.ayuislands.studio.model.DraftRestore
import dev.ayuislands.studio.model.DraftRestoreReadback
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.SessionAvailability
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioSessionRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioDraftStore
import dev.ayuislands.studio.persistence.StudioFiles
import dev.ayuislands.studio.persistence.StudioSettingsPersistence
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class StudioDraftStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `real store saves and retires only its session while preserving accepted data across reopen`() {
        val initial = catalogTestDocument()
        val record = editedJournalRecord(initial)
        val sibling = record.copy(id = "sibling")
        val document = initial.copy(sessions = StudioList(listOf(sibling)))
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            initialize(store, document)
            val journal = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(journal.save(record, "draft-1"))
            val retired = record.copy(generation = 2, availability = SessionAvailability.RETIRED)
            assertIs<DraftWriteResult.Saved>(journal.save(retired, "retire-1"))
            assertEquals(DraftWriteResult.Failed("draft-retired"), journal.save(record, "late-save"))
        }
        StudioAppearanceStore(openStudioFiles(directory)).use { reopened ->
            val latest = assertIs<StoreLoad.Ready>(reopened.load()).document
            val retired = record.copy(generation = 2, availability = SessionAvailability.RETIRED)
            assertEquals(listOf(sibling, retired), latest.sessions)
            val expected = document.copy(header = document.header.copy(revision = 2, transactionId = "retire-1"))
            assertEquals(expected, latest.copy(sessions = document.sessions))
        }
    }

    @Test
    fun `committed draft is acknowledged despite cleanup failure and next write settles the old journal first`() {
        val document = catalogTestDocument()
        val record = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE))
            val journal = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(journal.save(record, "first-draft"))
            val pending = assertIs<StoreLoad.Recovering>(store.load())
            assertEquals(record, pending.document?.sessions?.single())
            val newer = record.copy(generation = 2)
            assertIs<DraftWriteResult.Saved>(journal.save(newer, "second-draft"))
            assertEquals(newer, assertIs<StoreLoad.Ready>(store.load()).document.sessions.single())
        }
    }

    @Test
    fun `disclosure settles an interrupted draft save and preserves pending Restore`() {
        val document = catalogTestDocument()
        val record = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    val settings = StudioSettingsPersistence(store, Mutex(), io) { "saved-draft" }
                    files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE))
                    assertIs<DraftWriteResult.Saved>(settings.saveDraft(record))
                    assertIs<StoreLoad.Recovering>(store.load())

                    val expanded = !StudioDisclosure.SYSTEM.expanded(document.auxiliary.ui)
                    assertEquals(
                        StudioDisclosureSave.Saved(expanded),
                        settings.setExpanded(StudioDisclosure.SYSTEM, expanded, UUID.randomUUID()),
                    )
                    val latest = assertIs<StoreLoad.Ready>(store.load()).document
                    assertEquals(expanded, StudioDisclosure.SYSTEM.expanded(latest.auxiliary.ui))
                    assertEquals(record, latest.sessions.single())
                    assertEquals(document.currents, latest.currents)

                    val restore =
                        DraftRestore(
                            record.id,
                            "restored-draft",
                            "restore-draft",
                            TargetObservation(record.target, 1, TargetPresence.ACTIVE),
                        )
                    files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE))
                    assertIs<DraftRestoreReadback.Failed>(settings.restoreDraft(restore, emptySet()))
                    assertEquals(
                        StudioDisclosureSave.Pending,
                        settings.setExpanded(StudioDisclosure.SYSTEM, !expanded, UUID.randomUUID()),
                    )
                    val restored = assertIs<DraftRestoreReadback.Restored>(settings.restoreDraft(restore, emptySet()))
                    assertEquals(record.work, restored.record.work)
                    assertEquals(expanded, StudioDisclosure.SYSTEM.expanded(restored.document.auxiliary.ui))
                }
            }
        }
    }

    @Test
    fun `a durable update still admits the startup notice while the journal needs cleanup`() {
        val document = catalogTestDocument()
        val draft = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document.copy(sessions = StudioList(listOf(draft))))
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    val settings = StudioSettingsPersistence(store, Mutex(), io) { "startup-update" }
                    assertEquals(
                        Submission.Admitted(StartupVersionChange.FIRST_INSTALL),
                        settings.recordStartupVersion("2.5.0", UUID.randomUUID()),
                    )
                    files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE))
                    assertEquals(
                        Submission.Admitted(StartupVersionChange.UPDATED),
                        settings.recordStartupVersion("2.6.0", UUID.randomUUID()),
                    )
                    assertEquals(
                        Submission.Admitted(StartupVersionChange.UNCHANGED),
                        settings.recordStartupVersion("2.6.0", UUID.randomUUID()),
                    )
                    files.arm(
                        IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                        IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                    )
                    assertEquals(
                        Submission.Admitted(StartupVersionChange.UPDATED),
                        settings.recordStartupVersion("2.7.0", UUID.randomUUID()),
                    )
                    files.arm(
                        IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                        IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                        IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                    )
                    assertIs<Submission.Recovery>(settings.recordStartupVersion("2.8.0", UUID.randomUUID()))
                    assertEquals(
                        Submission.Admitted(StartupVersionChange.UPDATED),
                        settings.recordStartupVersion("2.8.0", UUID.randomUUID()),
                    )
                    assertEquals(
                        Submission.Admitted(StartupVersionChange.UNCHANGED),
                        settings.recordStartupVersion("2.8.0", UUID.randomUUID()),
                    )
                    assertEquals(listOf(draft), assertIs<StoreLoad.Ready>(store.load()).document.sessions)
                }
            }
        }
    }

    @Test
    fun `trial warning remains due when a later read confirms its markers`() {
        val document = catalogTestDocument()
        val draft = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document.copy(sessions = StudioList(listOf(draft))))
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    val settings = StudioSettingsPersistence(store, Mutex(), io) { "trial-warning" }
                    files.arm(
                        IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                        IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                        IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                    )
                    assertIs<Submission.Recovery>(settings.prepareTrialExpiryWarning(2L, UUID.randomUUID()))
                    assertEquals(Submission.Admitted(true), settings.prepareTrialExpiryWarning(2L, UUID.randomUUID()))
                    assertEquals(Submission.Admitted(false), settings.prepareTrialExpiryWarning(2L, UUID.randomUUID()))
                    val accepted = assertIs<StoreLoad.Ready>(store.load()).document
                    assertEquals(document.header.revision + 1, accepted.header.revision)
                    assertEquals(listOf(draft), accepted.sessions)
                }
            }
        }
    }

    @Test
    fun `unconfirmed write retains the pending record until retry resolves its durable outcome`() {
        val document = catalogTestDocument()
        val record = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            files.arm(
                IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
            )
            val journal = StudioDraftStore(store)
            assertEquals(DraftWriteResult.Failed("save-unconfirmed"), journal.save(record, "uncertain"))
            assertIs<DraftWriteResult.Saved>(journal.save(record, "retry"))
            val latest = assertIs<StoreLoad.Ready>(store.load()).document
            assertEquals(record, latest.sessions.single())
            assertEquals(document.currents, latest.currents)
            assertEquals(document.runtime, latest.runtime)
        }
    }

    @Test
    fun `retry of an unconfirmed Restore finds the single durable restored draft`() {
        val document = catalogTestDocument()
        val orphan = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            val journal = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(journal.save(orphan, "orphan"))
            val request =
                DraftRestore(
                    orphan.id,
                    "restored",
                    "restore",
                    TargetObservation(orphan.target, 1, TargetPresence.ACTIVE),
                )
            files.arm(
                IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
            )
            assertEquals(DraftWriteResult.Failed("save-unconfirmed"), journal.restore(request, emptySet()))
            val restored = assertIs<DraftWriteResult.Saved>(journal.restore(request, emptySet()))
            val latest = assertIs<StoreLoad.Ready>(store.load()).document
            assertEquals(restored.revision, latest.header.revision)
            assertEquals(
                listOf(SessionAvailability.RETIRED, SessionAvailability.LIVE),
                latest.sessions.map { it.availability },
            )
            assertEquals(listOf(orphan.id, request.session), latest.sessions.map { it.id })
            assertEquals(orphan.work, latest.sessions.last().work)
        }
    }

    @Test
    fun `Restore readback recovers a durable result only for an unattached destination`() {
        val document = catalogTestDocument()
        val orphan = editedJournalRecord(document)
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            initialize(store, document)
            val drafts = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(drafts.save(orphan, "orphan"))
            val target = TargetObservation(orphan.target, 1, TargetPresence.ACTIVE)
            val request = DraftRestore(orphan.id, "restored", "restore", target)
            val confirmed = assertIs<DraftRestoreReadback.Restored>(drafts.restoreWithReadback(request, emptySet()))

            assertEquals(confirmed, drafts.restoreWithReadback(request, emptySet()))
            assertEquals(
                DraftRestoreReadback.Failed("draft-conflict", confirmed.document),
                drafts.restoreWithReadback(request, setOf(request.session)),
            )
            assertEquals(request.session, confirmed.record.id)
            assertEquals(orphan.work, confirmed.record.work)
            assertEquals(document.currents, confirmed.document.currents)
            assertEquals(StoreLoad.Ready(confirmed.document), store.load())
        }
    }

    @Test
    fun `Restore retry survives lost cleanup acknowledgement after the journal was removed`() {
        val document = catalogTestDocument()
        val orphan = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            val journal = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(journal.save(orphan, "orphan"))
            val request =
                DraftRestore(
                    orphan.id,
                    "restored",
                    "restore",
                    TargetObservation(orphan.target, 1, TargetPresence.ACTIVE),
                )
            files.arm(
                IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.AFTER),
            )
            assertEquals(DraftWriteResult.Failed("save-unconfirmed"), journal.restore(request, emptySet()))
            assertEquals(DraftWriteResult.Failed("cleanup-required"), journal.restore(request, emptySet()))
            val accepted = assertIs<StoreLoad.Ready>(store.load()).document
            assertEquals(DraftWriteResult.Saved(accepted.header.revision), journal.restore(request, emptySet()))
            assertEquals(listOf(orphan.id, request.session), accepted.sessions.map { it.id })
            assertEquals(StoreLoad.Ready(accepted), store.load())
        }
    }

    @Test
    fun `Restore survives a state read failure after journal cleanup`() {
        val document = catalogTestDocument()
        val orphan = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            val drafts = StudioDraftStore(store)
            val saved = assertIs<DraftWriteResult.Saved>(drafts.save(orphan, "orphan"))
            val request =
                DraftRestore(
                    orphan.id,
                    "restored",
                    "restore",
                    TargetObservation(orphan.target, 1, TargetPresence.ACTIVE),
                )
            files.arm(
                IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
            )
            files.armAfter(
                IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.AFTER),
                IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
            )

            assertEquals(DraftWriteResult.Failed("save-unconfirmed"), drafts.restore(request, emptySet()))
            assertEquals(DraftWriteResult.Failed("store-io"), drafts.restore(request, emptySet()))
            assertEquals(DraftWriteResult.Saved(saved.revision + 1), drafts.restore(request, emptySet()))
            val accepted = assertIs<StoreLoad.Ready>(store.load()).document
            assertEquals(listOf(orphan.id, request.session), accepted.sessions.map { it.id })
            assertEquals(orphan.work, accepted.sessions.last().work)
            assertEquals(document.currents, accepted.currents)
        }
    }

    @Test
    fun `autosave cannot settle another operation with native effect owners`() {
        val document = catalogTestDocument()
        val record = editedJournalRecord(document)
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            initialize(store, document)
            val candidate = document.copy(header = document.header.copy(revision = 1, transactionId = "outer"))
            val recovery = RecoveryPlan(StudioTarget.Global, StudioList(listOf(EffectOwner.GLOW)))
            val prepared = assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, recovery))
            assertEquals(DraftWriteResult.Failed("recovery-required"), StudioDraftStore(store).save(record, "draft"))
            assertEquals(prepared.token, assertIs<StoreLoad.Recovering>(store.load()).journal.token)
        }
    }

    @Test
    fun `unknown metadata operation stays with its application owner even with no native surfaces`() {
        val document = catalogTestDocument()
        val record = editedJournalRecord(document)
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            initialize(store, document)
            val candidate = document.copy(header = document.header.copy(revision = 1, transactionId = "catalog"))
            val recovery = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
            val prepared = assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, recovery))
            assertIs<CommitResult.Committed>(store.commit(prepared.token, candidate.runtime))
            assertEquals(DraftWriteResult.Failed("recovery-required"), StudioDraftStore(store).save(record, "draft"))
            assertEquals(prepared.token, assertIs<StoreLoad.Recovering>(store.load()).journal.token)
        }
    }

    @Test
    fun `a failed prepare cannot claim different work with the same transaction ID`() {
        val document = catalogTestDocument()
        val record = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            files.arm(IoEvent(IoOperation.REPLACE, "pending.xml", IoBoundary.BEFORE))
            val journal = StudioDraftStore(store)
            assertEquals(DraftWriteResult.Failed("prepare-io"), journal.save(record, "reused"))
            assertEquals(StoreLoad.Ready(document), store.load())
            val metadata = document.copy(header = document.header.copy(revision = 1, transactionId = "reused"))
            val recovery = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
            val prepared = assertIs<PrepareResult.Prepared>(store.prepare(0, metadata, recovery))

            assertEquals(DraftWriteResult.Failed("recovery-required"), journal.save(record, "retry"))
            assertEquals(prepared.token, assertIs<StoreLoad.Recovering>(store.load()).journal.token)
        }
    }

    @Test
    fun `a prepare published before its acknowledgement can be retried by its writer`() {
        val document = catalogTestDocument()
        val record = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            files.arm(IoEvent(IoOperation.REPLACE, "pending.xml", IoBoundary.AFTER))
            val journal = StudioDraftStore(store)
            assertEquals(DraftWriteResult.Failed("prepare-io"), journal.save(record, "pending"))
            assertIs<StoreLoad.Recovering>(store.load())

            assertIs<DraftWriteResult.Saved>(journal.save(record, "retry"))
            assertEquals(record, assertIs<StoreLoad.Ready>(store.load()).document.sessions.single())
        }
    }

    @Test
    fun `closing Settings retires the latest durable draft without touching sibling work`() {
        val initial = catalogTestDocument()
        val edit = editedJournalRecord(initial)
        val sibling = edit.copy(id = "sibling")
        val document = initial.copy(sessions = StudioList(listOf(sibling)))
        var revision = 0L
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            initialize(store, document)
            val drafts = StudioDraftStore(store)
            val first = assertIs<DraftWriteResult.Saved>(drafts.save(edit, "save"))
            val latest = edit.copy(generation = edit.generation + 1)
            assertIs<DraftWriteResult.Saved>(drafts.save(latest, "latest"))
            val finished =
                assertIs<DraftWriteResult.Saved>(drafts.finish(edit.id, SessionAvailability.RETIRED, "cancel"))
            revision = finished.revision
            assertEquals(first.revision + 2, revision)
            assertEquals(finished, drafts.finish(edit.id, SessionAvailability.RETIRED, "repeat"))
            assertEquals(finished, drafts.finish("never-saved", SessionAvailability.RETIRED, "empty"))
        }
        StudioAppearanceStore(openStudioFiles(directory)).use { reopened ->
            val accepted = assertIs<StoreLoad.Ready>(reopened.load()).document
            assertEquals(revision, accepted.header.revision)
            assertEquals(
                listOf(
                    sibling,
                    edit.copy(generation = edit.generation + 2, availability = SessionAvailability.RETIRED),
                ),
                accepted.sessions,
            )
            assertEquals(document.currents, accepted.currents)
        }
    }

    @Test
    fun `Discard preserves the detached payload but cannot discard an attached draft`() {
        val document = catalogTestDocument()
        val orphan = editedJournalRecord(document)
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            initialize(store, document)
            val drafts = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(drafts.save(orphan, "orphan"))
            val before = store.load()
            assertEquals(
                DraftWriteResult.Failed("draft-conflict"),
                drafts.discard(orphan.id, "blocked", setOf(orphan.id)),
            )
            assertEquals(DraftWriteResult.Failed("draft-missing"), drafts.discard("missing", "missing", emptySet()))
            assertEquals(before, store.load())
            val discarded = assertIs<DraftWriteResult.Saved>(drafts.discard(orphan.id, "discard", emptySet()))
            assertEquals(discarded, drafts.discard(orphan.id, "repeat", emptySet()))
            val request =
                DraftRestore(orphan.id, "new", "restore", TargetObservation(orphan.target, 1, TargetPresence.ACTIVE))
            assertEquals(DraftWriteResult.Failed("draft-retired"), drafts.restore(request, emptySet()))
            val latest = assertIs<StoreLoad.Ready>(store.load()).document
            assertEquals(
                orphan.copy(generation = orphan.generation + 1, availability = SessionAvailability.RETIRED),
                latest.sessions.single(),
            )
            assertEquals(document.currents, latest.currents)
        }
    }

    @Test
    fun `Discard readback protects newer work and confirms its own retired revision on retry`() {
        val document = catalogTestDocument()
        val orphan = editedJournalRecord(document)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, document)
            val drafts = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(drafts.save(orphan, "orphan"))
            val saved = assertIs<StoreLoad.Ready>(store.load()).document
            val stale = DraftDiscard(orphan.id, orphan.generation - 1, "stale")
            assertEquals(DraftDiscardReadback.Failed(saved), drafts.discardWithReadback(stale, emptySet()))
            assertEquals(StoreLoad.Ready(saved), store.load())
            val request = DraftDiscard(orphan.id, orphan.generation, "discard")
            assertEquals(DraftDiscardReadback.Failed(saved), drafts.discardWithReadback(request, setOf(orphan.id)))

            files.arm(
                IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.AFTER),
            )
            assertIs<DraftDiscardReadback.Failed>(drafts.discardWithReadback(request, emptySet()))
            val confirmed = assertIs<DraftDiscardReadback.Discarded>(drafts.discardWithReadback(request, emptySet()))
            val retired = orphan.copy(generation = orphan.generation + 1, availability = SessionAvailability.RETIRED)
            assertEquals(listOf(retired), confirmed.document.sessions)
            assertEquals(saved.header.revision + 1, confirmed.document.header.revision)
            assertEquals(saved.currents, confirmed.document.currents)
            assertEquals(saved.catalog, confirmed.document.catalog)
        }
    }

    @Test
    fun `draft commands respect empty locked and foreign-recovery states without writing`() {
        val document = catalogTestDocument()
        val work = editedJournalRecord(document)
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            assertCannotWrite(StudioDraftStore(store), work, "store-not-initialized")
            assertEquals(StoreLoad.Empty, store.load())
            initialize(store, document)
            StudioAppearanceStore(openStudioFiles(directory)).use { locked ->
                assertCannotWrite(StudioDraftStore(locked), work, "store-locked")
            }
            assertEquals(StoreLoad.Ready(document), store.load())
            val candidate = document.copy(header = document.header.copy(revision = 1, transactionId = "foreign"))
            val recovery = RecoveryPlan(StudioTarget.Global, StudioList(listOf(EffectOwner.GLOW)))
            val pending = assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, recovery))
            assertCannotWrite(StudioDraftStore(store), work, "recovery-required")
            assertEquals(pending.token, assertIs<StoreLoad.Recovering>(store.load()).journal.token)
        }
    }

    @Test
    fun `failed state publication retains the previously acknowledged draft before retry`() {
        val initial = catalogTestDocument()
        val edit = editedJournalRecord(initial)
        val files = FaultingStudioFiles(openStudioFiles(directory))
        StudioAppearanceStore(files).use { store ->
            initialize(store, initial)
            val drafts = StudioDraftStore(store)
            assertIs<DraftWriteResult.Saved>(drafts.save(edit, "previous"))
            val before = store.load()
            val next = edit.copy(generation = edit.generation + 1)
            files.arm(IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.BEFORE))
            assertEquals(DraftWriteResult.Failed("commit-io"), drafts.save(next, "failed"))
            assertEquals(before, store.load())
            assertIs<DraftWriteResult.Saved>(drafts.save(next, "retry"))
            assertEquals(next, assertIs<StoreLoad.Ready>(store.load()).document.sessions.single())
        }
    }

    private fun assertCannotWrite(
        drafts: StudioDraftStore,
        work: StudioSessionRecord,
        issue: String,
    ) {
        val expected = DraftWriteResult.Failed(issue)
        val target = TargetObservation(work.target, 1, TargetPresence.ACTIVE)
        val restore = DraftRestore(work.id, "new", "restore", target)
        assertEquals(expected, drafts.save(work, "save"))
        assertEquals(expected, drafts.finish(work.id, SessionAvailability.RETIRED, "finish"))
        assertEquals(expected, drafts.restore(restore, emptySet()))
        assertEquals(expected, drafts.discard(work.id, "discard", emptySet()))
    }

    private fun initialize(
        store: StudioAppearanceStore,
        document: StudioDocument,
    ) {
        assertEquals(StoreLoad.Empty, store.load())
        assertEquals(JournalResult.Acknowledged, store.preserveSource(document.header.migration))
        val token =
            assertIs<PrepareResult.Prepared>(
                store.prepare(-1, document, RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))),
            ).token
        assertIs<CommitResult.Committed>(store.commit(token, document.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(token))
    }
}

internal enum class IoOperation { READ, REPLACE, REMOVE }

internal enum class IoBoundary { BEFORE, AFTER }

internal data class IoEvent(
    val operation: IoOperation,
    val name: String,
    val boundary: IoBoundary,
)

/** Wrap real temporary files and fail only the specified operation, in order. */
internal class FaultingStudioFiles(
    private val actual: StudioFiles,
) : StudioFiles by actual {
    private val failures = ArrayDeque<IoEvent>()
    private var deferredFailure: Pair<IoEvent, IoEvent>? = null

    fun arm(vararg events: IoEvent) {
        check(failures.isEmpty())
        failures.addAll(events)
    }

    fun armAfter(
        trigger: IoEvent,
        failure: IoEvent,
    ) {
        check(deferredFailure == null)
        deferredFailure = trigger to failure
    }

    override fun read(name: String): ByteArray? = around(IoOperation.READ, name) { actual.read(name) }

    override fun replace(
        source: String,
        destination: String,
    ) = around(IoOperation.REPLACE, destination) { actual.replace(source, destination) }

    override fun remove(name: String) = around(IoOperation.REMOVE, name) { actual.remove(name) }

    private fun <T> around(
        operation: IoOperation,
        name: String,
        action: () -> T,
    ): T {
        failIfArmed(IoEvent(operation, name, IoBoundary.BEFORE))
        val result = action()
        failIfArmed(IoEvent(operation, name, IoBoundary.AFTER))
        return result
    }

    private fun failIfArmed(event: IoEvent) {
        if (event == failures.firstOrNull()) {
            failures.removeFirst()
            throw IOException("Injected ${event.operation} failure for ${event.name}")
        }
        deferredFailure?.let { (trigger, failure) ->
            if (event == trigger) {
                deferredFailure = null
                failures.addLast(failure)
            }
        }
    }
}
