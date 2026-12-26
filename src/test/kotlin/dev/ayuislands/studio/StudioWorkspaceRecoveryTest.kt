package dev.ayuislands.studio

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.util.registry.RegistryValue
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.projectview.RootPathBaseline
import dev.ayuislands.projectview.RootPathLease
import dev.ayuislands.projectview.RootPathMetadata
import dev.ayuislands.projectview.RootPathReading
import dev.ayuislands.projectview.RootPathWrite
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.CommitResolution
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
import dev.ayuislands.studio.session.rootPathMetadata
import dev.ayuislands.studio.session.withRootPathMetadata
import dev.ayuislands.studio.session.withWorkspaceEffects
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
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

    private val lease = RootPathLease()
    private val oldProcess = StudioProcess(21, Instant.ofEpochSecond(100))
    private val restarted = StudioProcess(21, Instant.ofEpochSecond(200))
    private val dormant = RootPathMetadata(active = false, shown = false, changed = true)
    private val active = RootPathMetadata(active = true, shown = true, changed = true)
    private val ownerToken = "workspace/$TRANSACTION_ID/scrollbars"

    @BeforeTest
    fun setUp() = mockkStatic(PropertiesComponent::class)

    @AfterTest
    fun tearDown() = unmockkStatic(PropertiesComponent::class)

    @Test
    fun `restart restores exact Registry override and retires lost native handles`() {
        val root = rootReceipt()
        val renderer = receipt(WorkspaceNativeField.PROJECT_RENDERER, 0)
        val scrollbar = receipt(WorkspaceNativeField.EDITOR_SIZE, 1)
        val leftWidth = receipt(WorkspaceNativeField.WIDTH_FIRST_SIZE, 2)
        val rightWidth = receipt(WorkspaceNativeField.WIDTH_LAST_SIZE, 3)
        val commitRenderer = receipt(WorkspaceNativeField.COMMIT_RENDERER, 4)
        val native = RegistryFixture()
        prepare(listOf(root, renderer, scrollbar, leftWidth, rightWidth, commitRenderer))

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
                    commitRenderer.copy(status = RestoreStatus.RESTORED),
                ),
                settled,
            )
            assertEquals("TRUE", native.raw)
            assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            assertEquals(dormant, assertIs<StoreLoad.Ready>(store.load()).document.runtime.rootPathMetadata())
        }
        assertEquals(listOf("TRUE"), native.writes)
    }

    @Test
    fun `a stale rollback leaves a newer Registry edit and replacement journal intact`() {
        val native = RegistryFixture()
        prepare(listOf(rootReceipt()))

        recover(native) { journal, work, store ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            native.raw = "false"
            val unknown = OwnerRollback.Decision(CommitResolution.Unknown)
            assertEquals(unknown, journal.rollback(work))

            val replacement = with(work.journal.candidate) { copy(header = header.copy(transactionId = "next-apply")) }
            val prepared = assertIs<PrepareResult.Prepared>(store.prepare(0, replacement, work.journal.recovery))
            assertEquals(unknown, journal.rollback(work))
            assertEquals(prepared.journal, assertIs<StoreLoad.Recovering>(store.load()).journal)
        }
        assertEquals("false", native.raw)
        assertEquals(listOf("TRUE"), native.writes)
    }

    @Test
    fun `restart rolls back a settled root journal when the state was never published`() {
        val native = RegistryFixture()
        prepare(listOf(rootReceipt()), publication = Publication.INTERRUPTED)

        recover(native) { journal, work, store ->
            val candidate = work.journal.candidate
            assertEquals(active, candidate.runtime.rootPathMetadata())
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals("TRUE", native.raw)
            assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            assertEquals(dormant, assertIs<StoreLoad.Ready>(store.load()).document.runtime.rootPathMetadata())
        }
        assertEquals(listOf("TRUE"), native.writes)
    }

    @Test
    fun `a settled journal cannot restore a receipt from a different baseline`() {
        val native = RegistryFixture()
        prepare(listOf(rootReceipt()), publication = Publication.INTERRUPTED, baseline = dormant.copy(changed = false))

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
        }
        assertEquals(0, native.lookups)
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `a manual Registry value remains untouched and the root receipt stays pending`() {
        val root = rootReceipt()
        val native = RegistryFixture("FALSE")
        prepare(listOf(root))

        recover(native) { journal, work, store ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals(
                listOf(root.copy(status = RestoreStatus.OWNED)),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts,
            )
            assertEquals("FALSE", native.raw)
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
                root.copy(status = RestoreStatus.OWNED),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts.single(),
            )
            assertEquals("false", native.raw)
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
    fun `a matching Registry value without an observed write does not authorize rollback`() {
        val native = RegistryFixture()
        prepare(listOf(rootReceipt().copy(status = RestoreStatus.PENDING)))

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals("false", native.raw)
        }
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `an already restored native value repairs only its outstanding lease metadata`() {
        val native = RegistryFixture("TRUE", changedInThisProcess = true)
        prepare(listOf(rootReceipt()))

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
        }
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `restart restores a hidden path after an interrupted release reset the Registry`() {
        val priorMetadata = active.copy(changed = false)
        val released = RootPathMetadata(active = false, shown = false, changed = false)
        val native = RegistryFixture("true")
        val before = RootPathReading("false", RootPathBaseline(shown = false, changed = true))
        val root =
            StudioRootPathReceipt.encode(
                ownerToken,
                StudioRootPathState(oldProcess, before, priorMetadata, RootPathWrite.Reset, released),
            )
        prepare(listOf(root.copy(status = RestoreStatus.OWNED)), baseline = priorMetadata)

        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals("false", native.raw)
        }
        assertEquals(listOf("false"), native.writes)
    }

    @Test
    fun `a changed platform default cannot be reported as the restored baseline`() {
        val planned = active.copy(changed = false)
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
            assertEquals(
                root.copy(status = RestoreStatus.OWNED),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts.single(),
            )
        }
        assertEquals(listOf("reset"), native.writes)
    }

    @Test
    fun `restart restores the platform default without creating an override`() {
        val planned = active.copy(changed = false)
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
                root.copy(status = RestoreStatus.OWNED),
                assertIs<StoreLoad.Recovering>(store.load()).journal.receipts.single(),
            )
            assertEquals("false", native.raw)
        }
        recover(native) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
        }
        assertEquals(listOf("TRUE"), native.writes)
    }

    @Test
    fun `restart restores the exact saved Git value even when Apply lost its readback`() {
        val git = gitReceipt(RawValue.Text("0.6200"))
        val divider =
            StudioWorkspaceReceipts.create(
                NativeFieldIdentity("$ownerToken/0", WorkspaceNativeField.GIT_PROPORTION.name, ownerToken),
                oldProcess,
                RawValue.FloatBits(0.62f.toBits()),
                RawValue.FloatBits(0.78f.toBits()),
            )
        val property = GitPropertyFixture("0.78")
        prepare(listOf(divider, git))

        recover(RegistryFixture(), gitProperties = property::lookup) { journal, work, store ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(listOf(divider, git).map { it.copy(status = RestoreStatus.RESTORED) }, work.journal.receipts)
            assertEquals(JournalResult.Acknowledged, store.finishRollback(work.journal.token))
            assertIs<StoreLoad.Ready>(store.load())
        }
        assertEquals("0.6200", property.raw)
        assertEquals(listOf<String?>("0.6200"), property.writes)
    }

    @Test
    fun `restart removes a Git property that was absent before Apply`() {
        val git = gitReceipt(RawValue.Null)
        val property = GitPropertyFixture("0.78")
        prepare(listOf(git))

        recover(RegistryFixture(), gitProperties = property::lookup) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(
                RestoreStatus.RESTORED,
                work.journal.receipts
                    .single()
                    .status,
            )
        }
        assertEquals(null, property.raw)
        assertEquals(listOf<String?>(null), property.writes)
    }

    @Test
    fun `restart preserves an unrelated value at a qualified Git property`() {
        val git = gitReceipt(RawValue.Text("0.62"))
        val property = GitPropertyFixture("0.81")
        prepare(listOf(git))

        recover(RegistryFixture(), gitProperties = property::lookup) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(
                RestoreStatus.FOREIGN,
                work.journal.receipts
                    .single()
                    .status,
            )
        }
        assertEquals("0.81", property.raw)
        assertTrue(property.writes.isEmpty())
    }

    @Test
    fun `restart does not rewrite a Git property already at its baseline`() {
        val property = GitPropertyFixture("0.6200")
        prepare(listOf(gitReceipt(RawValue.Text("0.6200"))))

        recover(RegistryFixture(), gitProperties = property::lookup) { journal, work, _ ->
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(
                RestoreStatus.RESTORED,
                work.journal.receipts
                    .single()
                    .status,
            )
        }
        assertTrue(property.writes.isEmpty())
    }

    @Test
    fun `restart keeps recovery pending if Git storage does not restore the baseline`() {
        val property = GitPropertyFixture("0.78", storesWrites = false)
        prepare(listOf(gitReceipt(RawValue.Text("0.62"))))

        recover(RegistryFixture(), gitProperties = property::lookup) { journal, work, _ ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals(
                RestoreStatus.UNAVAILABLE,
                work.journal.receipts
                    .single()
                    .status,
            )
        }
        assertEquals("0.78", property.raw)
        assertEquals(listOf<String?>("0.62"), property.writes)
    }

    @Test
    fun `a noncanonical planned Git value does not authorize recovery`() {
        val git = gitReceipt(RawValue.Text("0.62"), planned = "0.7800")
        val property = GitPropertyFixture("0.7800")
        prepare(listOf(git))

        recover(RegistryFixture(), gitProperties = property::lookup) { journal, work, _ ->
            assertEquals(OwnerRollback.Pending, journal.rollback(work))
            assertEquals(git, work.journal.receipts.single())
        }
        assertEquals(0, property.lookups)
    }

    @Test
    fun `an accepted Apply has no Registry or Git write during restart cleanup`() {
        val native = RegistryFixture()
        val property = GitPropertyFixture("0.78")
        prepare(listOf(rootReceipt(), gitReceipt(RawValue.Null)), publication = Publication.COMMITTED)

        recover(native, gitProperties = property::lookup) { journal, work, store ->
            assertEquals(OwnerAcceptance.Completed, journal.accept(work))
            assertEquals(JournalResult.Acknowledged, store.finishAccepted(work.journal.token))
            assertEquals(active, assertIs<StoreLoad.Ready>(store.load()).document.runtime.rootPathMetadata())
        }
        assertEquals(0, native.lookups)
        assertEquals(0, property.lookups)
        assertEquals(emptyList(), native.writes)
    }

    @Test
    fun `missing or same-process identity keeps the journal untouched`() {
        val native = RegistryFixture()
        val root = rootReceipt()
        val git = gitReceipt(RawValue.Text("0.62"))
        val property = GitPropertyFixture("0.78")
        prepare(listOf(root, git))

        for (current in listOf(null, oldProcess)) {
            recover(native, current, property::lookup) { journal, work, store ->
                assertEquals(OwnerRollback.Pending, journal.rollback(work))
                assertEquals(listOf(root, git), assertIs<StoreLoad.Recovering>(store.load()).journal.receipts)
            }
        }
        assertEquals(0, native.lookups)
        assertEquals(0, property.lookups)
    }

    private fun rootReceipt(
        before: RootPathReading = RootPathReading("TRUE", RootPathBaseline(shown = true, changed = true)),
        plannedMetadata: RootPathMetadata = active,
    ): PortableReceipt =
        StudioRootPathReceipt
            .encode(
                ownerToken,
                StudioRootPathState(oldProcess, before, dormant, RootPathWrite.SetVisibility(false), plannedMetadata),
            ).copy(status = RestoreStatus.OWNED)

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

    private fun gitReceipt(
        before: RawValue,
        planned: String = "0.78",
    ): PortableReceipt =
        StudioWorkspaceReceipts.create(
            NativeFieldIdentity(GIT_KEY, WorkspaceNativeField.GIT_PROPERTY.name, ownerToken),
            oldProcess,
            before,
            RawValue.Text(planned),
        )

    private enum class Publication { PREPARED, INTERRUPTED, COMMITTED }

    private fun prepare(
        receipts: List<PortableReceipt>,
        publication: Publication = Publication.PREPARED,
        baseline: RootPathMetadata = dormant,
    ) {
        val document = catalogTestDocument()
        val initial = document.copy(runtime = document.runtime.withRootPathMetadata(baseline))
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
            val settled = candidate.runtime.withRootPathMetadata(active)
            when (publication) {
                Publication.PREPARED -> Unit
                Publication.INTERRUPTED -> assertIs<CommitResult.NotCommitted>(store.commit(pending, settled) { false })
                Publication.COMMITTED -> assertIs<CommitResult.Committed>(store.commit(pending, settled))
            }
        }
    }

    private fun recover(
        native: RegistryFixture,
        current: StudioProcess? = restarted,
        gitProperties: () -> PropertiesComponent = { error("Unexpected Git properties lookup") },
        block: suspend (StudioOwnerJournal, StudioOwnerWork, StudioAppearanceStore) -> Unit,
    ) {
        every { PropertiesComponent.getInstance() } answers { gitProperties() }
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            StudioAppearanceStore(openStudioFiles(directory)).use { store ->
                val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                val edt = Executor(SwingUtilities::invokeLater).asCoroutineDispatcher()
                val leases =
                    StudioApplyLeases(
                        acquire = { error("Recovery must not acquire an Apply lease") },
                        recover = { _, _ -> null },
                    ).withWorkspaceEffects(
                        nativeContext = edt,
                        observeTargets = { error("Recovery must not observe open projects") },
                        observeEntitlement = { error("Recovery must not check the current license") },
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

    private class GitPropertyFixture(
        var raw: String?,
        private val storesWrites: Boolean = true,
    ) {
        private val platform = mockk<PropertiesComponent>()
        val writes = mutableListOf<String?>()
        var lookups = 0
            private set

        init {
            every { platform.getValue(GIT_KEY) } answers { raw }
            every { platform.setValue(GIT_KEY, any<String>()) } answers {
                assertTrue(SwingUtilities.isEventDispatchThread())
                val requested = secondArg<String>()
                if (storesWrites) raw = requested
                writes.add(requested)
            }
            every { platform.unsetValue(GIT_KEY) } answers {
                assertTrue(SwingUtilities.isEventDispatchThread())
                raw = null
                writes.add(null)
            }
        }

        fun lookup(): PropertiesComponent {
            assertTrue(SwingUtilities.isEventDispatchThread())
            lookups += 1
            return platform
        }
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
        private const val GIT_KEY = "vcs.log.changes.splitter.proportion"
    }
}
