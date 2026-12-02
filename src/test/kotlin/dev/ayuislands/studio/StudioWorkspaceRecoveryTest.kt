package dev.ayuislands.studio

import com.intellij.openapi.util.registry.RegistryValue
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.projectview.RootPathBaseline
import dev.ayuislands.projectview.RootPathLease
import dev.ayuislands.projectview.RootPathMetadata
import dev.ayuislands.projectview.RootPathReading
import dev.ayuislands.projectview.RootPathWrite
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.session.OwnerAcceptance
import dev.ayuislands.studio.session.OwnerRollback
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioOwnerJournal
import dev.ayuislands.studio.session.StudioOwnerWork
import dev.ayuislands.studio.session.StudioRootPathReceipt
import dev.ayuislands.studio.session.StudioRootPathState
import dev.ayuislands.studio.session.StudioWorkspaceReceipts
import dev.ayuislands.studio.session.WorkspaceNativeField
import dev.ayuislands.studio.session.withWorkspaceEffects
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StudioWorkspaceRecoveryTest {
    @TempDir
    lateinit var directory: Path

    private val state = AyuIslandsState()
    private val lease = RootPathLease()
    private val oldProcess = StudioProcess(21, Instant.ofEpochSecond(100))
    private val restarted = StudioProcess(21, Instant.ofEpochSecond(200))
    private val dormant = RootPathMetadata(active = false, shown = false, changed = true)
    private val active = RootPathMetadata(active = true, shown = true, changed = true)
    private val ownerToken = "workspace/$TRANSACTION_ID/scrollbars"

    @BeforeTest
    fun setUp() {
        val settings = mockk<AyuIslandsSettings>()
        every { settings.state } returns state
        mockkObject(AyuIslandsSettings.Companion)
        every { AyuIslandsSettings.getInstance() } returns settings
        setMetadata(active)
    }

    @AfterTest
    fun tearDown() = unmockkObject(AyuIslandsSettings.Companion)

    @Test
    fun `restart restores exact Registry override and retires lost native handles`() {
        val root = rootReceipt()
        val renderer = receipt(WorkspaceNativeField.PROJECT_RENDERER, 0)
        val scrollbar = receipt(WorkspaceNativeField.EDITOR_SIZE, 1)
        val leftWidth = receipt(WorkspaceNativeField.WIDTH_FIRST_SIZE, 2)
        val rightWidth = receipt(WorkspaceNativeField.WIDTH_LAST_SIZE, 3)
        val native = RegistryFixture()
        prepare(listOf(root, renderer, scrollbar, leftWidth, rightWidth))

        recover(native) { journal, work, store ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            val settled = assertIs<StoreLoad.Recovering>(store.load()).journal.receipts
            assertEquals(
                listOf(
                    root.copy(status = RestoreStatus.RESTORED),
                    renderer.copy(status = RestoreStatus.RESTORED),
                    scrollbar.copy(status = RestoreStatus.RESTORED),
                    leftWidth.copy(status = RestoreStatus.KEPT_AFTER_RESTART),
                    rightWidth.copy(status = RestoreStatus.KEPT_AFTER_RESTART),
                ),
                settled,
            )
            assertEquals("TRUE", native.raw)
            assertEquals(dormant, metadata())
            assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            assertIs<StoreLoad.Ready>(store.load())
        }
        assertEquals(listOf("TRUE"), native.writes)
    }

    @Test
    fun `a manual Registry value remains untouched and the root receipt stays pending`() {
        val root = rootReceipt()
        val native = RegistryFixture("FALSE")
        prepare(listOf(root))

        recover(native) { journal, work, store ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals(
                listOf(root.copy(status = RestoreStatus.UNAVAILABLE)),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts,
            )
            assertEquals("FALSE", native.raw)
            assertEquals(active, metadata())
        }
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `a newer write of the planned Registry value blocks restoration`() {
        val native = RegistryFixture(changedInThisProcess = true)
        val root = rootReceipt()
        prepare(listOf(root))

        recover(native) { journal, work, store ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals(
                root.copy(status = RestoreStatus.UNAVAILABLE),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts.single(),
            )
            assertEquals("false", native.raw)
            assertEquals(active, metadata())
        }
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `a receipt for an unsupported native field leaves the journal intact`() {
        val native = RegistryFixture()
        val receipts = listOf(rootReceipt(), receipt(WorkspaceNativeField.GIT_PROPERTY, 0))
        prepare(receipts)

        recover(native) { journal, work, store ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals(receipts, assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)
        }
        assertEquals(0, native.lookups)
    }

    @Test
    fun `a matching Registry value without the written lease marker does not authorize rollback`() {
        setMetadata(dormant)
        val native = RegistryFixture()
        prepare(listOf(rootReceipt()))

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals("false", native.raw)
            assertEquals(dormant, metadata())
        }
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `an already restored native value repairs only its outstanding lease metadata`() {
        val native = RegistryFixture("TRUE", changedInThisProcess = true)
        prepare(listOf(rootReceipt()))

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(dormant, metadata())
        }
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `restart restores a hidden path after an interrupted release reset the Registry`() {
        val priorMetadata = active.copy(changed = false)
        val released = RootPathMetadata(active = false, shown = false, changed = false)
        setMetadata(released)
        val native = RegistryFixture("true")
        val before = RootPathReading("false", RootPathBaseline(shown = false, changed = true))
        val root =
            StudioRootPathReceipt.encode(
                ownerToken,
                StudioRootPathState(oldProcess, before, priorMetadata, RootPathWrite.Reset, released),
            )
        prepare(listOf(root))

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals("false", native.raw)
            assertEquals(priorMetadata, metadata())
        }
        assertEquals(listOf("false"), native.writes)
    }

    @Test
    fun `a changed platform default cannot be reported as the restored baseline`() {
        val planned = active.copy(changed = false)
        setMetadata(planned)
        val native = RegistryFixture(defaultRaw = "TRUE")
        val root =
            rootReceipt(
                before = RootPathReading("true", RootPathBaseline(shown = true, changed = false)),
                plannedMetadata = planned,
            )
        prepare(listOf(root))

        recover(native) { journal, work, store ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals("TRUE", native.raw)
            assertEquals(planned, metadata())
            assertEquals(
                root.copy(status = RestoreStatus.UNAVAILABLE),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts.single(),
            )
        }
        assertEquals(listOf("reset"), native.writes)
    }

    @Test
    fun `restart restores the platform default without creating an override`() {
        val planned = active.copy(changed = false)
        setMetadata(planned)
        val native = RegistryFixture()
        prepare(
            listOf(
                rootReceipt(
                    before = RootPathReading("true", RootPathBaseline(shown = true, changed = false)),
                    plannedMetadata = planned,
                ),
            ),
        )

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals("true", native.raw)
            assertEquals(dormant, metadata())
        }
        assertEquals(listOf("reset"), native.writes)
    }

    @Test
    fun `a failed Registry restore can be retried from the same durable journal`() {
        val root = rootReceipt()
        val native = RegistryFixture().apply { failNextWrite = true }
        prepare(listOf(root))

        recover(native) { journal, work, store ->
            assertEquals(EffectOwner.WORKSPACE, assertIs<OwnerRollback.OwnerFailed>(journal.rollback(work)).owner)
            assertEquals(
                root.copy(status = RestoreStatus.UNAVAILABLE),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts.single(),
            )
            assertEquals(active, metadata())
            assertEquals("false", native.raw)
        }
        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(dormant, metadata())
        }
        assertEquals(listOf("TRUE"), native.writes)
    }

    @Test
    fun `an accepted Apply has no Registry write during restart cleanup`() {
        val native = RegistryFixture()
        prepare(listOf(rootReceipt()), committed = true)

        recover(native) { journal, work, store ->
            assertEquals(OwnerAcceptance.Completed, journal.accept(work))
            assertEquals(JournalResult.Acknowledged, store.finishAccepted(work.journal.token))
            assertEquals(active, metadata())
        }
        assertEquals(0, native.lookups)
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `missing or same-process identity keeps the journal untouched`() {
        val native = RegistryFixture()
        val root = rootReceipt()
        prepare(listOf(root))

        for (current in listOf(null, oldProcess)) {
            recover(native, current) { journal, work, store ->
                assertEquals(OwnerRollback.Pending, journal.rollback(work))
                assertEquals(listOf(root), assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)
            }
        }
        assertEquals(0, native.lookups)
    }

    private fun rootReceipt(
        before: RootPathReading = RootPathReading("TRUE", RootPathBaseline(shown = true, changed = true)),
        plannedMetadata: RootPathMetadata = active,
    ): PortableReceipt =
        StudioRootPathReceipt.encode(
            ownerToken,
            StudioRootPathState(oldProcess, before, dormant, RootPathWrite.SetVisibility(false), plannedMetadata),
        )

    private fun receipt(
        field: WorkspaceNativeField,
        index: Int,
    ): PortableReceipt =
        StudioWorkspaceReceipts.create(
            NativeFieldIdentity("$ownerToken/$index", field.name, ownerToken),
            oldProcess,
            RawValue.Integer(1),
            RawValue.Integer(2),
        )

    private fun prepare(
        receipts: List<PortableReceipt>,
        committed: Boolean = false,
    ) {
        val initial = catalogTestDocument()
        val candidate = initial.copy(header = initial.header.copy(revision = 1, transactionId = TRANSACTION_ID))
        StudioAppearanceStore(openStudioFiles(directory)).use { store ->
            assertEquals(StoreLoad.Empty, store.load())
            assertEquals(JournalResult.Acknowledged, store.preserveSource(initial.header.migration))
            val bootstrap = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
            val seed = assertIs<PrepareResult.Prepared>(store.prepare(-1, initial, bootstrap)).token
            assertIs<CommitResult.Committed>(store.commit(seed, initial.runtime))
            assertEquals(JournalResult.Acknowledged, store.finishAccepted(seed))
            val plan = bootstrap.copy(owners = StudioList(listOf(EffectOwner.WORKSPACE)))
            val pending = assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, plan)).token
            assertEquals(JournalResult.Acknowledged, store.recordRecovery(pending, receipts))
            if (committed) assertIs<CommitResult.Committed>(store.commit(pending, candidate.runtime))
        }
    }

    private fun recover(
        native: RegistryFixture,
        current: StudioProcess? = restarted,
        block: suspend (StudioOwnerJournal, StudioOwnerWork, StudioAppearanceStore) -> Unit,
    ) {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                val edt = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()
                val leases =
                    StudioApplyLeases(
                        acquire = { error("Recovery must not acquire an Apply lease") },
                        recover = { _, _ -> null },
                    ).withWorkspaceEffects(
                        nativeDispatcher = edt,
                        observeTargets = { error("Recovery must not observe open projects") },
                        isLicensed = { error("Recovery must not check the current license") },
                        observeProcess = {
                            current?.let { Result.success(it) }
                                ?: Result.failure(IllegalStateException("Process unavailable"))
                        },
                        restoreRootPath = { plan -> lease.restoreAfterRestart(native.lookup(), plan) },
                    )
                runBlocking {
                    val recovery = requireNotNull(leases.recover(pending, store.resolveOutcome(pending.token)))
                    block(StudioOwnerJournal(store, io), StudioOwnerWork(pending, recovery::recover), store)
                }
            }
        }
    }

    private fun metadata(): RootPathMetadata =
        RootPathMetadata(state.hasRootPathLease, state.wasRootPathShown, state.wasRootPathChanged)

    private fun setMetadata(metadata: RootPathMetadata) {
        state.hasRootPathLease = metadata.active
        state.wasRootPathShown = metadata.shown
        state.wasRootPathChanged = metadata.changed
    }

    private class RegistryFixture(
        var raw: String = "false",
        private val defaultRaw: String = "true",
        private var changedInThisProcess: Boolean = false,
    ) {
        private val registry = mockk<RegistryValue>()
        val writes = mutableListOf<String>()
        var failNextWrite = false
        var lookups = 0
            private set

        init {
            every { registry.key } returns ProjectViewScrollbarManager.SHOW_URL_KEY
            every { registry.asString() } answers { raw }
            every { registry.asBoolean() } answers { raw.toBoolean() }
            every { registry.isChangedFromDefault() } answers { raw != defaultRaw }
            every { registry.isChangedSinceAppStart } answers { changedInThisProcess }
            every { registry.setValue(any<String>()) } answers {
                assertTrue(SwingUtilities.isEventDispatchThread())
                if (failNextWrite) {
                    failNextWrite = false
                    error("Registry write failed")
                }
                raw = firstArg()
                changedInThisProcess = true
                writes.add(raw)
            }
            every { registry.resetToDefault() } answers {
                assertTrue(SwingUtilities.isEventDispatchThread())
                raw = defaultRaw
                changedInThisProcess = true
                writes.add("reset")
            }
        }

        fun lookup(): RegistryValue {
            assertTrue(SwingUtilities.isEventDispatchThread())
            lookups += 1
            return registry
        }
    }

    companion object {
        private const val TRANSACTION_ID = "workspace-cold-apply"
    }
}
