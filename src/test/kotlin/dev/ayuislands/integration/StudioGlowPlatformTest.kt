package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.glow.GlowGlassPane
import dev.ayuislands.glow.GlowIsland
import dev.ayuislands.glow.GlowOverlayAddition
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.glow.GlowPreset
import dev.ayuislands.glow.GlowRuntimeInput
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.settings.GlowSettings
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioBootstrap
import dev.ayuislands.studio.StudioBootstrapResult
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioProjectStore
import dev.ayuislands.studio.persistence.StudioTargetLifetime
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioEntitlementObservation
import dev.ayuislands.studio.session.StudioGlowEditing
import dev.ayuislands.studio.session.StudioGlowPanePlanning
import dev.ayuislands.studio.session.StudioGlowProjection
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.Submission
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.awt.Color
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JPanel
import javax.swing.JRootPane
import kotlin.io.path.createDirectory
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.assertIs

class StudioGlowPlatformTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testApplyUpdatesExistingNativeGlowPane() = verifyGlow(Scenario.ACCEPT)

    fun testInterruptedApplyRestoresNativeGlowPane() = verifyGlow(Scenario.INTERRUPT)

    fun testLicenseLossDuringApplyRestoresNativeGlowPane() = verifyGlow(Scenario.LOSE_LICENSE)

    fun testApplyUsesLiveLicenseInsteadOfStaleAcceptedLicense() = verifyGlow(Scenario.LICENSE_ALREADY_LOST)

    fun testConfirmedLicenseLossOverridesStaleLiveLicense() = verifyGlow(Scenario.CONFIRMED_LOSS)

    fun testStartupUsesLastConfirmedLicenseLoss() = verifyGlow(Scenario.STARTUP_LOSS)

    fun testProjectGlowDoesNotChangeTheGlobalAppearance() {
        mockkStatic(::resolveActiveProject)
        try {
            every { resolveActiveProject() } returns project
            verifyGlow(Scenario.PROJECT)
        } finally {
            unmockkStatic(::resolveActiveProject)
        }
    }

    private enum class Scenario {
        ACCEPT,
        INTERRUPT,
        LOSE_LICENSE,
        LICENSE_ALREADY_LOST,
        CONFIRMED_LOSS,
        PROJECT,
        STARTUP_LOSS,
    }

    private fun verifyGlow(scenario: Scenario): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-glow")
            val startupLoss = scenario == Scenario.STARTUP_LOSS
            val confirmed = if (startupLoss) LicenseEntitlement.UNLICENSED else LicenseEntitlement.LICENSED
            mockkObject(AyuVariant.Companion)
            try {
                every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                config.resolve("options").createDirectory().resolve("ayuIslands.xml").writeText(
                    """
                    <application>
                      <component name="AyuIslandsSettings">
                        <option name="glowEnabled" value="true" />
                        <option name="externalThemeEnhancementsEnabled" value="true" />
                        <option name="externalThemeGlowEnabled" value="true" />
                        <option name="lastConfirmedEntitlement" value="${confirmed.name}" />
                      </component>
                    </application>
                    """.trimIndent(),
                )
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val selected = if (scenario == Scenario.PROJECT) openStudioProject(config, io) else null
                    val manager = withContext(Dispatchers.EDT) { GlowOverlayManager.getInstance(project) }
                    val previousSource = manager.acceptedGlowSource
                    val previousFocus = manager.acceptedFocusSource
                    var mounted: GlowGlassPane? = null
                    val entitlement = AtomicReference(if (startupLoss) LicenseEntitlement.UNKNOWN else confirmed)
                    val application =
                        createStudioPlatformApplication(
                            storage = StudioPlatformStorage(io, config),
                            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 0) },
                            observeEntitlement = entitlement::get,
                            applyLeases =
                                StudioApplyLeases(
                                    acquire = { glowLease(scenario, entitlement) },
                                    recover = { _, _ -> null },
                                ),
                        )
                    try {
                        mounted = if (startupLoss) withContext(Dispatchers.EDT) { mountLicensedPane(manager) } else null
                        val ready = assertIs<StudioApplicationState.Ready>(application.start())
                        val document = checkNotNull(ready.document)
                        assertEquals(confirmed, document.runtime.confirmedEntitlement())
                        val settings = StudioGlowProjection.settings(document.currents.global.appearance)
                        mounted?.let { stale ->
                            withContext(Dispatchers.EDT) {
                                assertFalse(checkNotNull(manager.acceptedGlowSource()).isLicensed())
                                assertNull(stale.parent)
                            }
                            assertTrue(settings.enabled)
                            return@use
                        }
                        val pane = withContext(Dispatchers.EDT) { mountPane(settings, manager) }
                        mounted = pane
                        verifyLiveApply(scenario, selected, ready, pane, entitlement)
                    } finally {
                        try {
                            application.close()
                        } finally {
                            withContext(Dispatchers.EDT) {
                                mounted?.let { unmountPane(manager, it) }
                                manager.acceptedGlowSource = previousSource
                                manager.acceptedFocusSource = previousFocus
                            }
                        }
                    }
                }
            } finally {
                unmockkObject(AyuVariant.Companion)
                config.toFile().deleteRecursively()
            }
        }

    private suspend fun verifyLiveApply(
        scenario: Scenario,
        selected: TargetObservation?,
        ready: StudioApplicationState.Ready,
        pane: GlowGlassPane,
        entitlement: AtomicReference<LicenseEntitlement>,
    ) {
        val manager = withContext(Dispatchers.EDT) { GlowOverlayManager.getInstance(project) }
        val document = checkNotNull(ready.document)
        if (scenario == Scenario.CONFIRMED_LOSS) {
            verifyConfirmedLoss(ready, manager, pane)
            return
        }
        val before = withContext(Dispatchers.EDT) { pane.captureAppearance() }
        val intensity = if (before.intensity == 74) 61 else 74

        if (scenario == Scenario.LICENSE_ALREADY_LOST) {
            entitlement.set(LicenseEntitlement.UNLICENSED)
            withContext(Dispatchers.EDT) {
                assertFalse(checkNotNull(manager.acceptedGlowSource()).isLicensed())
            }
        }
        val edit = StudioGlowEdit.Intensity(intensity)
        val execution =
            submit(ready, document, target = selected) { work ->
                val draft = StudioGlowEditing.edit(work.drafts.single(), edit)
                work.copy(drafts = StudioList(listOf(draft)))
            }

        if (scenario == Scenario.LICENSE_ALREADY_LOST) {
            assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
            withContext(Dispatchers.EDT) { assertNull(pane.parent) }
            return
        }

        val expectedIntensity =
            if (scenario == Scenario.ACCEPT || selected != null) {
                val accepted =
                    assertIs<ApplySettlement.Accepted>(
                        execution.settlement,
                        execution.failure.toString(),
                    )
                if (selected != null) {
                    assertEquals(document.currents.global, accepted.document.currents.global)
                }
                intensity
            } else {
                assertIs<ApplySettlement.NotAccepted>(
                    execution.settlement,
                    execution.failure.toString(),
                )
                assertTrue(checkNotNull(ready.document).sessions.any { it.id == "glow" })
                before.intensity
            }
        withContext(Dispatchers.EDT) {
            if (scenario == Scenario.ACCEPT) {
                val focus = checkNotNull(manager.acceptedFocusSource())
                assertTrue(focus.enabled)
                assertEquals(intensity, focus.intensity)
            }
            val current = pane.captureAppearance()
            assertEquals(expectedIntensity, current.intensity)
            assertEquals(before.width, current.width)
            assertNotNull(pane.parent)
            manager.updateGlow()
            assertEquals(expectedIntensity, pane.captureAppearance().intensity)
            assertEquals(scenario != Scenario.LOSE_LICENSE, pane.parent != null)
        }
        if (scenario == Scenario.ACCEPT) verifyExternalGlowDisable(ready, manager)
        if (selected != null) verifyGlobalGlowKeepsProjectPane(ready, pane, expectedIntensity)
    }

    private fun mountLicensedPane(manager: GlowOverlayManager): GlowGlassPane {
        val settings = GlowSettings(enabled = true).withPresetValues(GlowPreset.WHISPER)
        manager.acceptedGlowSource = { GlowRuntimeInput(settings, externalAllowed = true) { true } }
        return mountPane(settings, manager)
    }

    private fun mountPane(
        settings: GlowSettings,
        manager: GlowOverlayManager,
    ): GlowGlassPane {
        val root = JRootPane().apply { setSize(640, 440) }
        val host = JPanel().apply { setBounds(12, 16, 240, 160) }
        root.contentPane.add(host)
        val appearance = StudioGlowPanePlanning.newAppearance(settings, Color(0xFFCC66), isEditor = false)
        val held = manager.holdUpdates()
        return try {
            val attachment = held.prepareAttachment(GlowOverlayAddition(GlowIsland.TERMINAL.id, host, appearance))
            attachment.apply()
            attachment.accept()
            attachment.entry.glassPane
        } finally {
            held.release()
        }
    }

    private fun unmountPane(
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
    ) {
        if (manager.paneTargets.none { it.pane === pane }) return
        val held = manager.holdUpdates()
        try {
            val retirement = held.prepareRetirement(GlowIsland.TERMINAL.id)
            retirement.apply()
            retirement.accept()
        } finally {
            held.release()
        }
    }

    private suspend fun openStudioProject(
        config: Path,
        io: CoroutineDispatcher,
    ): TargetObservation {
        val key = withContext(io) { requireNotNull(AccentResolver.projectKey(project)) }
        val observed = StudioPlatformTargets(ioDispatcher = io).observe(StudioTarget.Project(StudioProjectKey(key)))
        withContext(io) {
            StudioAppearanceStore(openStudioFiles(config.resolve("ayu-islands/studio"))).use { store ->
                val bootstrap = StudioBootstrap(store, config.resolve("options"), System.getProperty("user.home"))
                assertIs<StudioBootstrapResult.Ready>(bootstrap.load(UUID.randomUUID().toString()))
                val request = StudioProjectOpen(observed, project.name, StudioTarget.Global)
                val projects = StudioProjectStore(store, Mutex(), io)
                val result = projects.open(request, UUID.randomUUID(), StudioTargetLifetime(observed))
                assertIs<Submission.Admitted<StudioDocument>>(result)
            }
        }
        return observed
    }

    private suspend fun verifyGlobalGlowKeepsProjectPane(
        ready: StudioApplicationState.Ready,
        pane: GlowGlassPane,
        projectIntensity: Int,
    ) {
        val document = checkNotNull(ready.document)
        val settings = StudioGlowProjection.settings(document.currents.global.appearance)
        val globalIntensity = settings.intensity.getValue(settings.style)
        val intensity = listOf(61, 74, 88).first { it != globalIntensity && it != projectIntensity }
        val edit = StudioGlowEdit.Intensity(intensity)
        val result =
            submit(ready, document, "global") { work ->
                work.copy(drafts = StudioList(listOf(StudioGlowEditing.edit(work.drafts.single(), edit))))
            }
        val accepted = assertIs<ApplySettlement.Accepted>(result.settlement, result.failure.toString())
        assertEquals(document.currents.projects, accepted.document.currents.projects)
        withContext(Dispatchers.EDT) {
            assertNotNull(pane.parent)
            assertEquals(projectIntensity, pane.captureAppearance().intensity)
        }
    }

    private suspend fun verifyConfirmedLoss(
        ready: StudioApplicationState.Ready,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
    ) {
        val loss =
            StudioEntitlementObservation(
                TargetObservation(StudioTarget.Global, 0, TargetPresence.ACTIVE),
                capabilityRevision = 0,
                rawLicense = false,
                observedAtMs = 200_000_000,
                limitations = StudioList(emptyList()),
            )
        val result = ready.coordinator.submitEntitlement(UUID.randomUUID()) { loss }
        val execution = assertIs<Submission.Admitted<ApplyExecution>>(result).result
        val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
        assertEquals(LicenseEntitlement.UNLICENSED, accepted.document.runtime.confirmedEntitlement())
        withContext(Dispatchers.EDT) {
            assertFalse(checkNotNull(manager.acceptedGlowSource()).isLicensed())
            assertNull(pane.parent)
        }
    }

    private suspend fun verifyExternalGlowDisable(
        ready: StudioApplicationState.Ready,
        manager: GlowOverlayManager,
    ) {
        every { AyuVariant.detect() } returns null
        withContext(Dispatchers.EDT) { assertTrue(checkNotNull(manager.acceptedFocusSource()).enabled) }
        val document = checkNotNull(ready.document)
        val edit = StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_GLOW, false)
        val intents = StudioPluginsEditing.edits(document.shared.plugins, edit)
        val result = submit(ready, document, "plugins") { it.copy(shared = intents) }
        assertIs<ApplySettlement.Accepted>(result.settlement, result.failure.toString())
        withContext(Dispatchers.EDT) { assertFalse(checkNotNull(manager.acceptedFocusSource()).enabled) }

        mockkStatic(::resolveActiveProject)
        mockkObject(AccentResolver)
        try {
            every { resolveActiveProject() } returns project
            every { AccentResolver.resolve(project, any<AccentContext>()) } returns "#FFA659"
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE
            withContext(Dispatchers.EDT) {
                manager.updateGlow()
                val focus = checkNotNull(manager.acceptedFocusSource())
                assertEquals(true to Color(0xFFA659), focus.enabled to focus.color)
            }
        } finally {
            unmockkObject(AccentResolver)
            unmockkStatic(::resolveActiveProject)
        }
    }

    private suspend fun submit(
        ready: StudioApplicationState.Ready,
        document: StudioDocument,
        sessionId: String = "glow",
        target: TargetObservation? = null,
        edit: (SessionWork) -> SessionWork,
    ): ApplyExecution {
        val scope = target?.target ?: StudioTarget.Global
        val session = checkNotNull(StudioSessionRecords.current(document, scope, sessionId, DraftId("edit")))
        val edited = session.copy(work = edit(session.work))
        val request = ApplyRequest(edited, targetGeneration = target?.generation ?: 0)
        val submitted = ready.coordinator.submit(request, UUID.randomUUID())
        return assertIs<Submission.Admitted<ApplyExecution>>(submitted).result
    }

    private fun glowLease(
        scenario: Scenario,
        entitlement: AtomicReference<LicenseEntitlement>,
    ): StudioApplyLease =
        object : StudioApplyLease {
            private var qualified = true

            override suspend fun qualifies() = qualified

            override suspend fun capture(owner: EffectOwner) = null

            override suspend fun settledRuntime(candidate: StudioDocument) =
                candidate.runtime.also {
                    qualified = scenario != Scenario.INTERRUPT
                    if (scenario == Scenario.LOSE_LICENSE) entitlement.set(LicenseEntitlement.UNLICENSED)
                }

            override suspend fun release(accepted: StudioDocument?) = Unit
        }
}
