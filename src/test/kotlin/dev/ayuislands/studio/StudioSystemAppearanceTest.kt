package dev.ayuislands.studio

import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.AyuTheme
import dev.ayuislands.accent.AyuVariant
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
import dev.ayuislands.studio.model.StudioThemeChoice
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
import dev.ayuislands.studio.session.StudioSchemeHost
import dev.ayuislands.studio.session.StudioThemeHost
import dev.ayuislands.studio.session.StudioThemeState
import dev.ayuislands.studio.session.withSystemAppearance
import dev.ayuislands.theme.AyuEditorSchemeBinder
import io.mockk.every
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

    @Test
    fun `an onboarding choice rolls back to the theme present when the lease is captured`() =
        runBlocking {
            val host = StudioTestThemeHost()
            val lightScheme = host.scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.LIGHT))
            val originalScheme = host.scheme(AyuEditorSchemeBinder.targetSchemeName(AyuVariant.DARK))
            val follow = plan(host.light.name)
            val choice = StudioThemeChoice(source = null, selected = host.light.name)
            val explicit = follow.copy(route = follow.route.copy(themeChoice = choice))
            host.switchTo(host.dark)
            host.selectScheme(originalScheme)

            store().use { store ->
                val work = prepare(store, explicit)
                val journal = StudioOwnerJournal(store, dispatcher)
                val lease = leases(host).acquire(explicit)
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                assertSame(host.light, host.observe().theme)
                assertSame(lightScheme, host.active())

                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertSame(host.dark, host.observe().theme)
                assertSame(originalScheme, host.active())
            }
        }

    private fun acceptFollow(appearance: Appearance) =
        runBlocking {
            val host = StudioTestThemeHost()
            val originalScheme = host.observe().scheme
            val requested = if (appearance == Appearance.LIGHT) host.light else host.dark
            val plan = plan(host.light.name, host.dark.name, listOf(EffectOwner.SYSTEM, EffectOwner.ACCENT))
            store().use { store ->
                val work = prepare(store, plan)
                val journal = StudioOwnerJournal(store, dispatcher)
                val lease = leases(host, appearance = appearance).acquire(plan)

                assertSame(host.mirage, host.observe().theme)
                host.beforeSwitch = {
                    val stored = assertIs<StoreLoad.Recovering>(store.load())
                    val theme = stored.journal.receipts.single()
                    assertEquals(RestoreStatus.PENDING, theme.status)
                }
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                assertSame(requested, host.observe().theme)
                assertSame(originalScheme, host.observe().scheme)
                assertEquals(RestoreStatus.OWNED, work.themeStatus())

                assertIs<CommitResult.Committed>(store.commit(work.journal.token, plan.document.runtime))
                assertEquals(OwnerAcceptance.Completed, journal.accept(work))
                assertSame(requested, host.observe().theme)
                assertTrue(lease.qualifies())
            }
        }

    @Test
    fun `abort restores the prior theme and preserves a newer editor scheme`() =
        runBlocking {
            val host = StudioTestThemeHost()
            withApply(host) { work, journal, lease ->
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                assertSame(host.light, host.observe().theme)

                val personalScheme = mockk<EditorColorsScheme>()
                host.selectScheme(personalScheme)
                host.acceptsSwitch = false
                assertEquals(OwnerRollback.Pending, journal.rollback(work))
                host.acceptsSwitch = true
                host.afterSwitch = { error("Platform refresh failed after restoring theme") }
                assertIs<OwnerRollback.OwnerFailed>(journal.rollback(work))
                host.afterSwitch = {}
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(RestoreStatus.RESTORED, work.themeStatus())
                assertSame(host.mirage, host.observe().theme)
                assertSame(personalScheme, host.observe().scheme)
            }
        }

    @Test
    fun `a manual theme change takes precedence before settlement`() =
        runBlocking {
            val host = StudioTestThemeHost()
            withApply(host) { work, journal, lease ->
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))

                host.switchTo(host.dark)
                assertFalse(lease.qualifies())
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(RestoreStatus.FOREIGN, work.themeStatus())
                assertSame(host.dark, host.observe().theme)
            }
        }

    @Test
    fun `a switch declined by the platform leaves the previous theme recoverable`() =
        expectFailedSwitch(StudioTestThemeHost().apply { acceptsSwitch = false })

    @Test
    fun `an editor scheme replaced during the switch is preserved during rollback`() =
        expectFailedSwitch(StudioTestThemeHost().apply { beforeSwitch = { selectScheme(mockk()) } })

    private fun expectFailedSwitch(host: StudioTestThemeHost) =
        runBlocking {
            withApply(host) { work, journal, lease ->
                assertIs<OwnerApply.OwnerFailed>(journal.apply(work, lease::qualifies, lease::capture))
                val scheme = host.observe().scheme
                host.beforeSwitch = {}
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(OwnerRollback.Settled, journal.rollback(work))
                assertEquals(RestoreStatus.RESTORED, work.themeStatus())
                assertSame(host.mirage, host.observe().theme)
                assertSame(scheme, host.observe().scheme)
            }
        }

    @Test
    fun `follow leaves an ineligible theme selection alone`() =
        runBlocking {
            val host = StudioTestThemeHost()
            val missing = plan("Unavailable theme")
            val available = plan(host.light.name)
            val activeFollow = available.copy(route = available.route.copy(syncAppearance = false))

            assertNull(leases(host).acquire(missing).capture(EffectOwner.SYSTEM))
            assertNull(leases(host).acquire(activeFollow).capture(EffectOwner.SYSTEM))
            assertNull(leases(host, appearance = null).acquire(available).capture(EffectOwner.SYSTEM))
            assertNull(leases(host, appearance = Appearance.DARK).acquire(available).capture(EffectOwner.SYSTEM))
            assertSame(host.mirage, host.observe().theme)
            host.switchTo(host.light)
            assertNull(leases(host).acquire(available).capture(EffectOwner.SYSTEM))
            host.switchTo(host.external)
            assertNull(leases(host).acquire(available).capture(EffectOwner.SYSTEM))
            assertSame(host.external, host.observe().theme)
            host.clearTheme()
            assertNull(leases(host).acquire(available).capture(EffectOwner.SYSTEM))
        }

    @Test
    fun `restart restores a journaled theme selected by an interrupted apply`() = recoverTheme { light }

    @Test
    fun `restart preserves a later native selection`() = recoverTheme(RestoreStatus.FOREIGN) { dark }

    @Test
    fun `restart acknowledges a theme already restored before exiting`() = recoverTheme { mirage }

    @Test
    fun `restart restores both selections after an interrupted explicit theme change`() =
        runBlocking {
            val host = StudioTestThemeHost()
            val original = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.MIRAGE)
            val selected = AyuEditorSchemeBinder.targetSchemeName(AyuVariant.LIGHT)
            host.selectScheme(host.scheme(original))
            val nextScheme = host.scheme(selected)
            val follow = plan(host.light.name)
            val explicit =
                follow.copy(
                    route = follow.route.copy(themeChoice = StudioThemeChoice(host.mirage.name, host.light.name)),
                )
            store().use { store ->
                val work = prepare(store, explicit)
                val journal = StudioOwnerJournal(store, dispatcher)
                val lease = leases(host, appearance = Appearance.DARK).acquire(explicit)
                host.beforeSchemeSelection = {
                    val receipts = assertIs<StoreLoad.Recovering>(store.load()).journal.receipts
                    assertEquals(listOf(RestoreStatus.OWNED, RestoreStatus.PENDING), receipts.map { it.status })
                    assertSame(host.light, host.observe().theme)
                }
                assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
                assertSame(nextScheme, host.active())
            }

            val restarted = StudioTestThemeHost()
            restarted.switchTo(restarted.light)
            restarted.selectScheme(restarted.scheme(selected))
            val restored = restarted.scheme(original)
            store().use { store ->
                val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
                val recovered =
                    assertNotNull(leases(restarted, pid = 2).recover(pending, CommitResolution.NotCommitted))
                val work = StudioOwnerWork(pending, recovered::recover)
                assertEquals(OwnerRollback.Settled, StudioOwnerJournal(store, dispatcher).rollback(work))
                assertTrue(work.journal.receipts.all { it.status == RestoreStatus.RESTORED })
                assertSame(restarted.mirage, restarted.observe().theme)
                assertSame(restored, restarted.active())
            }
        }

    private fun recoverTheme(
        expected: RestoreStatus = RestoreStatus.RESTORED,
        selection: StudioTestThemeHost.() -> AyuTheme,
    ) = runBlocking {
        val host = StudioTestThemeHost()
        withApply(host) { work, journal, lease ->
            assertEquals(OwnerApply.Completed, journal.apply(work, lease::qualifies, lease::capture))
            assertSame(host.light, host.observe().theme)
        }

        val restarted = StudioTestThemeHost()
        val selected = restarted.selection()
        val expectedTheme = if (expected == RestoreStatus.FOREIGN) selected else restarted.mirage
        restarted.switchTo(selected)
        store().use { store ->
            val pending = assertIs<StoreLoad.Recovering>(store.load()).journal
            val sameProcess = assertNotNull(leases(restarted).recover(pending, CommitResolution.NotCommitted))
            assertNull(sameProcess.recover(EffectOwner.SYSTEM, pending.receipts))
            val recovered =
                assertNotNull(leases(restarted, pid = 2).recover(pending, CommitResolution.NotCommitted))
            val work = StudioOwnerWork(pending, recovered::recover)
            val journal = StudioOwnerJournal(store, dispatcher)
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(OwnerRollback.Settled, journal.rollback(work))
            assertEquals(expected, work.themeStatus())
            assertSame(expectedTheme, restarted.observe().theme)
        }
    }

    private suspend fun withApply(
        host: StudioTestThemeHost,
        action: suspend (StudioOwnerWork, StudioOwnerJournal, StudioApplyLease) -> Unit,
    ) {
        val plan = plan(host.light.name)
        store().use { store ->
            action(prepare(store, plan), StudioOwnerJournal(store, dispatcher), leases(host).acquire(plan))
        }
    }

    private fun leases(
        host: StudioTestThemeHost,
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
        ).withSystemAppearance({ dispatcher }, { appearance }, host, host) { Result.success(StudioProcess(pid, null)) }

    private fun plan(
        themeName: String,
        darkName: String? = null,
        owners: List<EffectOwner> = listOf(EffectOwner.SYSTEM),
    ): AcceptancePlan.Commit {
        val initial = catalogTestDocument()
        val system = initial.shared.system
        val values =
            mapOf(
                "followSystemAppearance" to RawValue.BooleanValue(true),
                "lastLightAppearanceTheme" to RawValue.Text(themeName),
                "lastDarkAppearanceTheme" to (darkName?.let { RawValue.Text(it) } ?: RawValue.Null),
            )
        val fields = system.records.map { record -> values[record.key.name]?.let { record.copy(value = it) } ?: record }
        val systemAfter = system.copy(records = StudioList(fields))
        val proposed =
            initial.copy(
                header = initial.header.copy(revision = 1, transactionId = "system-apply"),
                shared = initial.shared.copy(system = systemAfter),
            )
        return AcceptancePlan.Commit(
            target = StudioTarget.Global,
            document = proposed,
            route = StudioEffectRoute(StudioList(owners), syncAppearance = true),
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

    private fun StudioOwnerWork.themeStatus() = journal.receipts.single().status
}

internal class StudioTestThemeHost :
    StudioThemeHost,
    StudioSchemeHost {
    val mirage: AyuTheme = TestTheme("mirage", "Ayu Mirage (Islands UI)")
    val light: AyuTheme = TestTheme("light", "Ayu Light (Islands UI)")
    val dark: AyuTheme = TestTheme("dark", "Ayu Dark (Islands UI)")
    val external: AyuTheme = TestTheme("external", "External theme")
    private val schemes = mutableMapOf<String, EditorColorsScheme>()
    private var state = StudioThemeState(mirage, MetalLookAndFeel(), scheme("Personal"))
    var beforeSwitch: () -> Unit = {}
    var afterSwitch: () -> Unit = {}
    var acceptsSwitch = true
    var beforeSchemeSelection: () -> Unit = {}

    override fun observe() = state

    private val themes =
        listOf(mirage, light, dark, external) +
            AyuVariant.entries.map { variant ->
                val name = variant.themeNames.single { !it.endsWith("(Islands UI)") }
                TestTheme(name, name)
            }

    override fun installed() = themes

    override fun active(): EditorColorsScheme = state.scheme

    override fun find(name: String): EditorColorsScheme? = schemes[name]

    override fun select(scheme: EditorColorsScheme) {
        beforeSchemeSelection()
        selectScheme(scheme)
    }

    fun scheme(name: String): EditorColorsScheme =
        schemes.getOrPut(name) {
            mockk {
                every { this@mockk.name } returns
                    name
            }
        }

    override fun switchTo(theme: AyuTheme) {
        beforeSwitch()
        if (acceptsSwitch) state = state.copy(theme = theme, lookAndFeel = MetalLookAndFeel())
        afterSwitch()
    }

    fun clearTheme() {
        state = state.copy(theme = null)
    }

    fun selectScheme(scheme: EditorColorsScheme) {
        state = state.copy(scheme = scheme)
    }

    private class TestTheme(
        override val id: String,
        override val name: String,
    ) : AyuTheme
}
