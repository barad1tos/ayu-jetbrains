package dev.ayuislands.studio

import com.intellij.ide.ui.LafManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ExternalAccentSource
import dev.ayuislands.accent.ProjectLanguageDetector
import dev.ayuislands.accent.ProjectLanguageVerdict
import dev.ayuislands.accent.StepOutcome
import dev.ayuislands.accent.SystemAccentProvider
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.RotationOutput
import dev.ayuislands.rotation.RotationRuntimeCheckpoint
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.fields.observeEntitlement
import dev.ayuislands.studio.migration.MigrationResult
import dev.ayuislands.studio.migration.StudioLegacyMigration
import dev.ayuislands.studio.model.AcceptanceLease
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.LegacyArchive
import dev.ayuislands.studio.model.LegacyFile
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.MigrationSource
import dev.ayuislands.studio.model.StudioBytes
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioEffectRoute
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.LegacyCapture
import dev.ayuislands.studio.persistence.StudioLegacyCapture
import dev.ayuislands.studio.persistence.StudioStateCodec
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.StudioOverrideEdits
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioSharedDraft
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import java.awt.Color
import java.io.File
import java.util.concurrent.Executors
import javax.swing.UIManager
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioPlatformAccentTest {
    private var theme = "Ayu Mirage"
    private var entitlement = LicenseEntitlement.LICENSED
    private var active: Project? = null
    private var publishedBracketScope: Color? = null
    private val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val targets =
        StudioPlatformTargets(
            nativeContext = EmptyCoroutineContext,
            ioDispatcher = io,
            openProjects = { listOfNotNull(active) },
            focusedProject = { active },
        )
    private val accent =
        StudioPlatformAccent(targets, io, publishBracketScope = { publishedBracketScope = it }) { entitlement }

    @BeforeTest
    fun setUp() {
        mockkStatic(LafManager::class)
        every { LafManager.getInstance() } returns mockk()
        mockkObject(AyuLaf)
        every { AyuLaf.currentThemeName(any()) } answers { theme }
    }

    @AfterTest
    fun tearDown() {
        io.close()
        unmockkAll()
    }

    @Test
    fun `focused project must still be open to restore its appearance`() =
        runBlocking {
            val path = File(System.getProperty("java.io.tmpdir"), "studio-focused-project").canonicalPath
            val project = openProject(path)
            var open = listOf(project)
            val projects =
                StudioPlatformTargets(
                    nativeContext = EmptyCoroutineContext,
                    ioDispatcher = io,
                    openProjects = { open },
                    focusedProject = { project },
                )

            assertEquals(StudioTarget.Project(StudioProjectKey(path)), projects.focusedTarget())
            open = emptyList()
            assertNull(projects.focusedTarget())
        }

    @Test
    fun `every Ayu variant uses its own global color without an override`() =
        runBlocking {
            val document = catalogTestDocument()
            for (licensed in listOf(true, false)) {
                val chains = accent.chains(document, project = null, licensed = licensed)
                for (variant in AyuVariant.entries) {
                    val chain = assertNotNull(chains(AccentContext.Ayu(variant)))
                    with(chain) {
                        assertEquals(AccentResolver.Source.GLOBAL, winner.source)
                        assertEquals(variant.defaultAccent, winner.hex)
                        assertEquals(listOf(winner), steps.filter { it.outcome == StepOutcome.WON })
                    }
                }
            }
            theme = "Ayu Dark"
            assertEquals(Color(0xE6B450), accent.observe(plan(document)).palette?.accent)
        }

    @Test
    fun `invalid migrated project colors block native application without replacing the stored choice`() =
        runBlocking {
            val path = File("/work/invalid-accent").canonicalPath
            val focused = openProject(path)
            active = focused
            val target = StudioTarget.Project(StudioProjectKey(path))
            val opened = StudioPlatformTargets.OpenProject(focused, target)
            val observation = targets.observe(target)
            val verdict = ProjectLanguageVerdict.NoWinner(mapOf("Kotlin" to 1L, "Java" to 1L))
            mockkObject(ProjectLanguageDetector)
            every { ProjectLanguageDetector.verdict(focused, warmCache = true) } returns verdict
            every { ProjectLanguageDetector.cachedVerdict(path) } returns verdict

            for (field in listOf("projectAccents", "projectFallbackAccents")) {
                val candidate = migratedProject(target.key, field)
                val before = StudioStateCodec.encode(candidate)
                val chains = accent.chains(candidate, opened, licensed = true)
                assertNull(chains(AccentContext.Ayu(AyuVariant.MIRAGE)), field)
                val rejection =
                    assertFailsWith<IllegalStateException>(field) {
                        accent.observe(plan(candidate, target, observation.generation))
                    }
                assertEquals("Invalid configured Accent color", rejection.message)
                assertContentEquals(before, StudioStateCodec.encode(candidate))
                assertNull(accent.acceptedAccentChain(focused, AccentContext.Ayu(AyuVariant.MIRAGE)))
                assertNull(publishedBracketScope)
            }
        }

    @Test
    fun `project pin wins over system color only while entitled`() =
        runBlocking {
            val path = File(System.getProperty("java.io.tmpdir"), "studio-accent-project").canonicalPath
            val focused = openProject(path)
            active = focused
            val key = StudioProjectKey(path)
            val target = StudioTarget.Project(key)
            val observation = targets.observe(target)
            val document = catalogTestDocument()
            val pin = AccentHex.unsafeOf("#F28779")
            val edits =
                StudioOverrideEdits.edit(
                    document.shared.mappings,
                    StudioList(emptyList()),
                    StudioOverrideEdit.Put(StudioPinKind.PROJECT, path, pin),
                )
            val project = StudioProjectRecord(key, "Accent project", document.currents.global)
            val candidate =
                document.copy(
                    currents = document.currents.copy(projects = StudioList(listOf(project))),
                    shared =
                        document.shared.copy(
                            mappings = StudioSharedDraft.project(document.shared.mappings, edits),
                            systemAccentPolicy = SystemAccentPolicy.FORCE_ON,
                        ),
                )
            mockkObject(SystemAccentProvider)
            every { SystemAccentProvider.resolve() } returns "#73D0FF"

            val projectPlan = plan(candidate, target, observation.generation)
            val observed = accent.observe(projectPlan)
            assertEquals(pin.toColor(), observed.palette?.accent)
            val opened = StudioPlatformTargets.OpenProject(focused, target)
            val context = AccentContext.Ayu(AyuVariant.MIRAGE)
            val pinned = assertNotNull(accent.chains(candidate, opened, licensed = true)(context))
            assertEquals(pin.value, pinned.winner.hex)
            assertEquals(AccentResolver.Source.PROJECT_OVERRIDE, pinned.winner.source)
            assertEquals(listOf(pinned.winner), pinned.steps.filter { it.outcome == StepOutcome.WON })
            assertNull(accent.chains(document, opened, licensed = true)(context))
            assertNull(accent.closingAccent(focused))
            accent.continuePublishedAccent(focused)
            assertNull(accent.acceptedAccentChain(focused, context)?.resolvedAccent)
            assertNull(publishedBracketScope)
            observed.publish()
            assertEquals(pin.toColor(), publishedBracketScope)
            assertEquals(pin.value, accent.closingAccent(focused)?.resolved?.hex)
            assertNull(accent.closingAccent(mockk<Project>()))
            val published = accent.acceptedAccentChain(focused, context)?.resolvedAccent
            assertEquals(accent.closingAccent(focused)?.resolved, published)
            assertNull(accent.acceptedAccentChain(null, context)?.resolvedAccent)
            assertNull(accent.acceptedAccentChain(mockk<Project>(), context)?.resolvedAccent)
            assertNull(accent.acceptedAccentChain(focused, AccentContext.Ayu(AyuVariant.DARK))?.resolvedAccent)
            assertEquals(Color(0x73D0FF), accent.observe(plan(candidate)).palette?.accent)
            entitlement = LicenseEntitlement.UNLICENSED
            val unlicensed = accent.observe(projectPlan)
            assertEquals(Color(0x73D0FF), unlicensed.palette?.accent)
            val system = assertNotNull(accent.chains(candidate, opened, licensed = false)(context))
            assertEquals("#73D0FF", system.winner.hex)
            assertEquals("System accent color", system.winner.detail)
            assertTrue(
                system.steps.any {
                    it.source == AccentResolver.Source.PROJECT_OVERRIDE && it.outcome == StepOutcome.LICENSE_BLOCKED
                },
            )
            assertEquals(pin.value, accent.acceptedAccentChain(focused, context)?.resolvedAccent?.hex)
            unlicensed.publish()
            assertNull(accent.closingAccent(focused))
            assertEquals(system.winner.hex, accent.acceptedAccentChain(focused, context)?.resolvedAccent?.hex)

            accent.continuePublishedAccent(mockk<Project>())
            assertEquals(system.winner.hex, accent.acceptedAccentChain(focused, context)?.resolvedAccent?.hex)
            assertNull(accent.acceptedAccentChain(null, context)?.resolvedAccent)

            accent.continuePublishedAccent(focused)
            assertEquals(system.winner.hex, accent.acceptedAccentChain(null, context)?.resolvedAccent?.hex)
            assertNull(accent.acceptedAccentChain(focused, context)?.resolvedAccent)
            accent.continuePublishedAccent(focused)
            assertEquals(system.winner.hex, accent.acceptedAccentChain(null, context)?.resolvedAccent?.hex)
        }

    @Test
    fun `accepted palette follows a changed language verdict without another Apply`() =
        runBlocking {
            val path = File(System.getProperty("java.io.tmpdir"), "studio-accent-rescan").canonicalPath
            val project = mockk<Project>(relaxed = true)
            every { project.basePath } returns path
            val openProject = StudioPlatformTargets.OpenProject(project, StudioTarget.Project(StudioProjectKey(path)))
            val initial = catalogTestDocument()
            val mappings = initial.shared.mappings
            val kotlinAccent = AccentHex.unsafeOf("#F28779")
            val pythonAccent = AccentHex.unsafeOf("#95E6CB")
            val first = StudioOverrideEdit.Put(StudioPinKind.LANGUAGE, "Kotlin", kotlinAccent)
            val second = StudioOverrideEdit.Put(StudioPinKind.LANGUAGE, "Python", pythonAccent)
            val edits = StudioOverrideEdits.edit(mappings, StudioList(emptyList()), first)
            val pins = StudioOverrideEdits.edit(mappings, edits, second)
            val shared = initial.shared.copy(mappings = StudioSharedDraft.project(mappings, pins))
            val accepted = initial.copy(shared = shared)
            var verdict: ProjectLanguageVerdict? = ProjectLanguageVerdict.Detected("Kotlin", weights = null)
            mockkObject(ProjectLanguageDetector)
            every { ProjectLanguageDetector.verdict(project, warmCache = true) } answers {
                verdict ?: ProjectLanguageVerdict.Cold
            }
            every { ProjectLanguageDetector.cachedVerdict(path) } answers { verdict }
            val palette = accent.colors(accepted, openProject, licensed = true)
            val context = AccentContext.Ayu(AyuVariant.MIRAGE)
            assertEquals(kotlinAccent, palette(context))

            verdict = null
            assertEquals(kotlinAccent, palette(context))

            verdict = ProjectLanguageVerdict.Detected("Python", weights = null)
            assertEquals(pythonAccent, palette(context))
        }

    @Test
    fun `rotation color belongs to the accepted Current and variant`() =
        runBlocking {
            val document = catalogTestDocument()
            val owner = RuntimeOwner(StudioTarget.Global, document.currents.global.revision)
            val output = RotationOutput(owner, AyuVariant.MIRAGE, "#5CCFE6")
            val runtime = RotationRuntimeCheckpoint(owner, 0, 1, output = output)
            val candidate = document.copy(runtime = document.runtime.copy(rotation = runtime))

            assertEquals(Color(0x5CCFE6), accent.observe(plan(candidate)).palette?.accent)
            val readback = accent.chains(candidate, project = null, licensed = true)
            val rotated = assertNotNull(readback(AccentContext.Ayu(AyuVariant.MIRAGE)))
            assertEquals("#5CCFE6", rotated.winner.hex)
            assertEquals("Scheduled accent rotation", rotated.winner.detail)
            theme = "Ayu Dark (Islands UI)"
            assertEquals(Color.decode(AyuVariant.DARK.defaultAccent), accent.observe(plan(candidate)).palette?.accent)
        }

    @Test
    fun `rotation availability uses the active theme and keeps definitive entitlement`() =
        runBlocking {
            val initial = catalogTestDocument()
            val document =
                initial.copy(
                    runtime = initial.runtime.observeEntitlement(rawLicense = true, observedAtMs = 100_000L),
                    shared = initial.shared.copy(systemAccentPolicy = SystemAccentPolicy.FORCE_ON),
                )
            val target = targets.observe(StudioTarget.Global)
            val effects = EffectObservation(capabilityRevision = 3)
            val observed = effects.withPlatformRotation(document, target) { LicenseEntitlement.UNKNOWN }
            val rotation = assertNotNull(observed.rotationAvailability)
            assertEquals(AyuVariant.MIRAGE, rotation.current.variant)
            assertEquals(LicenseEntitlement.UNKNOWN, rotation.current.entitlement)
            assertEquals(LicenseEntitlement.LICENSED, rotation.lastConfirmedEntitlement)
            assertTrue(rotation.current.effectiveFollowSystem)
            assertEquals(effects.capabilityRevision, observed.capabilityRevision)

            val inactive = target.copy(presence = TargetPresence.INACTIVE)
            val inactiveEffects =
                effects.withPlatformRotation(document, inactive) { error("Inactive target queried entitlement") }
            assertEquals(effects, inactiveEffects)
        }

    @Test
    fun `external automatic follows the IDE while manual uses the stored color`() =
        runBlocking {
            theme = "Darcula"
            val document = catalogTestDocument()
            assertNull(accent.observe(plan(document)).palette)
            assertNull(accent.chains(document, project = null, licensed = true)(AccentContext.External))
            val color = AccentHex.unsafeOf("#F27983")
            val manual =
                plugins(
                    document,
                    StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS, enabled = true),
                    StudioPluginsEdit.Toggle(StudioPluginsToggle.OVERRIDE_NATIVE_ACCENT, enabled = false),
                    StudioPluginsEdit.Accent(color),
                )
            val external = plugins(manual, StudioPluginsEdit.AccentSource(ExternalAccentSource.AUTOMATIC))
            val previous = UIManager.put("material.accent", Color.GREEN)
            try {
                val automatic = assertNotNull(accent.observe(plan(external)).palette)
                assertEquals(Color.GREEN, automatic.accent)
                assertFalse(automatic.policy.overrideNative)
                assertEquals(color.toColor(), accent.observe(plan(manual)).palette?.accent)
                val manualOverride =
                    plugins(
                        manual,
                        StudioPluginsEdit.Toggle(StudioPluginsToggle.OVERRIDE_NATIVE_ACCENT, enabled = true),
                    )
                val overridden = accent.observe(plan(manualOverride))
                val palette = assertNotNull(overridden.palette)
                assertEquals(color.toColor(), palette.accent)
                assertTrue(palette.policy.overrideNative)
                assertNull(overridden.effects)
                val automaticTrace =
                    assertNotNull(accent.chains(external, project = null, licensed = true)(AccentContext.External))
                assertEquals(AccentResolver.Source.MATERIAL_THEME, automaticTrace.winner.source)
                assertEquals("#00FF00", automaticTrace.winner.hex)
                val manualTrace =
                    assertNotNull(accent.chains(manual, project = null, licensed = true)(AccentContext.External))
                assertEquals(AccentResolver.Source.EXTERNAL_ACCENT, manualTrace.winner.source)
                assertEquals(color.value, manualTrace.winner.hex)
                assertEquals(listOf(manualTrace.winner), manualTrace.steps)
            } finally {
                UIManager.put("material.accent", previous)
            }
        }

    @Test
    fun `geometry-only observation does not resolve an unrelated system accent`() =
        runBlocking {
            val initial = catalogTestDocument()
            val document = initial.copy(shared = initial.shared.copy(systemAccentPolicy = SystemAccentPolicy.FORCE_ON))
            val route = StudioEffectRoute(owners = StudioList(listOf(EffectOwner.ACCENT)), accentGeometryOnly = true)
            val geometry = plan(document).copy(route = route)
            mockkObject(SystemAccentProvider)
            every { SystemAccentProvider.resolve() } returns "#73D0FF"

            val licensed = accent.observe(geometry)
            assertNull(licensed.palette)
            assertEquals(4, licensed.underlineHeight)
            entitlement = LicenseEntitlement.UNLICENSED
            assertNull(accent.observe(geometry).underlineHeight)
            verify(exactly = 0) { SystemAccentProvider.resolve() }
        }

    @Test
    fun `theme changed during system accent read invalidates the palette`() =
        runBlocking {
            val original = catalogTestDocument()
            val shared = original.shared.copy(systemAccentPolicy = SystemAccentPolicy.FORCE_ON)
            val document = original.copy(shared = shared)
            mockkObject(SystemAccentProvider)
            every { SystemAccentProvider.resolve() } answers {
                theme = "Darcula"
                "#73D0FF"
            }
            val observed = accent.observe(plan(document))
            assertFalse(observed.isCurrent())
        }

    private fun openProject(path: String): Project {
        var generation: Long? = null
        return mockk<Project> {
            every { basePath } returns path
            every { isDefault } returns false
            every { isDisposed } returns false
            every { getUserData(any<Key<Long>>()) } answers { generation }
            every { putUserData(any<Key<Long>>(), any()) } answers { generation = secondArg() }
        }
    }

    private fun migratedProject(
        key: StudioProjectKey,
        field: String,
    ): StudioDocument {
        val xml =
            "<application><component name='AyuIslandsAccentMappings'>" +
                "<option name='$field'><map><entry key='${key.value}' value='bad-color'/></map></option>" +
                "</component></application>"
        val mappings = LegacyFile.Present(StudioBytes(xml.encodeToByteArray()))
        val archives =
            LegacyStore.entries.map { store ->
                LegacyArchive(store, if (store == LegacyStore.MAPPINGS) mappings else LegacyFile.Absent)
            }
        val source = MigrationSource("accent", StudioList(archives))
        val snapshot = assertIs<LegacyCapture.Ready>(StudioLegacyCapture.read(source, "initial", "/work")).snapshot
        val document = assertIs<MigrationResult.Ready>(StudioLegacyMigration.plan(snapshot)).document
        val project = StudioProjectRecord(key, "Accent project", document.currents.global)
        return document.copy(currents = document.currents.copy(projects = StudioList(listOf(project))))
    }

    private fun plugins(
        document: StudioDocument,
        vararg changes: StudioPluginsEdit,
    ): StudioDocument {
        val accepted = document.shared.plugins
        val edits = changes.flatMap { StudioPluginsEditing.edits(accepted, it) }
        return document.copy(shared = document.shared.copy(plugins = StudioSharedDraft.project(accepted, edits)))
    }

    private fun plan(
        document: StudioDocument,
        target: StudioTarget = StudioTarget.Global,
        generation: Long = 0,
    ): AcceptancePlan.Commit =
        AcceptancePlan.Commit(
            target,
            document,
            StudioEffectRoute(),
            StudioList(emptyList()),
            StudioList(emptyList()),
            AcceptanceLease(document.header.revision, generation, 1),
            rotation = null,
            trigger = AcceptanceTrigger.USER_APPLY,
        )
}
