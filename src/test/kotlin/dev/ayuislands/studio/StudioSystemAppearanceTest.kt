package dev.ayuislands.studio

import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.AyuTheme
import dev.ayuislands.accent.SystemAppearanceProvider.Appearance
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.CommitResolution
import dev.ayuislands.studio.persistence.CommitResult
import dev.ayuislands.studio.persistence.JournalResult
import dev.ayuislands.studio.persistence.PrepareResult
import dev.ayuislands.studio.persistence.RecoveryPlan
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StoreLoad
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.session.OwnerAcceptance
import dev.ayuislands.studio.session.OwnerApply
import dev.ayuislands.studio.session.OwnerRollback
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioOwnerJournal
import dev.ayuislands.studio.session.StudioOwnerWork
import dev.ayuislands.studio.session.StudioThemeHost
import dev.ayuislands.studio.session.StudioThemeState
import dev.ayuislands.studio.session.withSystemAppearance
import io.mockk.mockk
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.Executors
import javax.swing.plaf.metal.MetalLookAndFeel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StudioSystemAppearanceTest {
    @TempDir lateinit var directory: Path

    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    @AfterTest
    fun closeDispatcher() = dispatcher.close()

    @Test
    fun `follow applies the remembered light theme with the same editor scheme`() = acceptFollow(Appearance.LIGHT)

    @Test
    fun `follow applies the remembered dark theme with the same editor scheme`() = acceptFollow(Appearance.DARK)

    private fun acceptFollow(appearance: Appearance) =
        runBlocking {
            val host = ThemeHost()
            val originalScheme = host.observe().scheme
            val requested = if (appearance == Appearance.LIGHT) host.light else host.dark
            val plan = plan(host.light.name, host.dark.name)
            store().use { store ->
                val work = prepare(store, plan)
                val journal = StudioOwnerJournal(store, dispatcher)
                val lease = leases(host, appearance = appearance).acquire(plan)

                assertSame(host.mirage, host.observe().theme)
                host.beforeSwitch = {
                    val stored = assertIs<StoreLoad.Recovering>(store.load())
                    assertEquals(
                        RestoreStatus.PENDING,
                        stored.journal.receipts
                            .single()
                            .status,
                    )
                }
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                assertSame(requested, host.observe().theme)
                assertSame(originalScheme, host.observe().scheme)
                assertEquals(
                    RestoreStatus.OWNED,
                    work.journal.receipts
                        .single()
                        .status,
                )

                assertIs<CommitResult.Committed>(store.commit(work.journal.token, plan.document.runtime))
                assertEquals(OwnerAcceptance.Completed, journal.accept(work))
                assertSame(requested, host.observe().theme)
                assertTrue(lease.qualifies())
            }
        }

    @Test
    fun `abort restores the prior theme and preserves a newer editor scheme`() =
        runBlocking {
            val host = ThemeHost()
            val plan = plan(host.light.name)
            store().use { store ->
                val work = prepare(store, plan)
                val journal = StudioOwnerJournal(store, dispatcher)
                val lease = leases(host).acquire(plan)
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                assertSame(host.light, host.observe().theme)

                val personalScheme = mockk<EditorColorsScheme>()
                host.selectScheme(personalScheme)
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(
                    RestoreStatus.RESTORED,
                    work.journal.receipts
                        .single()
                        .status,
                )
                assertSame(host.mirage, host.observe().theme)
                assertSame(personalScheme, host.observe().scheme)
            }
        }

    @Test
    fun `a manual theme change takes precedence before settlement`() =
        runBlocking {
            val host = ThemeHost()
            val plan = plan(host.light.name)
            store().use { store ->
                val work = prepare(store, plan)
                val journal = StudioOwnerJournal(store, dispatcher)
                val lease = leases(host).acquire(plan)
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))

                host.switchTo(host.dark)
                assertFalse(lease.qualifies())
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(
                    RestoreStatus.FOREIGN,
                    work.journal.receipts
                        .single()
                        .status,
                )
                assertSame(host.dark, host.observe().theme)
            }
        }

    @Test
    fun `follow leaves an ineligible theme selection alone`() =
        runBlocking {
            val host = ThemeHost()
            val missing = plan("Unavailable theme")
            val activeFollow = plan(host.light.name).let { it.copy(route = it.route.copy(syncAppearance = false)) }

            assertNull(leases(host).acquire(missing).capture(EffectOwner.SYSTEM))
            assertNull(leases(host).acquire(activeFollow).capture(EffectOwner.SYSTEM))
            assertNull(leases(host, appearance = null).acquire(plan(host.light.name)).capture(EffectOwner.SYSTEM))
            assertNull(
                leases(host, appearance = Appearance.DARK).acquire(plan(host.light.name)).capture(EffectOwner.SYSTEM),
            )
            assertSame(host.mirage, host.observe().theme)
            host.switchTo(host.external)
            assertNull(leases(host).acquire(plan(host.light.name)).capture(EffectOwner.SYSTEM))
            assertSame(host.external, host.observe().theme)
        }

    @Test
    fun `restart restores a journaled theme selected by an interrupted apply`() = recoverTheme(foreign = false)

    @Test
    fun `restart preserves a later native selection`() = recoverTheme(foreign = true)

    private fun recoverTheme(foreign: Boolean) =
        runBlocking {
            val host = ThemeHost()
            val plan = plan(host.light.name)
            store().use { store ->
                val work = prepare(store, plan)
                val lease = leases(host).acquire(plan)
                val journal = StudioOwnerJournal(store, dispatcher)
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                assertSame(host.light, host.observe().theme)
            }

            val restarted = ThemeHost().also { it.switchTo(if (foreign) it.dark else it.light) }
            store().use { store ->
                val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                val recovered =
                    assertNotNull(leases(restarted, pid = 2).recover(pending, CommitResolution.NotCommitted))
                val work = StudioOwnerWork(pending, recovered::recover)
                assertEquals(OwnerRollback.Settled, StudioOwnerJournal(store, dispatcher).rollback(work))
                assertEquals(
                    if (foreign) RestoreStatus.FOREIGN else RestoreStatus.RESTORED,
                    work.journal.receipts
                        .single()
                        .status,
                )
                assertSame(if (foreign) restarted.dark else restarted.mirage, restarted.observe().theme)
            }
        }

    private fun leases(
        host: ThemeHost,
        pid: Long = 1,
        appearance: Appearance? = Appearance.LIGHT,
    ): StudioApplyLeases =
        StudioApplyLeases(
            acquire = {
                object : StudioApplyLease {
                    override suspend fun qualifies() = true

                    override suspend fun capture(owner: EffectOwner) = null

                    override suspend fun settledRuntime(candidate: StudioDocument) = candidate.runtime

                    override suspend fun release(accepted: StudioDocument?) = Unit
                }
            },
            recover = { _, _ -> null },
        ).withSystemAppearance(dispatcher, { appearance }, host) { Result.success(StudioProcess(pid, null)) }

    private fun plan(
        themeName: String,
        darkName: String? = null,
    ): AcceptancePlan.Commit {
        val initial = catalogTestDocument()
        val system = initial.shared.system
        val values =
            mapOf(
                "followSystemAppearance" to RawValue.BooleanValue(true),
                "lastLightAppearanceTheme" to RawValue.Text(themeName),
                "lastDarkAppearanceTheme" to (darkName?.let { RawValue.Text(it) } ?: RawValue.Null),
            )
        val systemAfter =
            system.copy(
                records =
                    StudioList(
                        system.records.map {
                            it.copy(
                                value =
                                    values[it.key.name] ?: it.value,
                            )
                        },
                    ),
            )
        val proposed =
            initial.copy(
                header = initial.header.copy(revision = 1, transactionId = "system-apply"),
                shared = initial.shared.copy(system = systemAfter),
            )
        return AcceptancePlan.Commit(
            target = StudioTarget.Global,
            document = proposed,
            route = StudioEffectRoute(StudioList(listOf(EffectOwner.SYSTEM)), syncAppearance = true),
            limitations = StudioList(emptyList()),
            native = StudioList(emptyList()),
            lease = AcceptanceLease(0, targetGeneration = 1, capabilityRevision = 1),
            rotation = null,
            trigger = AcceptanceTrigger.USER_APPLY,
        )
    }

    private fun store() = StudioAppearanceStore(openStudioFiles(directory))

    private fun prepare(
        store: StudioAppearanceStore,
        plan: AcceptancePlan.Commit,
    ): StudioOwnerWork {
        val initial = catalogTestDocument()
        assertEquals(StoreLoad.Empty, store.load())
        assertEquals(JournalResult.Acknowledged, store.preserveSource(initial.header.migration))
        val bootstrap = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))
        val first = assertIs<PrepareResult.Prepared>(store.prepare(-1, initial, bootstrap)).token
        assertIs<CommitResult.Committed>(store.commit(first, initial.runtime))
        assertEquals(JournalResult.Acknowledged, store.finishAccepted(first))
        val recovery = RecoveryPlan(StudioTarget.Global, plan.route.owners)
        assertIs<PrepareResult.Prepared>(store.prepare(0, plan.document, recovery))
        return StudioOwnerWork(assertIs<StoreLoad.Recovering>(store.load()).journal)
    }

    private class ThemeHost : StudioThemeHost {
        val mirage: AyuTheme = TestTheme("mirage", "Ayu Mirage (Islands UI)")
        val light: AyuTheme = TestTheme("light", "Ayu Light (Islands UI)")
        val dark: AyuTheme = TestTheme("dark", "Ayu Dark (Islands UI)")
        val external: AyuTheme = TestTheme("external", "External theme")
        private var state = StudioThemeState(mirage, MetalLookAndFeel(), mockk())
        var beforeSwitch: () -> Unit = {}

        override fun observe() = state

        override fun installed() = listOf(mirage, light, dark, external)

        override fun switchTo(theme: AyuTheme) {
            beforeSwitch()
            state = state.copy(theme = theme, lookAndFeel = MetalLookAndFeel())
        }

        fun selectScheme(scheme: EditorColorsScheme) {
            state = state.copy(scheme = scheme)
        }

        private class TestTheme(
            override val id: String,
            override val name: String,
        ) : AyuTheme
    }
}
