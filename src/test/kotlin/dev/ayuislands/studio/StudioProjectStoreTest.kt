package dev.ayuislands.studio

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.rotation.RotationOutput
import dev.ayuislands.rotation.RotationResume
import dev.ayuislands.rotation.RotationSchedule
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.fields.observeEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioAccentContinuation
import dev.ayuislands.studio.model.StudioAcceptedInput
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RecoveryPurpose
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioDraftStore
import dev.ayuislands.studio.persistence.StudioFiles
import dev.ayuislands.studio.persistence.StudioProjectStore
import dev.ayuislands.studio.persistence.StudioTargetLifetime
import dev.ayuislands.studio.persistence.StudioUiPreferenceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.rebindRotationOwner
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.StudioLastProjectClose
import dev.ayuislands.studio.session.StudioLastProjectObservation
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioProjectStoreTest {
    @TempDir
    lateinit var directory: Path

    private val options get() = directory.resolve("options")
    private val ioDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val studio get() = directory.resolve("studio")
    private val target = StudioTarget.Project(StudioProjectKey("/work/new"))
    private val project = TargetObservation(target, 1, TargetPresence.INACTIVE)
    private val firstLifetime = StudioTargetLifetime(project)
    private val request = StudioProjectOpen(project, "New", StudioTarget.Global)

    @AfterTest
    fun closeDispatcher() = ioDispatcher.close()

    @Test
    fun `opening a new project copies saved intent once and preserves its choices on reopen`() =
        runBlocking {
            val first =
                StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                    val before = migrate(store)
                    val after = initialize(store)
                    val current =
                        after.currents.projects
                            .single()
                            .current
                    assertEquals(before.currents.global.appearance, current.appearance)
                    assertNotSame(after.currents.global.appearance.glow, current.appearance.glow)
                    assertEquals(
                        RawValue.Text("WAVEFORM"),
                        current.appearance.glow.records
                            .single { it.key.name == "glowShape" }
                            .value,
                    )
                    assertNull(current.source)
                    assertEquals(before.currents.global, after.currents.global)
                    assertEquals(before.shared, after.shared)
                    val pinRecord =
                        after.shared.mappings.records
                            .single { it.key.name == "projectAccents" }
                    val pins = assertIs<RawValue.OrderedMap>(pinRecord.value)
                    assertEquals(RawValue.Text("#F07178"), pins.entries.single().value)
                    assertEquals(before.catalog, after.catalog)
                    assertEquals(before.runtime, after.runtime)
                    assertEquals(before.sessions, after.sessions)

                    val draft = journalRecord(after).work.drafts.single()
                    val change = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, AccentHex.unsafeOf("#5CCFE6"))
                    val global = after.currents.global.copy(appearance = change.appearance, revision = 1)
                    val edited =
                        after.copy(
                            header =
                                after.header.copy(
                                    transactionId = "edit-global",
                                    revision =
                                        after.header.revision + 1,
                                ),
                            currents = after.currents.copy(global = global),
                            runtime =
                                rebindRotationOwner(
                                    after.runtime,
                                    RuntimeOwner(StudioTarget.Global, after.currents.global.revision),
                                    RuntimeOwner(StudioTarget.Global, global.revision),
                                ),
                        )
                    accept(store, after, edited, StudioTarget.Global)
                    edited
                }

            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                val reopened =
                    projects(
                        store,
                    ).open(request.copy(displayName = "Renamed"), UUID.randomUUID(), firstLifetime)
                val document = assertIs<Submission.Admitted<StudioDocument>>(reopened).result
                assertEquals(first, document)
                assertEquals(
                    "New",
                    document.currents.projects
                        .single()
                        .displayName,
                )
                val session =
                    requireNotNull(StudioSessionRecords.current(document, target, "new", DraftId("project-draft")))
                assertNull(
                    session.work.drafts
                        .single()
                        .source,
                )
                assertEquals(
                    first.currents.projects
                        .single()
                        .current.appearance,
                    session.work.drafts
                        .single()
                        .appearance,
                )
            }
        }

    @Test
    fun `queued project open skips its icon after entitlement ends and can pin it on reopen`() =
        runBlocking {
            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                val before = migrate(store, iconAccent = true)
                val iconTarget = StudioTarget.Project(StudioProjectKey("/work/icon"))
                val observed = project.copy(target = iconTarget)
                val icon = StudioProjectOpen(observed, "Icon", iconAccent = AccentHex.unsafeOf("#5CCFE6"))
                val lifetime = StudioTargetLifetime(observed)
                val queue = Mutex(locked = true)
                val writer = StudioProjectStore(store, queue, ioDispatcher)
                val opening =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        writer.open(icon, UUID.randomUUID(), lifetime)
                    }
                try {
                    val revoked =
                        before.copy(
                            header =
                                before.header.copy(
                                    revision = before.header.revision + 1,
                                    transactionId = "unlicensed",
                                ),
                            runtime = before.runtime.observeEntitlement(false, 0),
                        )
                    accept(store, before, revoked, StudioTarget.Global)
                } finally {
                    queue.unlock()
                }
                val opened = assertIs<Submission.Admitted<StudioDocument>>(opening.await()).result
                assertNotNull(StudioTargets.current(opened, iconTarget))
                assertEquals(before.shared, opened.shared)

                val licensed =
                    opened.copy(
                        header = opened.header.copy(revision = opened.header.revision + 1, transactionId = "licensed"),
                        runtime = opened.runtime.observeEntitlement(true, 1),
                    )
                accept(store, opened, licensed, StudioTarget.Global)
                val reopened = writer.open(icon, UUID.randomUUID(), lifetime)
                val accepted = assertIs<Submission.Admitted<StudioDocument>>(reopened).result
                val mappings = StudioMappingsSnapshot(accepted.shared.mappings, emptyList())
                assertEquals(icon.iconAccent?.value, mappings.projectAccent(iconTarget.key.value))
                assertEquals("#F07178", mappings.projectAccent(target.key.value))
                assertEquals(opened.currents, accepted.currents)

                val staleCandidate = icon.copy(iconAccent = AccentHex.unsafeOf("#FFCD66"))
                assertEquals(Submission.Admitted(accepted), writer.open(staleCandidate, UUID.randomUUID(), lifetime))
            }
        }

    @Test
    fun `opening a project inherits the accepted project owner rather than global`() =
        runBlocking {
            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                migrate(store)
                val initialized = initialize(store)
                val draft =
                    requireNotNull(StudioSessionRecords.current(initialized, target, "new", DraftId("project-draft")))
                        .work.drafts
                        .single()
                val edit = StudioAccentEditing.choose(draft, AyuVariant.MIRAGE, AccentHex.unsafeOf("#5CCFE6"))
                val current =
                    initialized.currents.projects.single().current.copy(
                        appearance = edit.appearance,
                        revision = 1,
                    )
                val runtime =
                    rebindRotationOwner(
                        initialized.runtime,
                        RuntimeOwner(StudioTarget.Global, initialized.currents.global.revision),
                        RuntimeOwner(target, current.revision),
                    )
                val owner =
                    StudioTargets.replace(initialized, target, current).copy(
                        header =
                            initialized.header.copy(
                                revision = initialized.header.revision + 1,
                                transactionId = "active-project",
                            ),
                        runtime = runtime,
                    )
                accept(store, initialized, owner, target)

                val incoming = StudioTarget.Project(StudioProjectKey("/work/another"))
                val observation = TargetObservation(incoming, 2, TargetPresence.INACTIVE)
                val accepted =
                    assertIs<Submission.Admitted<StudioDocument>>(
                        projects(
                            store,
                        ).open(
                            StudioProjectOpen(observation, "Another"),
                            UUID.randomUUID(),
                            StudioTargetLifetime(observation),
                        ),
                    ).result
                assertNotEquals(owner.currents.global.appearance, current.appearance)
                assertEquals(current.appearance, StudioTargets.current(accepted, incoming)?.appearance)
                assertEquals(current, StudioTargets.current(accepted, target))
                assertEquals(owner.runtime, accepted.runtime)
            }
        }

    @Test
    fun `an unavailable project or unreadable store cannot create a record`() =
        runBlocking {
            val actual = openStudioFiles(studio)
            var onStagedRead: () -> Unit = {}
            val next = project.copy(generation = project.generation + 1)
            val files =
                FaultingStudioFiles(
                    object : StudioFiles by actual {
                        override fun read(name: String): ByteArray? =
                            actual.read(name).also {
                                if (name.startsWith("state.xml.tmp.")) onStagedRead()
                            }
                    },
                )
            StudioAppearanceStore(files).use { store ->
                val before = migrate(store)
                val unavailable = project.copy(presence = TargetPresence.UNAVAILABLE)
                val writer = projects(store)
                val unavailableResult =
                    writer.open(
                        request.copy(target = unavailable),
                        UUID.randomUUID(),
                        StudioTargetLifetime(unavailable),
                    )
                assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE), unavailableResult)
                val replaced = writer.open(request, UUID.randomUUID(), StudioTargetLifetime(next))
                assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_REPLACED), replaced)
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                    writer.open(request, UUID.randomUUID(), StudioTargetLifetime(null)),
                )
                val other = project.copy(target = StudioTarget.Project(StudioProjectKey("/work/other")))
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                    writer.open(request, UUID.randomUUID(), StudioTargetLifetime(other)),
                )
                for (replacement in listOf(next, null, unavailable)) {
                    val lifetime = StudioTargetLifetime(project)
                    onStagedRead = { lifetime.update(replacement) }
                    val invalidated = writer.open(request, UUID.randomUUID(), lifetime)
                    assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_REPLACED), invalidated)
                    assertEquals(StoreLoad.Ready(before), store.load())
                }
                onStagedRead = {}
                files.arm(IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE))
                assertEquals(
                    Submission.StoreUnavailable(StoreIssue.IO),
                    writer.open(request, UUID.randomUUID(), firstLifetime),
                )
                assertEquals(StoreLoad.Ready(before), store.load())
            }
        }

    @Test
    fun `a closing project does not wait for an admitted state move`() =
        runBlocking {
            val lifetime = StudioTargetLifetime(project)
            val invalidated = CountDownLatch(1)
            val closing =
                Thread {
                    lifetime.update(null)
                    invalidated.countDown()
                }
            val actual = openStudioFiles(studio)
            var opening = false
            val files =
                object : StudioFiles by actual {
                    override fun replace(
                        source: String,
                        destination: String,
                    ) {
                        if (opening && destination == "state.xml") {
                            closing.start()
                            assertTrue(
                                invalidated.await(5, TimeUnit.SECONDS),
                                "Project close waited for the state move",
                            )
                        }
                        actual.replace(source, destination)
                    }
                }
            StudioAppearanceStore(files).use { store ->
                migrate(store)
                opening = true
                val result = projects(store).open(request, UUID.randomUUID(), lifetime)
                val document = assertIs<Submission.Admitted<StudioDocument>>(result).result
                assertNull(lifetime.observe())
                assertEquals(StoreLoad.Ready(document), store.load())
            }
        }

    @Test
    fun `closing before admission prevents a state move`() {
        val lifetime = StudioTargetLifetime(project)
        val accepted =
            lifetime.admits {
                lifetime.update(null)
                true
            }
        assertFalse(accepted)
    }

    @Test
    fun `a new project uses the accepted project appearance when another project owns Current`() =
        runBlocking {
            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                val active = activateProject(store)
                val selected = requireNotNull(StudioTargets.current(active, target))
                val next =
                    TargetObservation(StudioTarget.Project(StudioProjectKey("/work/next")), 2, TargetPresence.INACTIVE)
                val writer = projects(store)
                val opening = StudioProjectOpen(next, "Next", target)
                val nextLifetime = StudioTargetLifetime(next)
                val stale = writer.open(opening.copy(source = StudioTarget.Global), UUID.randomUUID(), nextLifetime)
                assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_REPLACED), stale)
                val admitted =
                    assertIs<Submission.Admitted<StudioDocument>>(writer.open(opening, UUID.randomUUID(), nextLifetime))
                val captured = requireNotNull(StudioTargets.current(admitted.result, next.target))
                assertEquals(selected.appearance, captured.appearance)
                assertEquals(active.runtime, admitted.result.runtime)
                assertEquals(active.currents.global, admitted.result.currents.global)
            }
        }

    @Test
    fun `closing the last project retains the pin and rotation separately from Global choices`() =
        runBlocking {
            val observation = lastProjectObservation()
            val lifetime = StudioTargetLifetime(observation)
            val (accepted, savedDraft) =
                StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                    val active = activateProject(store)
                    val saved = editedJournalRecord(active)
                    assertIs<DraftWriteResult.Saved>(StudioDraftStore(store).save(saved, "keep-draft"))
                    val before = assertIs<StoreLoad.Ready>(store.load()).document
                    assertEquals(1, before.sessions.size)
                    val close = lastProject(before, observation)
                    val writer = projects(store)
                    val result = writer.closeLast(close, UUID.randomUUID(), lifetime)
                    val after = assertIs<Submission.Admitted<StudioDocument>>(result).result
                    val continuation = requireNotNull(after.runtime.effectiveContinuation)
                    val outgoing = requireNotNull(StudioTargets.current(before, target))
                    val current = after.currents.global
                    assertEquals(outgoing.appearance, current.appearance)
                    assertNotSame(outgoing.appearance.accent, current.appearance.accent)
                    assertEquals("#5CCFE6", StudioAccentEditing.stored(current.appearance, AyuVariant.MIRAGE))
                    assertEquals(before.currents.global.revision + 1, current.revision)
                    assertNull(current.source)
                    assertEquals(outgoing.appearance, continuation.requested)
                    assertEquals(close.owner, continuation.source)
                    assertEquals(close.accent, continuation.accent)
                    val rotation = requireNotNull(before.runtime.rotation)
                    val owner = RuntimeOwner(StudioTarget.Global, current.revision)
                    val expectedRotation = rotation.copy(owner = owner, output = rotation.output?.copy(owner = owner))
                    assertEquals(expectedRotation, after.runtime.rotation)
                    assertEquals(before.currents.projects, after.currents.projects)
                    assertEquals(before.catalog, after.catalog)
                    assertEquals(before.shared, after.shared)
                    assertEquals(before.sessions, after.sessions)
                    assertEquals(Submission.Admitted(after), writer.closeLast(close, UUID.randomUUID(), lifetime))
                    after to saved
                }
            StudioAppearanceStore(openStudioFiles(studio)).use { reopened ->
                val restored = assertIs<StoreLoad.Ready>(reopened.load()).document
                assertEquals(accepted, restored)
                assertEquals(savedDraft, restored.sessions.single { it.id == savedDraft.id })
                val session =
                    requireNotNull(
                        StudioSessionRecords.current(restored, StudioTarget.Global, "global", DraftId("continuity")),
                    )
                val draft = session.work.drafts.single()
                assertEquals(accepted.currents.global.appearance, draft.appearance)
                assertEquals(
                    "#F07178",
                    accepted.runtime.effectiveContinuation
                        ?.accent
                        ?.resolved
                        ?.hex,
                )
            }
        }

    @Test
    fun `last close retains its continuation after an independent System disclosure save`() =
        runBlocking {
            val observation = lastProjectObservation()
            val lifetime = StudioTargetLifetime(observation)
            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                val before = activateProject(store)
                val close = lastProject(before, observation)
                val queue = Mutex()
                val preferences = StudioUiPreferenceStore(store, queue, ioDispatcher)
                assertEquals(
                    StudioDisclosureSave.Saved(true),
                    preferences.setExpanded(StudioDisclosure.SYSTEM, true, UUID.randomUUID()),
                )
                val disclosed = assertIs<StoreLoad.Ready>(store.load()).document
                assertNotEquals(before.auxiliary.ui, disclosed.auxiliary.ui)

                val writer = StudioProjectStore(store, queue, ioDispatcher)
                val result = writer.closeLast(close, UUID.randomUUID(), lifetime)
                val after = assertIs<Submission.Admitted<StudioDocument>>(result).result
                val continuation = requireNotNull(after.runtime.effectiveContinuation)
                assertEquals(close.accent, continuation.accent)
                assertEquals(disclosed.auxiliary.ui, after.auxiliary.ui)
            }
        }

    @Test
    fun `last close cannot replace Global from an old appearance or newer focus`() =
        runBlocking {
            val observation = lastProjectObservation()
            val lifetime = StudioTargetLifetime(observation)
            val replacement = observation.copy(outgoing = project.copy(generation = 3))
            val actual = openStudioFiles(studio)
            var reopenDuringStaging = false
            val stagedFiles =
                object : StudioFiles by actual {
                    override fun read(name: String): ByteArray? =
                        actual.read(name).also {
                            if (reopenDuringStaging && name.startsWith("state.xml.tmp.")) lifetime.update(replacement)
                        }
                }
            val files = FaultingStudioFiles(stagedFiles)
            StudioAppearanceStore(files).use { store ->
                val before = activateProject(store)
                val writer = projects(store)
                val close = lastProject(before, observation)
                val newerGlobal = observation.copy(global = observation.global.copy(generation = 3))
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                    writer.closeLast(close, UUID.randomUUID(), StudioTargetLifetime(newerGlobal)),
                )
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                    writer.closeLast(close, UUID.randomUUID(), StudioTargetLifetime(replacement)),
                )
                val stillOpen =
                    writer.closeLast(
                        close.copy(observation = replacement),
                        UUID.randomUUID(),
                        StudioTargetLifetime(replacement),
                    )
                assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE), stillOpen)
                reopenDuringStaging = true
                val interrupted = writer.closeLast(close, UUID.randomUUID(), lifetime)
                assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_REPLACED), interrupted)
                assertEquals(StoreLoad.Ready(before), store.load())

                lifetime.update(observation)
                files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE))
                assertEquals(Submission.NoChanges, writer.closeLast(close, UUID.randomUUID(), lifetime))
                assertEquals(StoreLoad.Ready(before), store.load())

                reopenDuringStaging = false
                lifetime.update(observation)
                val saved = editedJournalRecord(before)
                assertIs<DraftWriteResult.Saved>(StudioDraftStore(store).save(saved, "new-draft"))
                val latest = assertIs<StoreLoad.Ready>(store.load())
                assertNotEquals(before, latest.document)
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.TARGET_REPLACED),
                    writer.closeLast(close, UUID.randomUUID(), lifetime),
                )
                assertEquals(latest, store.load())
            }
        }

    @Test
    fun `last close reads the rotation result committed ahead of it in the queue`() =
        runBlocking {
            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                val before = activateProject(store)
                val rotation = requireNotNull(before.runtime.rotation)
                val next =
                    before.copy(
                        header = before.header.copy(revision = before.header.revision + 1, transactionId = "next-step"),
                        runtime = before.runtime.copy(rotation = rotation.copy(sequenceCursorRaw = 5)),
                    )
                val queue = Mutex(locked = true)
                val writer = StudioProjectStore(store, queue, ioDispatcher)
                val closing =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        writer.closeLast(UUID.randomUUID(), admits = { true }, onAccepted = {}) {
                            lastProject(it, lastProjectObservation())
                        }
                    }
                try {
                    accept(store, before, next, target)
                } finally {
                    queue.unlock()
                }
                val accepted = assertIs<Submission.Admitted<StudioDocument>>(closing.await()).result
                val checkpoint = requireNotNull(accepted.runtime.rotation)
                assertEquals(5, checkpoint.sequenceCursorRaw)
                assertEquals(StudioTarget.Global, checkpoint.owner.target)
            }
        }

    @Test
    fun `last close retries cleanup and restarts without another ownership transfer`() =
        runBlocking {
            val observation = lastProjectObservation()
            val lifetime = StudioTargetLifetime(observation)
            val files = FaultingStudioFiles(openStudioFiles(studio))
            val operation = UUID.randomUUID()
            val close =
                StudioAppearanceStore(files).use { store ->
                    val request = lastProject(activateProject(store), observation)
                    files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE))
                    var transferred = false
                    val result = projects(store).closeLast(request, operation, lifetime) { transferred = true }
                    val accepted = assertIs<Submission.Admitted<StudioDocument>>(result)
                    assertEquals(StoreLoad.Ready(accepted.result), store.load())
                    assertTrue(transferred)
                    request
                }
            StudioAppearanceStore(openStudioFiles(studio)).use { reopened ->
                val recovered =
                    assertIs<StudioBootstrapResult.Ready>(
                        StudioBootstrap(reopened, options, "/work").load("restart"),
                    )
                assertEquals(close.baseline.header.revision + 1, recovered.document.header.revision)
                assertEquals(operation.toString(), recovered.document.header.transactionId)
                assertEquals(
                    close.accent,
                    recovered.document.runtime.effectiveContinuation
                        ?.accent,
                )
                val repeated = projects(reopened).closeLast(close, UUID.randomUUID(), lifetime)
                assertEquals(Submission.Admitted(recovered.document), repeated)
            }
        }

    @Test
    fun `a confirmed last close keeps its rotation even when journal cleanup waits for restart`() =
        runBlocking {
            val observation = lastProjectObservation()
            val files = FaultingStudioFiles(openStudioFiles(studio))
            val operation = UUID.randomUUID()
            val accepted =
                StudioAppearanceStore(files).use { store ->
                    val close = lastProject(activateProject(store), observation)
                    val cleanup = IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE)
                    files.arm(cleanup, cleanup)
                    var transferred = false
                    val result =
                        projects(store).closeLast(close, operation, StudioTargetLifetime(observation)) {
                            transferred = true
                        }
                    assertEquals(Submission.Recovery(operation.toString()), result)
                    assertTrue(transferred)
                    assertIs<StoreLoad.Recovering>(store.load())
                    requireNotNull(store.confirmedDocument).also { confirmed ->
                        assertEquals(operation.toString(), confirmed.header.transactionId)
                        assertEquals(StudioTarget.Global, requireNotNull(confirmed.runtime.rotation).owner.target)
                    }
                }
            StudioAppearanceStore(openStudioFiles(studio)).use { reopened ->
                val result = StudioBootstrap(reopened, options, "/work").load("restart-after-cleanup-failure")
                assertEquals(accepted, assertIs<StudioBootstrapResult.Ready>(result).document)
            }
        }

    @Test
    fun `a committed project awaiting cleanup reopens once after restart`() =
        runBlocking {
            val files = FaultingStudioFiles(openStudioFiles(studio))
            val accepted =
                StudioAppearanceStore(files).use { store ->
                    val before = migrate(store)
                    val operation = UUID.randomUUID()
                    files.arm(IoEvent(IoOperation.REMOVE, "pending.xml", IoBoundary.BEFORE))
                    assertEquals(
                        Submission.Recovery(operation.toString()),
                        projects(store).open(request, operation, firstLifetime),
                    )
                    val pending = assertIs<StoreLoad.Recovering>(store.load())
                    assertEquals(RecoveryPurpose.Metadata, pending.journal.recovery.purpose)
                    assertTrue(pending.journal.receipts.isEmpty())
                    val document = requireNotNull(pending.document)
                    assertEquals(
                        before.currents.global.appearance,
                        document.currents.projects
                            .single()
                            .current.appearance,
                    )
                    document
                }

            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                val result = StudioBootstrap(store, options, "/work").load("reopen")
                assertEquals(StudioBootstrapResult.Ready(accepted), result)
                assertEquals(accepted, initialize(store))
            }
        }

    @Test
    fun `lost preparation acknowledgement leaves the project absent until a confirmed retry`() =
        runBlocking {
            val files = FaultingStudioFiles(openStudioFiles(studio))
            val original =
                StudioAppearanceStore(files).use { store ->
                    val before = migrate(store)
                    val operation = UUID.randomUUID()
                    files.arm(IoEvent(IoOperation.REPLACE, "pending.xml", IoBoundary.AFTER))
                    assertEquals(
                        Submission.Recovery(operation.toString()),
                        projects(store).open(request, operation, firstLifetime),
                    )
                    val pending = assertIs<StoreLoad.Recovering>(store.load())
                    assertEquals(before, pending.document)
                    assertEquals(RecoveryPurpose.Metadata, pending.journal.recovery.purpose)
                    before
                }

            StudioAppearanceStore(openStudioFiles(studio)).use { store ->
                val reopened = StudioBootstrap(store, options, "/work").load("reopen")
                assertEquals(StudioBootstrapResult.Ready(original), reopened)
                assertTrue(original.currents.projects.isEmpty())
                val accepted = initialize(store)
                assertEquals(
                    target.key,
                    accepted.currents.projects
                        .single()
                        .key,
                )
                assertEquals(original.header.revision + 1, accepted.header.revision)
            }
        }

    @Test
    fun `retry confirms an unknown commit and keeps the first accepted project generation`() =
        runBlocking {
            val files = FaultingStudioFiles(openStudioFiles(studio))
            StudioAppearanceStore(files).use { store ->
                val before = migrate(store)
                val writer = projects(store)
                val operation = UUID.randomUUID()
                files.arm(
                    IoEvent(IoOperation.REPLACE, "state.xml", IoBoundary.AFTER),
                    IoEvent(IoOperation.READ, "state.xml", IoBoundary.BEFORE),
                )
                assertEquals(Submission.Recovery(operation.toString()), writer.open(request, operation, firstLifetime))
                val recovered = writer.open(request.copy(displayName = "Renamed"), UUID.randomUUID(), firstLifetime)
                val accepted = assertIs<Submission.Admitted<StudioDocument>>(recovered).result
                assertEquals(operation.toString(), accepted.header.transactionId)
                assertEquals(before.header.revision + 1, accepted.header.revision)
                assertEquals(
                    "New",
                    accepted.currents.projects
                        .single()
                        .displayName,
                )
                assertEquals(StoreLoad.Ready(accepted), store.load())
            }
        }

    @Test
    fun `failed preparation and commit leave the accepted source unchanged`() =
        runBlocking {
            val files = FaultingStudioFiles(openStudioFiles(studio))
            StudioAppearanceStore(files).use { store ->
                val before = migrate(store)
                val writer = projects(store)
                for (destination in listOf("pending.xml", "state.xml")) {
                    files.arm(IoEvent(IoOperation.REPLACE, destination, IoBoundary.BEFORE))
                    val operation = UUID.randomUUID()
                    val result = writer.open(request, operation, firstLifetime)
                    assertEquals(Submission.StoreUnavailable(StoreIssue.IO), result)
                    assertEquals(StoreLoad.Ready(before), store.load())
                }
            }
        }

    @Test
    fun `an unfinished draft save is left with its own recovery owner`() =
        runBlocking {
            val files = FaultingStudioFiles(openStudioFiles(studio))
            StudioAppearanceStore(files).use { store ->
                val before = migrate(store)
                files.arm(IoEvent(IoOperation.REPLACE, "pending.xml", IoBoundary.AFTER))
                assertIs<DraftWriteResult.Failed>(StudioDraftStore(store).save(journalRecord(before), "pending-draft"))
                val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                val opening = projects(store).open(request, UUID.randomUUID(), firstLifetime)
                assertEquals(Submission.Recovery("pending-draft"), opening)
                val after = assertIs<StoreLoad.Recovering>(store.load())
                assertEquals(before, after.document)
                assertEquals(pending, after.journal)
            }
        }

    private suspend fun activateProject(store: StudioAppearanceStore): StudioDocument {
        migrate(store)
        val before = initialize(store)
        val existing = requireNotNull(StudioTargets.current(before, target))
        val session = requireNotNull(StudioSessionRecords.current(before, target, "existing", DraftId("active")))
        val edit =
            StudioAccentEditing.choose(
                session.work.drafts.single(),
                AyuVariant.MIRAGE,
                AccentHex.unsafeOf("#5CCFE6"),
            )
        val current = existing.copy(appearance = edit.appearance, revision = existing.revision + 1)
        val owner = RuntimeOwner(target, current.revision)
        val rotation =
            requireNotNull(before.runtime.rotation).copy(
                owner = owner,
                sequenceCursorRaw = 4,
                successfulStepSerial = 5,
                lastSuccessfulStepEpochMillis = 1_000,
                output = RotationOutput(owner, AyuVariant.MIRAGE, "#F28779"),
                schedule = RotationSchedule(1_000, 21_601_000, 21_600_000, 6),
                resume = RotationResume.KeepDeadline,
            )
        val active =
            StudioTargets.replace(before, target, current).copy(
                header = before.header.copy(revision = before.header.revision + 1, transactionId = "focused"),
                runtime = before.runtime.copy(rotation = rotation),
            )
        accept(store, before, active, target)
        return active
    }

    private fun lastProject(
        document: StudioDocument,
        observation: StudioLastProjectObservation,
    ): StudioLastProjectClose {
        val owner = requireNotNull(document.runtime.rotation).owner
        val pinField =
            document.shared.mappings.records
                .single { it.key.name == "projectAccents" }
        val pins = assertIs<RawValue.OrderedMap>(pinField.value)
        val pin = assertIs<RawValue.Text>(pins.entries.single { it.key == target.key.value }.value)
        val address = FieldAddress(pinField.key, FieldPart.MapEntry(target.key.value))
        val accent =
            StudioAccentContinuation(
                AyuVariant.MIRAGE,
                ResolvedAccent(AccentResolver.Source.PROJECT_OVERRIDE, pin.value),
                StudioList(listOf(StudioAcceptedInput(address, FieldValue.Present(pin)))),
            )
        return StudioLastProjectClose(owner, observation, document, accent)
    }

    private fun lastProjectObservation() =
        StudioLastProjectObservation(
            outgoing = project.copy(presence = TargetPresence.UNAVAILABLE),
            global = TargetObservation(StudioTarget.Global, 2, TargetPresence.ACTIVE),
        )

    private fun accept(
        store: StudioAppearanceStore,
        before: StudioDocument,
        candidate: StudioDocument,
        target: StudioTarget,
    ) {
        val plan = RecoveryPlan(target, StudioList(emptyList()))
        val token = assertIs<PrepareResult.Prepared>(store.prepare(before.header.revision, candidate, plan)).token
        assertIs<CommitResult.Committed>(store.commit(token, candidate.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(token))
    }

    private fun projects(store: StudioAppearanceStore): StudioProjectStore =
        StudioApplyCoordinator(
            store,
            Mutex(),
            ioDispatcher,
            flush = { error("Opening a project does not save a draft") },
            observe = { _, _ -> error("Opening a project does not request any native effects") },
            leases =
                StudioApplyLeases(
                    acquire = { error("Opening a project does not acquire native surfaces") },
                    recover = { _, _ -> error("Project initialization has no native receipts") },
                ),
        ).projects

    private suspend fun initialize(store: StudioAppearanceStore): StudioDocument =
        assertIs<Submission.Admitted<StudioDocument>>(
            projects(store).open(request, UUID.randomUUID(), firstLifetime),
        ).result

    private fun migrate(
        store: StudioAppearanceStore,
        iconAccent: Boolean = false,
    ): StudioDocument {
        Files.createDirectories(options)
        Files.writeString(
            options.resolve("ayuIslands.xml"),
            """
            <application><component name="AyuIslandsSettings">
                <option name="mirageAccent" value="#FFCD66" />
                <option name="glowShape" value="WAVEFORM" />
                <option name="accentRotationEnabled" value="true" />
                <option name="accentRotationIntervalHours" value="6" />
                <option name="projectIconAccentEnabled" value="$iconAccent" />
            </component></application>
            """.trimIndent(),
        )
        Files.writeString(
            options.resolve("ayuIslandsAccentMappings.xml"),
            """
            <application><component name="AyuIslandsAccentMappings">
                <option name="projectAccents"><map><entry key="/work/new" value="#F07178" /></map></option>
            </component></application>
            """.trimIndent(),
        )
        return assertIs<StudioBootstrapResult.Ready>(
            StudioBootstrap(store, options, "/work").load("migration"),
        ).document
    }
}
