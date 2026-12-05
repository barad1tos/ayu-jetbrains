package dev.ayuislands.integration

import com.intellij.openapi.application.EDT
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.glow.GlowGlassPane
import dev.ayuislands.glow.GlowIsland
import dev.ayuislands.glow.GlowOverlayAddition
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioGlowEditing
import dev.ayuislands.studio.session.StudioGlowPanePlanning
import dev.ayuislands.studio.session.StudioGlowProjection
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.Submission
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.awt.Color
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

    private enum class Scenario { ACCEPT, INTERRUPT, LOSE_LICENSE, LICENSE_ALREADY_LOST }

    private fun verifyGlow(scenario: Scenario): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-glow")
            mockkObject(AyuVariant.Companion)
            try {
                every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                config.resolve("options").createDirectory().resolve("ayuIslands.xml").writeText(
                    """
                    <application>
                      <component name="AyuIslandsSettings">
                        <option name="glowEnabled" value="true" />
                        <option name="lastConfirmedEntitlement" value="LICENSED" />
                      </component>
                    </application>
                    """.trimIndent(),
                )
                Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                    val manager = withContext(Dispatchers.EDT) { GlowOverlayManager.getInstance(project) }
                    val previousSource = manager.acceptedGlowSource
                    val previousFocus = manager.acceptedFocusSource
                    var mounted: GlowGlassPane? = null
                    val entitlement = AtomicReference(LicenseEntitlement.LICENSED)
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
                        val ready = assertIs<StudioApplicationState.Ready>(application.start())
                        val document = checkNotNull(ready.document)
                        assertEquals(LicenseEntitlement.LICENSED, document.runtime.confirmedEntitlement())
                        val pane = withContext(Dispatchers.EDT) { mountPane(document, manager) }
                        mounted = pane
                        val before = withContext(Dispatchers.EDT) { pane.captureAppearance() }
                        val intensity = if (before.intensity == 74) 61 else 74

                        if (scenario == Scenario.LICENSE_ALREADY_LOST) entitlement.set(LicenseEntitlement.UNLICENSED)
                        val execution = applyIntensity(ready, document, intensity)

                        if (scenario == Scenario.LICENSE_ALREADY_LOST) {
                            assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
                            withContext(Dispatchers.EDT) { assertNull(pane.parent) }
                            return@use
                        }

                        val expectedIntensity =
                            if (scenario == Scenario.ACCEPT) {
                                assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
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
                            assertNotNull(pane.parent)
                        }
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

    private fun mountPane(
        document: StudioDocument,
        manager: GlowOverlayManager,
    ): GlowGlassPane {
        val root = JRootPane().apply { setSize(640, 440) }
        val host = JPanel().apply { setBounds(12, 16, 240, 160) }
        root.contentPane.add(host)
        val settings = StudioGlowProjection.settings(document.currents.global.appearance)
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

    private suspend fun applyIntensity(
        ready: StudioApplicationState.Ready,
        document: StudioDocument,
        intensity: Int,
    ): ApplyExecution {
        val target = StudioTarget.Global
        val session = checkNotNull(StudioSessionRecords.current(document, target, "glow", DraftId("edit")))
        val draft = StudioGlowEditing.edit(session.work.drafts.single(), StudioGlowEdit.Intensity(intensity))
        val edited = session.copy(work = session.work.copy(drafts = StudioList(listOf(draft))))
        val request = ApplyRequest(edited, targetGeneration = 0)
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
