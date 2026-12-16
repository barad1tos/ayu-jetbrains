package dev.ayuislands.studio

import dev.ayuislands.studio.fields.licenseRecheckDelayMs
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioFiles
import dev.ayuislands.studio.persistence.StudioTargetLifetime
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioBootstrapTest {
    @TempDir
    lateinit var directory: Path

    private val options get() = directory.resolve("options")
    private val studio get() = directory.resolve("studio")
    private val ioDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    @AfterEach
    fun closeDispatcher() = ioDispatcher.close()

    @Test
    fun `concurrent starts share one durable application owner until close`() =
        runBlocking {
            legacySettings()
            var opened = 0
            val application =
                createApplication {
                    opened++
                    open()
                }
            val accepted =
                try {
                    val first = async { application.start() }
                    val second = async { application.start() }
                    val ready = assertIs<StudioApplicationState.Ready>(first.await())
                    assertEquals(ready, second.await())
                    assertEquals(1, opened)
                    assertEquals(ready, application.retry())
                    open().use { contender ->
                        val blocked = assertIs<StoreLoad.ReadOnly>(contender.load())
                        assertEquals(StoreIssue.LOCKED, blocked.issue)
                    }
                    assertNotNull(ready.document)
                } finally {
                    application.close()
                }

            assertEquals(StudioApplicationState.Closed, application.start())
            assertEquals(StudioApplicationState.Closed, application.retry())
            assertEquals(1, opened)
            open().use { store -> assertEquals(StoreLoad.Ready(accepted), store.load()) }
        }

    @Test
    fun `a retained Ready reader sees the next accepted project without reading the store files`() =
        runBlocking {
            legacySettings()
            val files = openStudioFiles(studio)
            var reads = 0
            val counted =
                object : StudioFiles by files {
                    override fun read(name: String): ByteArray? {
                        reads++
                        return files.read(name)
                    }
                }
            val application = createApplication { StudioAppearanceStore(counted) }
            try {
                val ready = assertIs<StudioApplicationState.Ready>(application.start())
                val before = assertNotNull(ready.document)
                val project = StudioTarget.Project(StudioProjectKey("/home/ayu/work/notes"))
                val target = TargetObservation(project, 1, TargetPresence.ACTIVE)
                val request = StudioProjectOpen(target, "Notes", StudioTarget.Global)
                val opened = ready.coordinator.projects.open(request, UUID.randomUUID(), StudioTargetLifetime(target))
                val accepted = assertIs<Submission.Admitted<StudioDocument>>(opened).result
                assertEquals(before.header.revision + 1, accepted.header.revision)

                val readsAfterPublication = reads
                assertEquals(accepted, ready.document)
                assertEquals(readsAfterPublication, reads)

                application.close()
                assertNull(ready.document)
            } finally {
                application.close()
            }
        }

    @Test
    fun `entitlement observations preserve grace and user settings across restart`() =
        runBlocking {
            val legacyBytes = legacySettings()
            val application = createApplication()
            val accepted =
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(application.start())
                    val before = assertNotNull(ready.document)
                    val licensedAt = 1_000_000L
                    val graceExpiresAt = licensedAt + 48 * 60 * 60 * 1_000L
                    assertNull(before.runtime.licenseRecheckDelayMs(licensedAt))
                    val licensed = ready.recordEntitlement(true, licensedAt)
                    assertEquals(before.header.revision + 1, licensed.header.revision)
                    assertEquals(RawValue.LongValue(licensedAt), licensed.runtime.legacy.value("lastKnownLicensedMs"))
                    assertEquals(RawValue.Text("LICENSED"), licensed.runtime.legacy.value("lastConfirmedEntitlement"))
                    assertEquals(1L, licensed.runtime.licenseRecheckDelayMs(graceExpiresAt - 1))
                    assertNull(licensed.runtime.licenseRecheckDelayMs(graceExpiresAt))
                    assertNull(licensed.runtime.licenseRecheckDelayMs(licensedAt - 1))
                    assertEquals(licensed, ready.recordEntitlement(true, licensedAt - 1))
                    assertEquals(licensed, ready.recordEntitlement(false, graceExpiresAt - 1))

                    val unlicensed = ready.recordEntitlement(false, graceExpiresAt)
                    assertEquals(licensed.header.revision + 1, unlicensed.header.revision)
                    assertEquals(
                        RawValue.Text("UNLICENSED"),
                        unlicensed.runtime.legacy.value("lastConfirmedEntitlement"),
                    )
                    assertNull(unlicensed.runtime.licenseRecheckDelayMs(graceExpiresAt - 1))
                    assertEquals(unlicensed, ready.recordEntitlement(null, graceExpiresAt + 1))

                    val afterClockRollback = ready.recordEntitlement(false, licensedAt - 1)
                    assertEquals(unlicensed.header.revision + 1, afterClockRollback.header.revision)
                    assertEquals(RawValue.LongValue(0), afterClockRollback.runtime.legacy.value("lastKnownLicensedMs"))
                    assertEquals(afterClockRollback, ready.document)
                    assertOnlyEntitlementChanged(before, afterClockRollback)
                    afterClockRollback
                } finally {
                    application.close()
                }

            val reopened = createApplication()
            try {
                val ready = assertIs<StudioApplicationState.Ready>(reopened.start())
                assertEquals(accepted, ready.document)
                val preserved = withContext(ioDispatcher) { Files.readAllBytes(options.resolve("ayuIslands.xml")) }
                assertContentEquals(legacyBytes, preserved)
            } finally {
                reopened.close()
            }
        }

    @Test
    fun `a pending Apply keeps exclusive ownership of the appearance journal`() =
        runBlocking {
            legacySettings()
            val store = open()
            val application = createApplication { store }
            try {
                val ready = assertIs<StudioApplicationState.Ready>(application.start())
                val before = assertNotNull(ready.document)
                val header = before.header.copy(revision = before.header.revision + 1, transactionId = "apply")
                val plan = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
                val candidate = before.copy(header = header)
                val prepared = assertIs<PrepareResult.Prepared>(store.prepare(before.header.revision, candidate, plan))
                val pending = ready.entitlement.record(true, 1_000_000)
                assertEquals(Submission.Recovery(prepared.token.transactionId), pending)
                assertEquals(prepared.journal, assertIs<StoreLoad.Recovering>(store.load()).journal)
                assertEquals(before, ready.document)
            } finally {
                application.close()
            }
        }

    @Test
    fun `startup settles an accepted entitlement observation after interrupted journal cleanup`() =
        runBlocking {
            legacySettings()
            val files = openStudioFiles(studio)
            var interruptCleanup = false
            val interrupted =
                object : StudioFiles by files {
                    override fun remove(name: String) {
                        if (name == "pending.xml" && interruptCleanup) {
                            throw IOException("Entitlement cleanup interrupted")
                        }
                        files.remove(name)
                    }
                }
            val application = createApplication { StudioAppearanceStore(interrupted) }
            val accepted =
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(application.start())
                    val before = assertNotNull(ready.document)
                    interruptCleanup = true
                    val pending = assertIs<Submission.Recovery>(ready.entitlement.record(true, 1_000_000))
                    val committed = assertNotNull(ready.document)
                    assertEquals(pending.transactionId, committed.header.transactionId)
                    assertEquals(before.header.revision + 1, committed.header.revision)
                    assertOnlyEntitlementChanged(before, committed)
                    committed
                } finally {
                    application.close()
                }

            val reopened = createApplication()
            try {
                val ready = assertIs<StudioApplicationState.Ready>(reopened.start())
                assertEquals(accepted, ready.document)
                assertEquals(accepted, ready.recordEntitlement(null, 1_000_001))
                assertFalse(Files.exists(studio.resolve("pending.xml")))
            } finally {
                reopened.close()
            }
        }

    @Test
    fun `retry acquires a new handle after a competing lock is released`() =
        runBlocking {
            legacySettings()
            val application = createApplication()
            try {
                open().use {
                    val waiting = assertIs<StudioApplicationState.Unavailable>(application.start())
                    val blocked = assertIs<StudioBootstrapResult.ReadOnly>(waiting.reason)
                    assertEquals(StoreIssue.LOCKED, blocked.state.issue)
                    assertEquals(waiting, application.start())
                    assertFalse(Files.exists(studio.resolve("source-backup")))
                }

                val ready = assertIs<StudioApplicationState.Ready>(application.retry())
                val document = assertNotNull(ready.document)
                val accent = document.currents.global.appearance.accent
                assertEquals(RawValue.Text("#FFCD66"), accent.value("mirageAccent"))
            } finally {
                application.close()
            }
        }

    @Test
    fun `discarded commit acknowledgment gates readiness until retry confirms the stored generation`() =
        runBlocking {
            legacySettings()
            val files = openStudioFiles(studio)
            var blockReadback = false
            val intercepted =
                object : StudioFiles by files {
                    override fun replace(
                        source: String,
                        destination: String,
                    ) {
                        files.replace(source, destination)
                        if (destination == "state.xml") blockReadback = true
                    }

                    override fun read(name: String): ByteArray? {
                        if (name == "state.xml" && blockReadback) throw IOException("Acceptance readback unavailable")
                        return files.read(name)
                    }
                }
            val application = createApplication { StudioAppearanceStore(intercepted) }
            try {
                val unavailable = assertIs<StudioApplicationState.Unavailable>(application.start())
                val pending = assertIs<StudioBootstrapResult.Recovering>(unavailable.reason).state.journal
                assertEquals(unavailable, application.start())
                writeLegacy("ayuIslands.xml", "later legacy edit")

                blockReadback = false
                val ready = assertIs<StudioApplicationState.Ready>(application.retry())
                assertEquals(pending.candidate, ready.document)
            } finally {
                application.close()
            }
        }

    @Test
    fun `imports exact legacy choices and reopens from the accepted Studio document`() {
        val original = legacySettings()
        val mappings =
            writeLegacy(
                "ayuIslandsAccentMappings.xml",
                """
                <application><component name="AyuIslandsAccentMappings">
                    <option name="projectAccents"><map>
                        <entry key="/work/z" value="#5CCFE6" />
                        <entry key="/work/a" value="#F07178" />
                    </map></option>
                </component></application>
                """.trimIndent(),
            )
        val accepted =
            open().use { store ->
                val ready = assertIs<StudioBootstrapResult.Ready>(bootstrap(store).load("first"))
                val document = ready.document
                val appearance = document.currents.global.appearance
                assertEquals(RawValue.Text("WAVEFORM"), appearance.glow.value("glowShape"))
                assertEquals(RawValue.Text("#FFCD66"), appearance.accent.value("mirageAccent"))
                assertEquals(RawValue.BooleanValue(true), appearance.accent.value("accentRotationEnabled"))
                val rotation = requireNotNull(document.runtime.rotation)
                assertEquals(1234L, rotation.lastSuccessfulStepEpochMillis)
                assertEquals(21_601_234L, rotation.schedule?.deadlineEpochMillis)
                val projectAccents = assertIs<RawValue.OrderedMap>(document.shared.mappings.value("projectAccents"))
                assertEquals(listOf("/work/z", "/work/a"), projectAccents.entries.map { it.key })
                assertEquals(
                    listOf(RawValue.Text("#5CCFE6"), RawValue.Text("#F07178")),
                    projectAccents.entries.map { it.value },
                )
                assertTrue(document.currents.projects.isEmpty())
                val custom = document.catalog.filterIsInstance<ProfileDefinition.User>().single()
                assertEquals(appearance, custom.appearance)
                assertEquals(StoreLoad.Ready(document), store.load())
                assertContentEquals(original, Files.readAllBytes(options.resolve("ayuIslands.xml")))
                assertContentEquals(mappings, Files.readAllBytes(options.resolve("ayuIslandsAccentMappings.xml")))
                assertContentEquals(original, Files.readAllBytes(studio.resolve("source-backup/first/settings.xml")))
                assertContentEquals(mappings, Files.readAllBytes(studio.resolve("source-backup/first/mappings.xml")))
                document
            }

        writeLegacy("ayuIslands.xml", "later legacy edit")
        open().use { store ->
            assertEquals(StudioBootstrapResult.Ready(accepted), bootstrap(store).load("second"))
            assertFalse(Files.exists(studio.resolve("source-backup/second")))
        }
    }

    @Test
    fun `restart keeps rejected migration read only until explicit retry`() =
        runBlocking {
            val original = legacySettings()
            val first = createApplication(::openRejectingInitialWrite)
            val captured =
                try {
                    val unavailable = assertIs<StudioApplicationState.Unavailable>(first.start())
                    val recovery = assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(unavailable.reason)
                    assertNull(first.confirmedDocument())
                    recovery.document
                } finally {
                    first.close()
                }

            val reopened = createApplication()
            try {
                val unavailable = assertIs<StudioApplicationState.Unavailable>(reopened.start())
                val recovery = assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(unavailable.reason)
                assertEquals(captured, recovery.document)
                assertNull(reopened.confirmedDocument())
                assertNull(reopened.readyAuthority())
                assertEquals(
                    Submission.Blocked(AcceptanceBlock.READ_ONLY),
                    reopened.submitWhenReady<Unit> { error("Migration recovery must gate producers") },
                )
                assertFalse(Files.exists(studio.resolve("state.xml")))

                val ready = assertIs<StudioApplicationState.Ready>(reopened.retry())
                val accepted = assertNotNull(ready.document)
                val expectedHeader = captured.header.copy(transactionId = accepted.header.transactionId)
                assertEquals(captured.copy(header = expectedHeader), accepted)
                assertEquals(accepted, reopened.confirmedDocument())
                val preserved = withContext(ioDispatcher) { Files.readAllBytes(options.resolve("ayuIslands.xml")) }
                assertContentEquals(original, preserved)
            } finally {
                reopened.close()
            }
        }

    @Test
    fun `retry of a rolled back first write reuses the archive for identical inputs`() {
        legacySettings()
        val failed =
            openRejectingInitialWrite().use { store ->
                val recovery = assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(bootstrap(store).load("first"))
                assertEquals(StoreIssue.IO, recovery.issue)
                assertEquals(recovery.document, assertIs<StoreLoad.Recovering>(store.load()).journal.candidate)
                recovery.document
            }

        open().use { store ->
            val result = bootstrap(store).load("retry", retryMigration = true)
            val retried = assertIs<StudioBootstrapResult.Ready>(result).document
            assertEquals(failed.copy(header = failed.header.copy(transactionId = "retry")), retried)
            assertFalse(Files.exists(studio.resolve("source-backup/retry")))
        }
    }

    @Test
    fun `retry archives changed legacy preferences without replacing the first capture`() {
        val original = legacySettings()
        openRejectingInitialWrite().use { store ->
            assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(bootstrap(store).load("first"))
        }

        val edited = writeLegacy("ayuIslands.xml", original.decodeToString().replace("#FFCD66", "#5CCFE6"))
        open().use { store ->
            val reopened = assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(bootstrap(store).load("reopen"))
            val capturedAppearance = reopened.document.currents.global.appearance
            assertEquals(RawValue.Text("#FFCD66"), capturedAppearance.accent.value("mirageAccent"))
            val result = bootstrap(store).load("retry", retryMigration = true)
            val retried = assertIs<StudioBootstrapResult.Ready>(result).document
            val importedAppearance = retried.currents.global.appearance
            assertEquals(RawValue.Text("#5CCFE6"), importedAppearance.accent.value("mirageAccent"))
            assertEquals("retry", retried.header.migration.id)
            assertEquals(1, retried.catalog.filterIsInstance<ProfileDefinition.User>().size)
        }
        assertContentEquals(original, Files.readAllBytes(studio.resolve("source-backup/first/settings.xml")))
        assertContentEquals(edited, Files.readAllBytes(studio.resolve("source-backup/retry/settings.xml")))
        assertContentEquals(edited, Files.readAllBytes(options.resolve("ayuIslands.xml")))
    }

    @Test
    fun `failed retry keeps the captured preferences after another restart`() =
        runBlocking {
            val original = legacySettings()
            val capture =
                openRejectingInitialWrite().use { store ->
                    assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(bootstrap(store).load("first")).document
                }
            val edited = writeLegacy("ayuIslands.xml", original.decodeToString().replace("#FFCD66", "#5CCFE6"))
            val files = openStudioFiles(studio)
            val interrupted =
                object : StudioFiles by files {
                    override fun publishNew(
                        source: String,
                        destination: String,
                    ) {
                        if (destination.endsWith("/manifest.xml")) throw IOException("Retry archive was not published")
                        files.publishNew(source, destination)
                    }
                }
            val retrying = createApplication { StudioAppearanceStore(interrupted) }
            try {
                assertIs<StudioApplicationState.Unavailable>(retrying.start())
                assertIs<StudioApplicationState.Unavailable>(retrying.retry())
            } finally {
                retrying.close()
            }

            val reopened = createApplication()
            try {
                val unavailable = assertIs<StudioApplicationState.Unavailable>(reopened.start())
                val recovery = assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(unavailable.reason)
                assertEquals(capture, recovery.document)
                assertNull(reopened.confirmedDocument())

                val ready = assertIs<StudioApplicationState.Ready>(reopened.retry())
                val document = assertNotNull(ready.document)
                val appearance = document.currents.global.appearance
                assertEquals(RawValue.Text("#5CCFE6"), appearance.accent.value("mirageAccent"))
                val preserved = withContext(ioDispatcher) { Files.readAllBytes(options.resolve("ayuIslands.xml")) }
                assertContentEquals(edited, preserved)
            } finally {
                reopened.close()
            }
        }

    @Test
    fun `uncertain write waits for verified readback and reopens without recapturing legacy data`() {
        legacySettings()
        val files = openStudioFiles(studio)
        val interrupted =
            object : StudioFiles by files {
                private var blockReadback = false

                override fun replace(
                    source: String,
                    destination: String,
                ) {
                    files.replace(source, destination)
                    if (destination == "state.xml") blockReadback = true
                }

                override fun read(name: String): ByteArray? {
                    if (name == "state.xml" && blockReadback) throw IOException("Acceptance readback unavailable")
                    return files.read(name)
                }
            }

        val pending =
            StudioAppearanceStore(interrupted).use { store ->
                assertIs<StudioBootstrapResult.Recovering>(bootstrap(store).load("first")).state.journal
            }
        writeLegacy("ayuIslands.xml", "later legacy edit")
        open().use { store ->
            val reopened = assertIs<StudioBootstrapResult.Ready>(bootstrap(store).load("reopen")).document
            assertEquals(pending.candidate, reopened)
            assertEquals(StoreLoad.Ready(reopened), store.load())
            assertFalse(Files.exists(studio.resolve("source-backup/reopen")))
        }
    }

    @Test
    fun `lost preparation acknowledgement retains recovery without publishing migration`() {
        legacySettings()
        val files = openStudioFiles(studio)
        val interrupted =
            object : StudioFiles by files {
                override fun replace(
                    source: String,
                    destination: String,
                ) {
                    files.replace(source, destination)
                    if (destination == "pending.xml") throw IOException("Preparation acknowledgement lost")
                }
            }
        StudioAppearanceStore(interrupted).use { store ->
            val recovery = assertIs<StudioBootstrapResult.LegacyReadOnlyRecovery>(bootstrap(store).load("first"))
            assertEquals("first", recovery.document.header.migration.id)
            assertEquals(StoreIssue.IO, recovery.issue)
            assertEquals(recovery.document, assertIs<StoreLoad.Recovering>(store.load()).journal.candidate)
            assertFalse(Files.exists(studio.resolve("state.xml")))
        }
    }

    @Test
    fun `reopening leaves an existing appearance transaction with its recovery coordinator`() {
        legacySettings()
        val journal =
            open().use { store ->
                val accepted = assertIs<StudioBootstrapResult.Ready>(bootstrap(store).load("first")).document
                val candidate = accepted.copy(header = accepted.header.copy(revision = 1, transactionId = "apply"))
                val plan = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
                assertIs<PrepareResult.Prepared>(store.prepare(0, candidate, plan)).journal
            }
        open().use { store ->
            val recovering = assertIs<StudioBootstrapResult.Recovering>(bootstrap(store).load("reopen"))
            assertEquals(journal, recovering.state.journal)
            assertEquals(recovering.state, store.load())
        }
    }

    @Test
    fun `lock contention cannot trigger legacy capture`() {
        legacySettings()
        open().use {
            open().use { contender ->
                val issue = assertIs<StudioBootstrapResult.ReadOnly>(bootstrap(contender).load("first")).state.issue
                assertEquals(StoreIssue.LOCKED, issue)
            }
        }
        assertFalse(Files.exists(studio.resolve("source-backup")))
    }

    @Test
    fun `malformed legacy bytes stay archived without creating accepted settings`() {
        val original = writeLegacy("ayuIslands.xml", "<application>")
        open().use { store ->
            val rejected = assertIs<StudioBootstrapResult.ReadOnly>(bootstrap(store).load("first"))
            assertEquals(StoreIssue.INVALID_DATA, rejected.state.issue)
            assertEquals(StoreLoad.Empty, store.load())
        }
        assertContentEquals(original, Files.readAllBytes(studio.resolve("source-backup/first/settings.xml")))
    }

    @Test
    fun `a source read error cannot create defaults for a missing file`() {
        Files.createDirectories(options.resolve("ayuIslands.xml"))
        open().use { store ->
            val rejected = assertIs<StudioBootstrapResult.ReadOnly>(bootstrap(store).load("first"))
            assertEquals(StoreIssue.IO, rejected.state.issue)
            assertEquals(StoreLoad.Empty, store.load())
        }
        assertFalse(Files.exists(studio.resolve("source-backup")))
    }

    @Test
    fun `archive publication failure stops before the first Studio write`() {
        val original = legacySettings()
        val files = openStudioFiles(studio)
        val interrupted =
            object : StudioFiles by files {
                override fun publishNew(
                    source: String,
                    destination: String,
                ) {
                    if (destination.endsWith("/manifest.xml")) throw IOException("Archive manifest was not published")
                    files.publishNew(source, destination)
                }
            }
        StudioAppearanceStore(interrupted).use { store ->
            val rejected = assertIs<StudioBootstrapResult.ReadOnly>(bootstrap(store).load("first"))
            assertEquals(StoreIssue.IO, rejected.state.issue)
            assertEquals(StoreLoad.Empty, store.load())
        }
        assertFalse(Files.exists(studio.resolve("pending.xml")))
        assertContentEquals(original, Files.readAllBytes(options.resolve("ayuIslands.xml")))
    }

    @Test
    fun `colliding project paths keep the archived mapping without choosing an accent`() {
        val original =
            writeLegacy(
                "ayuIslandsAccentMappings.xml",
                $$"""
                <application><component name="AyuIslandsAccentMappings">
                    <option name="projectAccents"><map>
                        <entry key="$USER_HOME$/project" value="#5CCFE6" />
                        <entry key="/home/ayu/project" value="#F07178" />
                    </map></option>
                </component></application>
                """.trimIndent(),
            )
        open().use { store ->
            val blocked = assertIs<StudioBootstrapResult.ReadOnly>(bootstrap(store).load("first"))
            assertEquals(StoreIssue.CONFLICT, blocked.state.issue)
            assertEquals(StoreLoad.Empty, store.load())
        }
        assertContentEquals(original, Files.readAllBytes(studio.resolve("source-backup/first/mappings.xml")))
    }

    @Test
    fun `failed journal cleanup keeps accepted migration recoverable across restart`() {
        legacySettings()
        val files = openStudioFiles(studio)
        val interrupted =
            object : StudioFiles by files {
                override fun remove(name: String) {
                    if (name == "pending.xml") throw IOException("Accepted journal could not be removed")
                    files.remove(name)
                }
            }
        val committed =
            StudioAppearanceStore(interrupted).use { store ->
                val pending = assertIs<StudioBootstrapResult.Recovering>(bootstrap(store).load("first")).state
                assertEquals(pending, store.load())
                assertEquals(pending.journal.candidate, pending.document)
                pending.journal.candidate
            }
        writeLegacy("ayuIslands.xml", "later legacy edit")
        open().use { store ->
            assertEquals(StudioBootstrapResult.Ready(committed), bootstrap(store).load("reopen"))
            assertEquals(StoreLoad.Ready(committed), store.load())
            assertFalse(Files.exists(studio.resolve("source-backup/reopen")))
        }
    }

    private fun open(): StudioAppearanceStore = StudioAppearanceStore(openStudioFiles(studio))

    private fun openRejectingInitialWrite(): StudioAppearanceStore {
        val files = openStudioFiles(studio)
        val interrupted =
            object : StudioFiles by files {
                override fun replace(
                    source: String,
                    destination: String,
                ) {
                    if (destination == "state.xml") throw IOException("Initial durable write rejected")
                    files.replace(source, destination)
                }
            }
        return StudioAppearanceStore(interrupted)
    }

    private fun createApplication(openStore: () -> StudioAppearanceStore = ::open): StudioApplication =
        StudioApplication(
            openStore = openStore,
            optionsDirectory = options,
            userHome = "/home/ayu",
            ioDispatcher = ioDispatcher,
            observations = StudioObservations(applyInputs = { _, _ -> error("Bootstrap must not plan an Apply") }),
            applyLeases =
                StudioApplyLeases(
                    acquire = { error("Bootstrap must not acquire a native lease") },
                    recover = { _, _ -> error("Initial migration has no native receipts") },
                ),
            transactionId = { UUID.randomUUID().toString() },
        )

    private fun bootstrap(store: StudioAppearanceStore): StudioBootstrap = StudioBootstrap(store, options, "/home/ayu")

    private fun legacySettings(): ByteArray =
        writeLegacy(
            "ayuIslands.xml",
            """
            <application><component name="AyuIslandsSettings">
                <option name="mirageAccent" value="#FFCD66" />
                <option name="glowShape" value="WAVEFORM" />
                <option name="accentRotationEnabled" value="true" />
                <option name="accentRotationIntervalHours" value="6" />
                <option name="accentRotationLastSwitchMs" value="1234" />
            </component></application>
            """.trimIndent(),
        )

    private fun writeLegacy(
        name: String,
        xml: String,
    ): ByteArray {
        Files.createDirectories(options)
        val bytes = xml.encodeToByteArray()
        Files.write(options.resolve(name), bytes)
        return bytes
    }

    private fun StudioFields.value(name: String): RawValue = records.single { it.key.name == name }.value

    private suspend fun StudioApplicationState.Ready.recordEntitlement(
        rawLicense: Boolean?,
        observedAtMs: Long,
    ): StudioDocument {
        val observation = entitlement.record(rawLicense, observedAtMs)
        return assertIs<Submission.Admitted<StudioDocument>>(observation).result
    }

    private fun assertOnlyEntitlementChanged(
        before: StudioDocument,
        after: StudioDocument,
    ) {
        val originalLegacy = before.runtime.legacy
        val originalRecords = originalLegacy.records.associateBy { it.key }
        val replaced = setOf("lastKnownLicensedMs", "lastConfirmedEntitlement")
        val legacy = after.runtime.legacy
        val restored =
            legacy.records.map { field ->
                if (field.key.name in replaced) {
                    val original = originalRecords.getValue(field.key)
                    assertEquals(original.origin, field.origin)
                    original
                } else {
                    field
                }
            }
        val runtime = after.runtime.copy(legacy = legacy.copy(records = StudioList(restored)))
        val header = after.header.copy(revision = before.header.revision, transactionId = before.header.transactionId)
        assertEquals(before, after.copy(header = header, runtime = runtime))
    }
}
