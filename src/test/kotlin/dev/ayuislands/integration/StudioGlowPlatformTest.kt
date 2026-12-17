package dev.ayuislands.integration

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AccentResolver
import dev.ayuislands.accent.AccentUiKeys
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.readRawUiDefault
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.accent.uiDefaultsOwner
import dev.ayuislands.glow.GlowGlassPane
import dev.ayuislands.glow.GlowIsland
import dev.ayuislands.glow.GlowOverlayAddition
import dev.ayuislands.glow.GlowOverlayManager
import dev.ayuislands.glow.GlowPreset
import dev.ayuislands.glow.GlowRuntimeInput
import dev.ayuislands.glow.focusAppearance
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.rotation.AccentRotationMode
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.settings.GlowSettings
import dev.ayuislands.studio.StudioApplication
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioBootstrap
import dev.ayuislands.studio.StudioBootstrapResult
import dev.ayuislands.studio.StudioPlatformAccent
import dev.ayuislands.studio.StudioPlatformApplication
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.EffectLimitation
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.GlowDependency
import dev.ayuislands.studio.model.LimitationReason
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioGlowEdit
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPluginsEdit
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioProjectKey
import dev.ayuislands.studio.model.StudioProjectRecord
import dev.ayuislands.studio.model.StudioSyntaxEdit
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.observeGlowTargets
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.persistence.StudioProjectStore
import dev.ayuislands.studio.persistence.StudioTargetLifetime
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.RotationReadbackContext
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyFailure
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.SettlementProblem
import dev.ayuislands.studio.session.StudioAccentEditing
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioAcceptancePlanner
import dev.ayuislands.studio.session.StudioApplyLease
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioEntitlementObservation
import dev.ayuislands.studio.session.StudioGlowApplyLease
import dev.ayuislands.studio.session.StudioGlowEditing
import dev.ayuislands.studio.session.StudioGlowPanePlanning
import dev.ayuislands.studio.session.StudioGlowProjection
import dev.ayuislands.studio.session.StudioOverrideEdits
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.StudioRotationEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioSyntaxEditing
import dev.ayuislands.studio.session.StudioSyntaxProjection
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.glowSelection
import dev.ayuislands.studio.ui.acceptedLimitationNotice
import dev.ayuislands.studio.ui.studioSettingsApplyNotice
import dev.ayuislands.studio.withPlatformGlowEffects
import dev.ayuislands.syntax.FontStyleOverride
import dev.ayuislands.syntax.PrimitiveCategory
import dev.ayuislands.syntax.SyntaxIntensityService
import dev.ayuislands.syntax.SyntaxPreset
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.awt.Color
import java.awt.Font
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JPanel
import javax.swing.JRootPane
import javax.swing.UIManager
import kotlin.io.path.createDirectory
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.seconds

class StudioGlowPlatformTest : BasePlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testApplyUpdatesExistingNativeGlowPane() = verifyGlow(Scenario.ACCEPT)

    fun testLosingProBeforeCaptureDoesNotAcceptTheRotationStep() = verifyGlow(Scenario.ROTATION_LICENSE_LOSS)

    fun testInterruptedApplyRestoresNativeGlowPane() = verifyGlow(Scenario.INTERRUPT)

    fun testLicenseLossDuringApplyRestoresNativeGlowPane() = verifyGlow(Scenario.LOSE_LICENSE)

    fun testApplyUsesLiveLicenseInsteadOfStaleAcceptedLicense() = verifyGlow(Scenario.LICENSE_ALREADY_LOST)

    fun testLicenseLossBeforeNativeCaptureKeepsTheDraft() = verifyGlow(Scenario.LICENSE_LOST_AT_ACQUIRE)

    fun testLicenseLossAtPublicationKeepsTheDraft() = verifyGlow(Scenario.LICENSE_LOST_AT_PUBLICATION)

    fun testConfirmedLicenseLossOverridesStaleLiveLicense() = verifyGlow(Scenario.CONFIRMED_LOSS)

    fun testRestartFinishesConfirmedLicenseLossDespiteStaleLiveLicense() = verifyGlow(Scenario.RESTART_CONFIRMED_LOSS)

    fun testStartupUsesLastConfirmedLicenseLoss() = verifyGlow(Scenario.STARTUP_LOSS)

    fun testStartupResumesAcceptedRotationAndCancelsItsWakeAtClose() = verifyGlow(Scenario.ROTATION_RESTART)

    fun testRetryResumesRotationWithLateReadback() = verifyGlow(Scenario.ROTATION_RETRY)

    fun testApplyArmsAndCancelsRotationAfterStartup() = verifyGlow(Scenario.ROTATION_APPLY)

    fun testProjectGlowDoesNotChangeTheGlobalAppearance() {
        mockkStatic(::resolveActiveProject)
        try {
            every { resolveActiveProject() } returns project
            ApplicationManager.getApplication().replaceService(
                SyntaxIntensityService::class.java,
                SyntaxIntensityService(),
                testRootDisposable,
            )
            verifyGlow(Scenario.PROJECT)
        } finally {
            unmockkStatic(::resolveActiveProject)
        }
    }

    private enum class Scenario {
        ACCEPT,
        ROTATION_LICENSE_LOSS,
        ROTATION_RESTART,
        ROTATION_RETRY,
        ROTATION_APPLY,
        INTERRUPT,
        LOSE_LICENSE,
        LICENSE_ALREADY_LOST,
        LICENSE_LOST_AT_ACQUIRE,
        LICENSE_LOST_AT_PUBLICATION,
        CONFIRMED_LOSS,
        RESTART_CONFIRMED_LOSS,
        PROJECT,
        STARTUP_LOSS,
        ;

        val restartsRotation: Boolean
            get() = this == ROTATION_RESTART || this == ROTATION_RETRY || this == ROTATION_APPLY
    }

    private fun verifyGlow(scenario: Scenario): Unit =
        runBlocking {
            val config = createTempDirectory("ayu-studio-glow")
            val nativeLifetime = Disposer.newDisposable()
            val originalDefaults =
                withContext(Dispatchers.EDT) {
                    val defaults = UIManager.getDefaults()
                    AccentUiKeys.managed.associateWith { readRawUiDefault(defaults, it) }
                }
            val startupLoss = scenario == Scenario.STARTUP_LOSS
            val confirmed = if (startupLoss) LicenseEntitlement.UNLICENSED else LicenseEntitlement.LICENSED
            mockkObject(AyuVariant.Companion)
            try {
                every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                withContext(Dispatchers.EDT) {
                    val application = ApplicationManager.getApplication()
                    val original = EditorColorsManager.getInstance()
                    val manager =
                        mockk<EditorColorsManager> {
                            every { activeVisibleScheme } answers { original.activeVisibleScheme }
                            every { globalScheme } answers { original.globalScheme }
                            every { allSchemes } returns emptyArray()
                            every { getScheme(any()) } returns null
                        }
                    application.replaceService(EditorColorsManager::class.java, manager, nativeLifetime)
                }
                config.resolve("options").createDirectory().resolve("ayuIslands.xml").writeText(
                    """
                    <application>
                      <component name="AyuIslandsSettings">
                        <option name="glowEnabled" value="true" />
                        <option name="externalThemeEnhancementsEnabled" value="true" />
                        <option name="externalThemeGlowEnabled" value="true" />
                        <option name="lastConfirmedEntitlement" value="${confirmed.name}" />
                        <option name="premiumOnboardingShown" value="true" />
                        <option name="trialExpiredNotified" value="true" />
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
                    val hiddenDuringApply = AtomicBoolean()
                    val openPlatform =
                        glowPlatformFactory(
                            StudioPlatformStorage(io, config),
                            scenario,
                            entitlement,
                            { mounted },
                            hiddenDuringApply,
                        )
                    val platform = openPlatform(null)
                    val application = platform.studio
                    try {
                        mounted = if (startupLoss) withContext(Dispatchers.EDT) { mountLicensedPane(manager) } else null
                        val ready = assertIs<StudioApplicationState.Ready>(application.start())
                        if (selected != null) focusRotationOwner(ready, selected)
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
                        if (scenario == Scenario.RESTART_CONFIRMED_LOSS) {
                            verifyInterruptedLoss(platform, { openPlatform(null) }, manager)
                            return@use
                        }
                        val pane = withContext(Dispatchers.EDT) { mountPane(settings, manager) }
                        mounted = pane
                        if (scenario.restartsRotation) {
                            val saved = prepareRotationRestart(ready, document, scenario)
                            application.close()
                            verifyRotationRestart(openPlatform, saved, manager, pane, scenario)
                            return@use
                        }
                        verifyLiveApply(scenario, selected, platform, pane, entitlement)
                        if (scenario == Scenario.ACCEPT || selected != null) {
                            val sharedRollback = hiddenDuringApply.takeIf { selected != null }
                            verifyExternalGlowDisable(ready, manager, pane, sharedRollback, selected)
                        }
                        if (selected != null) {
                            verifyGlobalFocusRoundTrip(ready, selected, manager, io)
                            retainGlobalRotationOwner(ready, selected, io)
                            applyProjectSyntax(ready, selected)
                            val saved = checkNotNull(ready.document)
                            val rotation = checkNotNull(saved.runtime.rotation)
                            assertEquals(StudioTarget.Global, rotation.owner.target)
                            verifySharedGlowReachesPeer(saved, selected.target, io)
                            application.close()
                            verifyProjectRestart({ openPlatform(null).studio }, selected, saved, manager)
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
                withContext(Dispatchers.EDT) {
                    Disposer.dispose(nativeLifetime)
                    uiDefaultsOwner.restore(AccentUiKeys.managed)
                    originalDefaults.forEach(UIManager::put)
                }
                unmockkObject(AyuVariant.Companion)
                config.toFile().deleteRecursively()
            }
        }

    private fun glowPlatformFactory(
        storage: StudioPlatformStorage,
        scenario: Scenario,
        entitlement: AtomicReference<LicenseEntitlement>,
        pane: () -> GlowGlassPane?,
        hiddenDuringApply: AtomicBoolean,
    ): (StudioRotationBindings?) -> StudioPlatformApplication {
        var interruptedShared = false
        val leases =
            StudioApplyLeases(
                acquire = { plan ->
                    val interrupt =
                        scenario == Scenario.PROJECT &&
                            !interruptedShared &&
                            GlowDependency.AVAILABILITY in plan.route.glow.dependencies
                    if (interrupt) interruptedShared = true
                    if (scenario == Scenario.ROTATION_LICENSE_LOSS && plan.rotation?.candidate != null) {
                        entitlement.set(LicenseEntitlement.UNLICENSED)
                    }
                    if (scenario == Scenario.LICENSE_LOST_AT_ACQUIRE && plan.trigger == AcceptanceTrigger.USER_APPLY) {
                        entitlement.set(LicenseEntitlement.UNLICENSED)
                    }
                    val beforePublication = {
                        if (scenario == Scenario.LICENSE_LOST_AT_PUBLICATION &&
                            plan.trigger == AcceptanceTrigger.USER_APPLY
                        ) {
                            entitlement.set(LicenseEntitlement.UNLICENSED)
                        }
                    }
                    glowLease(scenario, entitlement, beforePublication) {
                        if (interrupt) {
                            hiddenDuringApply.set(withContext(Dispatchers.EDT) { pane()?.isVisible == false })
                        }
                        !interrupt
                    }
                },
                recover = { _, _ -> null },
            )
        return { rotationBindings ->
            createStudioPlatformApplication(
                storage,
                { _, _ -> EffectObservation(capabilityRevision = 0) },
                entitlement::get,
                leases,
                rotationBindings,
            )
        }
    }

    private suspend fun verifyLiveApply(
        scenario: Scenario,
        selected: TargetObservation?,
        platform: StudioPlatformApplication,
        pane: GlowGlassPane,
        entitlement: AtomicReference<LicenseEntitlement>,
    ) {
        val ready = checkNotNull(platform.studio.readyAuthority())
        val manager = withContext(Dispatchers.EDT) { GlowOverlayManager.getInstance(project) }
        val document = checkNotNull(ready.document)
        if (scenario == Scenario.CONFIRMED_LOSS) {
            verifyConfirmedLoss(platform, manager, pane)
            return
        }
        if (scenario == Scenario.ROTATION_LICENSE_LOSS) {
            val before = withContext(Dispatchers.EDT) { pane.captureAppearance() }
            val execution = enableRotation(ready, document)
            assertEquals(LicenseEntitlement.UNLICENSED, entitlement.get())
            assertIs<ApplySettlement.NotAccepted>(execution.settlement)
            val after = checkNotNull(ready.document)
            assertEquals(document.currents, after.currents)
            assertEquals(document.runtime.rotation, after.runtime.rotation)
            val restored = withContext(Dispatchers.EDT) { pane.captureAppearance() }
            assertEquals(before, restored)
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
        val execution =
            submit(ready, document, target = selected) { work ->
                val draft = StudioGlowEditing.edit(work.drafts.single(), StudioGlowEdit.Intensity(intensity))
                work.copy(drafts = StudioList(listOf(draft)))
            }

        if (scenario == Scenario.LICENSE_ALREADY_LOST) {
            val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
            assertEquals(
                StudioList(
                    listOf(EffectLimitation(EffectOwner.GLOW, LimitationReason.PRO_REQUIRED, blocksEffect = false)),
                ),
                execution.limitations,
            )
            assertEquals("Glow requires Pro", execution.acceptedLimitationNotice())
            assertNull(studioSettingsApplyNotice(Submission.Admitted(execution)))
            val glow = StudioGlowProjection.settings(accepted.document.currents.global.appearance)
            assertTrue(glow.enabled)
            assertEquals(intensity, glow.intensity.getValue(glow.style))
            withContext(Dispatchers.EDT) { assertNull(pane.parent) }
            return
        }

        val expectsAcceptance = scenario == Scenario.ACCEPT || selected != null
        val expectedIntensity =
            if (expectsAcceptance) {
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
                assertEquals(ApplyFailure.LeaseLost, execution.failure)
                val unchanged = checkNotNull(ready.document)
                assertEquals(document.currents, unchanged.currents)
                val saved = unchanged.sessions.single { it.id == "glow" }
                val retained = saved.work.drafts.single()
                val retainedGlow = StudioGlowProjection.settings(retained.appearance)
                assertEquals(intensity, retainedGlow.intensity.getValue(retainedGlow.style))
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
            val stillLicensed =
                scenario !in
                    setOf(Scenario.LOSE_LICENSE, Scenario.LICENSE_LOST_AT_ACQUIRE, Scenario.LICENSE_LOST_AT_PUBLICATION)
            assertEquals(stillLicensed, pane.parent != null)
        }
        if (selected != null) verifyGlobalGlowKeepsProjectPane(ready, pane, expectedIntensity)
        if (scenario == Scenario.ACCEPT) verifyAccentApply(ready, manager, pane)
        if (expectsAcceptance) {
            verifyRotationEnable(ready, manager, pane, selected)
            verifyScheduledRotation(ready, manager, pane, entitlement, selected)
        }
    }

    private suspend fun verifyAccentApply(
        ready: StudioApplicationState.Ready,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
    ) {
        val accent = AccentHex.unsafeOf("#FF55AD")
        val darkAccent = AccentHex.unsafeOf("#95E6CB")
        val execution =
            submit(ready, checkNotNull(ready.document), "glow-accent") { work ->
                val mirage = StudioAccentEditing.choose(work.drafts.single(), AyuVariant.MIRAGE, accent)
                val draft = StudioAccentEditing.choose(mirage, AyuVariant.DARK, darkAccent)
                work.copy(drafts = StudioList(listOf(draft)))
            }
        assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
        withContext(Dispatchers.EDT) {
            val expected = accent.toColor()
            assertEquals(expected, pane.captureAppearance().color)
            assertEquals(expected, manager.acceptedFocusSource()?.color)
            manager.updateGlow(AccentHex.unsafeOf("#73D0FF"))
            assertEquals(expected, pane.captureAppearance().color)
            assertEquals(expected, manager.acceptedFocusSource()?.color)
        }
        every { AyuVariant.detect() } returns AyuVariant.DARK
        try {
            withContext(Dispatchers.EDT) {
                manager.updateGlow(AccentHex.unsafeOf(AyuVariant.DARK.defaultAccent))
                assertEquals(darkAccent.toColor(), pane.captureAppearance().color)
                assertEquals(darkAccent.toColor(), manager.acceptedFocusSource()?.color)
            }
        } finally {
            every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        }
    }

    private suspend fun verifyRotationEnable(
        ready: StudioApplicationState.Ready,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
        target: TargetObservation?,
    ) {
        val before = checkNotNull(ready.document)
        val variant = AyuVariant.MIRAGE
        val owner = target?.target ?: StudioTarget.Global
        val original = checkNotNull(StudioTargets.current(before, owner)).appearance
        val manual = StudioAccentEditing.stored(original, variant)
        val execution = enableRotation(ready, before, target)
        val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString()).document
        val checkpoint = checkNotNull(accepted.runtime.rotation)
        val output = checkNotNull(checkpoint.output)
        val rotated = AccentHex.unsafeOf(output.hex).toColor()
        assertEquals(1L, checkpoint.successfulStepSerial)
        assertEquals(variant, output.variant)
        assertNotEquals(manual, output.hex)
        val saved = checkNotNull(StudioTargets.current(accepted, owner)).appearance
        assertEquals(manual, StudioAccentEditing.stored(saved, variant))
        if (target != null) assertEquals(before.currents.global, accepted.currents.global)

        withContext(Dispatchers.EDT) {
            kotlin.test.assertEquals(expected = rotated, actual = UIManager.getColor("Button.default.startBackground"))
            assertEquals(rotated, pane.captureAppearance().color)
            assertEquals(rotated, manager.acceptedFocusSource()?.color)
        }
    }

    private suspend fun focusRotationOwner(
        ready: StudioApplicationState.Ready,
        target: TargetObservation,
    ) {
        val document = checkNotNull(ready.document)
        val confirmed = document.runtime.confirmedEntitlement()
        val previous = rotationContext(null, confirmed, confirmed)
        val incoming = rotationContext(target, confirmed, confirmed)
        acceptFocus(ready, previous, incoming)
    }

    private suspend fun verifyGlobalFocusRoundTrip(
        ready: StudioApplicationState.Ready,
        selected: TargetObservation,
        manager: GlowOverlayManager,
        io: CoroutineDispatcher,
    ) {
        val before = checkNotNull(ready.document)
        val confirmed = before.runtime.confirmedEntitlement()
        val targets = StudioPlatformTargets(ioDispatcher = io)
        val previous = rotationContext(selected, confirmed, confirmed)
        val global =
            try {
                withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns null }
                val observed = targets.observe(StudioTarget.Global)
                assertEquals(TargetPresence.ACTIVE, observed.presence)
                assertTrue(observed.generation < selected.generation)
                val backgroundGlow = withContext(Dispatchers.EDT) { checkNotNull(manager.acceptedFocusSource()) }
                val incoming = rotationContext(observed, confirmed, confirmed)
                val accepted = acceptFocus(ready, previous, incoming)
                val owner = checkNotNull(accepted.runtime.rotation).owner
                assertEquals(StudioTarget.Global, owner.target)
                assertEquals(before.currents, accepted.currents)
                val delayed = ready.coordinator.submitFocus(incoming, previous, UUID.randomUUID()) { incoming }
                assertEquals(Submission.Blocked(AcceptanceBlock.TARGET_REPLACED), delayed)
                assertEquals(accepted, ready.document)
                val globalAppearance = before.currents.global.appearance
                val expected = StudioAccentEditing.sample(globalAppearance, AyuVariant.MIRAGE).toColor()
                withContext(Dispatchers.EDT) {
                    val buttonColor = UIManager.getColor("Button.default.startBackground")
                    kotlin.test.assertEquals(expected = expected, actual = buttonColor)
                    assertEquals(backgroundGlow, manager.acceptedFocusSource())
                }
                incoming
            } finally {
                withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
            }
        val observed = targets.observe(selected.target)
        assertEquals(selected, observed)
        val refocused = rotationContext(observed, confirmed, confirmed)
        val accepted = acceptFocus(ready, global, refocused)
        val owner = checkNotNull(accepted.runtime.rotation).owner
        assertEquals(selected.target, owner.target)
        assertEquals(before.currents, accepted.currents)
        val projectAppearance = checkNotNull(StudioTargets.current(before, selected.target)).appearance
        val projectColor = StudioAccentEditing.sample(projectAppearance, AyuVariant.MIRAGE).toColor()
        val expected = StudioGlowProjection.settings(projectAppearance).focusAppearance(projectColor)
        val globalGlow = StudioGlowProjection.settings(before.currents.global.appearance)
        assertNotEquals(globalGlow.intensity.getValue(globalGlow.style), expected.intensity)
        withContext(Dispatchers.EDT) { assertEquals(expected, manager.acceptedFocusSource()) }
    }

    private suspend fun retainGlobalRotationOwner(
        ready: StudioApplicationState.Ready,
        selected: TargetObservation,
        io: CoroutineDispatcher,
    ) {
        val confirmed = checkNotNull(ready.document).runtime.confirmedEntitlement()
        val previous = rotationContext(selected, confirmed, confirmed)
        try {
            withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns null }
            val global = StudioPlatformTargets(ioDispatcher = io).observe(StudioTarget.Global)
            acceptFocus(ready, previous, rotationContext(global, confirmed, confirmed))
        } finally {
            withContext(Dispatchers.EDT) { every { resolveActiveProject() } returns project }
        }
    }

    private suspend fun acceptFocus(
        ready: StudioApplicationState.Ready,
        previous: RotationReadbackContext,
        incoming: RotationReadbackContext,
    ): StudioDocument {
        val submitted = ready.coordinator.submitFocus(previous, incoming, UUID.randomUUID()) { incoming }
        val result = assertIs<Submission.Admitted<ApplyExecution>>(submitted, submitted.toString()).result
        return assertIs<ApplySettlement.Accepted>(result.settlement, result.failure.toString()).document
    }

    private suspend fun enableRotation(
        ready: StudioApplicationState.Ready,
        document: StudioDocument,
        target: TargetObservation? = null,
    ): ApplyExecution =
        submit(ready, document, "glow-rotation", target) { work ->
            val preset = StudioRotationEditing.setMode(work.drafts.single(), AccentRotationMode.PRESET)
            val enabled = StudioRotationEditing.setEnabled(preset, true)
            work.copy(drafts = StudioList(listOf(enabled)))
        }

    private suspend fun prepareRotationRestart(
        ready: StudioApplicationState.Ready,
        document: StudioDocument,
        scenario: Scenario,
    ): StudioDocument {
        if (scenario == Scenario.ROTATION_APPLY) return document
        val execution = enableRotation(ready, document)
        return assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString()).document
    }

    private suspend fun verifyScheduledRotation(
        ready: StudioApplicationState.Ready,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
        entitlement: AtomicReference<LicenseEntitlement>,
        target: TargetObservation?,
    ) = coroutineScope {
        val before = checkNotNull(ready.document)
        val checkpoint = checkNotNull(before.runtime.rotation)
        val deadline = checkNotNull(checkpoint.schedule).deadlineEpochMillis
        val confirmed = entitlement.get()
        if (target == null) entitlement.set(LicenseEntitlement.UNKNOWN)
        val readback = rotationContext(target, entitlement.get(), before.runtime.confirmedEntitlement())
        val nextWake = CompletableDeferred<Unit>()
        val scheduler =
            object : ScheduledThreadPoolExecutor(1) {
                override fun schedule(
                    command: Runnable,
                    delay: Long,
                    unit: TimeUnit,
                ) = super.schedule(command, delay, unit).also { nextWake.complete(Unit) }
            }
        val runtime =
            ready.coordinator.bindRotation(
                StudioRotationBindings(
                    scope = this,
                    clock = { ClockSample(deadline, 0) },
                    scheduler = scheduler,
                    readContext = { readback },
                    reportFault = { nextWake.completeExceptionally(AssertionError(it)) },
                ),
            )
        try {
            runtime.refreshRotation()
            withTimeout(5.seconds) { nextWake.await() }
            assertScheduledStep(before, checkNotNull(ready.document), manager, pane)
        } finally {
            entitlement.set(confirmed)
            runtime.disposeRotation()
            scheduler.shutdownNow()
        }
    }

    private fun rotationContext(
        target: TargetObservation?,
        live: LicenseEntitlement,
        confirmed: LicenseEntitlement,
    ): RotationReadbackContext {
        val availability =
            RotationAvailability(
                entitlement = live,
                effectiveFollowSystem = false,
                variant = AyuVariant.MIRAGE,
                targetValid = true,
                recoveryPending = false,
            )
        return RotationReadbackContext(
            target ?: TargetObservation(StudioTarget.Global, 0, TargetPresence.ACTIVE),
            capabilityRevision = 0,
            availability = RotationAvailabilityObservation(availability, confirmed),
            serviceGeneration = 1,
        )
    }

    private suspend fun verifyRotationRestart(
        openPlatform: (StudioRotationBindings?) -> StudioPlatformApplication,
        before: StudioDocument,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
        scenario: Scenario,
    ) = coroutineScope {
        val entitlement = before.runtime.confirmedEntitlement()
        val readback = rotationContext(null, entitlement, entitlement)
        val startupReadback = AtomicReference(readback.takeUnless { scenario == Scenario.ROTATION_RETRY })
        val nextWake = CompletableDeferred<ScheduledFuture<*>>()
        val scheduler =
            object : ScheduledThreadPoolExecutor(1) {
                override fun schedule(
                    command: Runnable,
                    delay: Long,
                    unit: TimeUnit,
                ) = super.schedule(command, delay, unit).also { nextWake.complete(it) }
            }
        val restarted =
            openPlatform(
                StudioRotationBindings(
                    scope = this,
                    clock = rotationClock(before, scenario),
                    scheduler = scheduler,
                    readContext = startupReadback::get,
                    reportFault = { nextWake.completeExceptionally(AssertionError(it)) },
                ),
            ).studio
        try {
            val ready = assertIs<StudioApplicationState.Ready>(restarted.start())
            if (scenario == Scenario.ROTATION_APPLY) {
                val saved = verifyRotationApply(ready, nextWake)
                restarted.close()
                val reopened = openPlatform(null).studio
                try {
                    val restored = assertIs<StudioApplicationState.Ready>(reopened.start())
                    assertEquals(saved, restored.document)
                } finally {
                    reopened.close()
                }
                return@coroutineScope
            }
            if (scenario == Scenario.ROTATION_RETRY) {
                assertFalse(nextWake.isCompleted)
                startupReadback.set(readback)
                assertSame(ready, restarted.retry())
            }
            val wake =
                kotlin.test.assertNotNull(
                    withTimeoutOrNull(5.seconds) { nextWake.await() },
                    "Studio startup did not arm the next rotation",
                )
            assertSame(ready, restarted.start())
            assertSame(ready, restarted.retry())
            assertScheduledStep(before, checkNotNull(ready.document), manager, pane)

            restarted.close()
            assertTrue(wake.isCancelled)
            assertEquals(StudioApplicationState.Closed, restarted.retry())
        } finally {
            try {
                restarted.close()
            } finally {
                scheduler.shutdownNow()
            }
        }
    }

    private fun rotationClock(
        before: StudioDocument,
        scenario: Scenario,
    ): () -> ClockSample {
        if (scenario == Scenario.ROTATION_APPLY) return { ClockSample(System.currentTimeMillis(), System.nanoTime()) }
        val deadline = checkNotNull(before.runtime.rotation?.schedule).deadlineEpochMillis
        return { ClockSample(deadline, 0) }
    }

    private suspend fun verifyRotationApply(
        ready: StudioApplicationState.Ready,
        nextWake: CompletableDeferred<ScheduledFuture<*>>,
    ): StudioDocument {
        assertFalse(nextWake.isCompleted)
        val enable = enableRotation(ready, checkNotNull(ready.document))
        val enabled = assertIs<ApplySettlement.Accepted>(enable.settlement, enable.failure.toString()).document
        val wake =
            kotlin.test.assertNotNull(
                withTimeoutOrNull(5.seconds) { nextWake.await() },
                "Accepted rotation enable did not arm a wake",
            )
        val disable =
            submit(ready, enabled, "glow-rotation") { work ->
                val draft = StudioRotationEditing.setEnabled(work.drafts.single(), false)
                work.copy(drafts = StudioList(listOf(draft)))
            }
        val disabled = assertIs<ApplySettlement.Accepted>(disable.settlement, disable.failure.toString()).document
        val priorIntent =
            StudioAccentPolicy
                .rotationPreferences(enabled.currents.global.appearance, enabled.shared.systemAccentPolicy)
                .intent
        val savedIntent =
            StudioAccentPolicy
                .rotationPreferences(disabled.currents.global.appearance, disabled.shared.systemAccentPolicy)
                .intent
        assertEquals(priorIntent.copy(enabled = false), savedIntent)
        withTimeout(5.seconds) {
            while (!wake.isCancelled) yield()
        }
        return disabled
    }

    private suspend fun assertScheduledStep(
        before: StudioDocument,
        after: StudioDocument,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
    ) {
        val previous = checkNotNull(before.runtime.rotation)
        val current = checkNotNull(after.runtime.rotation)
        val color = AccentHex.unsafeOf(checkNotNull(current.output).hex).toColor()
        assertEquals(previous.successfulStepSerial + 1, current.successfulStepSerial)
        assertEquals(before.currents, after.currents)
        withContext(Dispatchers.EDT) {
            kotlin.test.assertEquals(
                expected = color,
                actual = UIManager.getColor("Button.default.startBackground"),
            )
            assertEquals(color, pane.captureAppearance().color)
            assertEquals(color, manager.acceptedFocusSource()?.color)
        }
    }

    private suspend fun applyProjectSyntax(
        ready: StudioApplicationState.Ready,
        selected: TargetObservation,
    ) {
        val before = checkNotNull(ready.document)
        val execution =
            submit(ready, before, "project-syntax", selected) { work ->
                val preset = StudioSyntaxEdit.Preset(SyntaxPreset.CUSTOM)
                val custom = StudioSyntaxEditing.edit(work.drafts.single(), preset)
                val style = StudioSyntaxEdit.Style("Kotlin", PrimitiveCategory.KEYWORD, FontStyleOverride.BOLD)
                val draft = StudioSyntaxEditing.edit(custom, style)
                work.copy(drafts = StudioList(listOf(draft)))
            }
        val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString()).document
        assertEquals(before.currents.global, accepted.currents.global)
        withContext(Dispatchers.EDT) {
            assertEquals(Font.BOLD, projectSyntaxFont())
        }
    }

    private fun projectSyntaxFont(): Int? =
        SyntaxIntensityService.getInstance().replacementFontType("Kotlin", PrimitiveCategory.KEYWORD)

    private suspend fun verifyProjectRestart(
        openApplication: () -> StudioApplication,
        selected: TargetObservation,
        saved: StudioDocument,
        manager: GlowOverlayManager,
    ) {
        val global = StudioGlowProjection.settings(saved.currents.global.appearance)
        val settings = checkNotNull(StudioLegacyProjection.project(saved, selected.target)).settings.glowSettings()
        val projectIntensity = settings.intensity.getValue(settings.style)
        val pane =
            withContext(Dispatchers.EDT) {
                val globalSyntax = StudioSyntaxProjection.config(saved.currents.global.appearance)
                SyntaxIntensityService.getInstance().publishAcceptedFontStyles(globalSyntax, isLicensed = true)
                assertNull(projectSyntaxFont())
                manager.acceptedGlowSource = { GlowRuntimeInput(global, externalAllowed = false) { true } }
                manager.acceptedFocusSource = { null }
                mountPane(global, manager).also { assertNotEquals(projectIntensity, it.captureAppearance().intensity) }
            }
        val application = openApplication()
        try {
            val reopened = assertIs<StudioApplicationState.Ready>(application.start())
            assertEquals(saved.currents, checkNotNull(reopened.document).currents)
            withContext(Dispatchers.EDT) {
                assertEquals(Font.BOLD, projectSyntaxFont())
                assertEquals(settings, manager.acceptedGlowSource()?.settings)
                assertEquals(projectIntensity, manager.acceptedFocusSource()?.intensity)
                assertNotNull(pane.parent)
                assertEquals(projectIntensity, pane.captureAppearance().intensity)
            }
        } finally {
            try {
                application.close()
            } finally {
                withContext(Dispatchers.EDT) { unmountPane(manager, pane) }
            }
        }
    }

    private suspend fun verifySharedGlowReachesPeer(
        saved: StudioDocument,
        activeTarget: StudioTarget,
        io: CoroutineDispatcher,
    ) {
        val peer = mockk<Project>(relaxed = true)
        val peerManager = GlowOverlayManager(peer)
        Disposer.register(testRootDisposable, peerManager)
        every { peer.basePath } returns "/studio-glow-peer"
        every { peer.getServiceIfCreated(GlowOverlayManager::class.java) } returns peerManager
        every { peer.getService(GlowOverlayManager::class.java) } returns peerManager
        val targets = StudioPlatformTargets(ioDispatcher = io, openProjects = { listOf(project, peer) })
        val active = targets.observe(activeTarget)
        val session = checkNotNull(StudioSessionRecords.current(saved, activeTarget, "shared-glow", DraftId("edit")))
        val edit = StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_GLOW, enabled = true)
        val availability = StudioPluginsEditing.edits(saved.shared.plugins, edit)
        val peerPath = withContext(io) { checkNotNull(AccentResolver.projectKey(peer)) }
        val peerKey = StudioProjectKey(peerPath)
        val peerTarget = StudioTarget.Project(peerKey)
        val peerCurrent = StudioProjectRecord(peerKey, "Peer", saved.currents.global)
        val currents = saved.currents.copy(projects = StudioList(saved.currents.projects + peerCurrent))
        val opened = saved.copy(currents = currents)
        val pin = AccentHex.unsafeOf("#95E6CB")
        val mapping = StudioOverrideEdit.Put(StudioPinKind.PROJECT, peerPath, pin)
        val mappingIntents = StudioOverrideEdits.edit(saved.shared.mappings, StudioList(emptyList()), mapping)
        val accent = StudioPlatformAccent(targets, io, publishBracketScope = {}) { LicenseEntitlement.LICENSED }

        fun planShared(intents: StudioList<SharedIntent>): AcceptancePlan.Commit {
            val request = ApplyRequest(session.copy(work = session.work.copy(shared = intents)), active.generation)
            val context = ApplyContext(AcceptanceObservation(AuthorityStatus.READY, active), StudioList(emptyList()))
            val effects = EffectObservation(capabilityRevision = 0)
            val plan =
                assertIs<AcceptancePlan.Commit>(
                    StudioAcceptancePlanner.plan(request, opened, context, effects, UUID.randomUUID()),
                )
            assertTrue(plan.glowSelection(peerTarget).fields.isEmpty())
            return plan
        }

        suspend fun capture(plan: AcceptancePlan.Commit): StudioGlowApplyLease.Target =
            withContext(Dispatchers.EDT) {
                observeGlowTargets(plan, targets, accent) { LicenseEntitlement.LICENSED }
            }.single { it.manager === peerManager }

        val availabilityTarget = capture(planShared(availability))
        assertEquals(StudioGlowApplyLease.Scope.PANES_AND_FOCUS, availabilityTarget.scope)
        assertEquals(peerTarget, availabilityTarget.paneOwner)
        assertEquals(activeTarget, availabilityTarget.focusOwner)
        val mappingPlan = planShared(mappingIntents)
        val mappingTarget = capture(mappingPlan)
        assertEquals(StudioGlowApplyLease.Scope.PANES_AND_FOCUS, mappingTarget.scope)
        assertEquals(pin.toColor(), mappingTarget.accents.pane)
        val entitlement = AtomicReference(LicenseEntitlement.LICENSED)
        val leases =
            StudioApplyLeases({ glowLease(Scenario.ACCEPT, entitlement) { true } }, { _, _ -> null })
                .withPlatformGlowEffects(targets, accent, entitlement::get)
        verifyPeerPalettePublication(opened, mappingPlan, leases, peer, pin)
    }

    private suspend fun verifyPeerPalettePublication(
        opened: StudioDocument,
        plan: AcceptancePlan.Commit,
        leases: StudioApplyLeases,
        peer: Project,
        pin: AccentHex,
    ) {
        val mirage = AccentContext.Ayu(AyuVariant.MIRAGE)

        withContext(Dispatchers.EDT) {
            val peerManager = GlowOverlayManager.getInstance(peer)
            val hold = peerManager.holdUpdates()
            every { AyuVariant.detect() } returns null
            try {
                leases.restoreAccepted(opened, plan.target)
                assertNull(peerManager.acceptedFocusSource())
                every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                assertNotNull(peerManager.acceptedFocusSource())
                val before = checkNotNull(peerManager.acceptedGlowSource())
                assertNotEquals(pin, before.accent?.invoke(mirage))

                leases.acquire(plan).release(plan.document)

                val accepted = checkNotNull(peerManager.acceptedGlowSource())
                assertEquals(pin, accepted.accent?.invoke(mirage))
                assertEquals(before.settings, accepted.settings)
                assertNotEquals(pin.toColor(), peerManager.acceptedFocusSource()?.color)

                every { resolveActiveProject() } returns peer

                assertEquals(pin.toColor(), peerManager.acceptedFocusSource()?.color)
                assertEquals(pin.toColor(), GlowOverlayManager.getInstance(project).acceptedFocusSource()?.color)
            } finally {
                every { resolveActiveProject() } returns project
                every { AyuVariant.detect() } returns AyuVariant.MIRAGE
                hold.release()
            }
        }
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
        val accent = AccentHex.unsafeOf("#FF55AD")
        val button = "Button.default.startBackground"
        val previousAccent = withContext(Dispatchers.EDT) { UIManager.getColor(button) }
        val result =
            submit(ready, document, "global") { work ->
                val glow = StudioGlowEditing.edit(work.drafts.single(), edit)
                val draft = StudioAccentEditing.choose(glow, AyuVariant.MIRAGE, accent)
                work.copy(drafts = StudioList(listOf(draft)))
            }
        val accepted = assertIs<ApplySettlement.Accepted>(result.settlement, result.failure.toString())
        assertEquals(document.currents.projects, accepted.document.currents.projects)
        withContext(Dispatchers.EDT) {
            kotlin.test.assertEquals(expected = previousAccent, actual = UIManager.getColor(button))
            assertNotNull(pane.parent)
            assertEquals(projectIntensity, pane.captureAppearance().intensity)
        }
    }

    private suspend fun verifyConfirmedLoss(
        platform: StudioPlatformApplication,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
    ) {
        val before = checkNotNull(platform.studio.confirmedDocument())
        val loss = unlicensedObservation()
        assertEquals(Submission.NoChanges, platform.refreshEntitlement { loss.copy(rawLicense = null) })
        assertEquals(before, platform.studio.confirmedDocument())

        val execution = assertIs<Submission.Admitted<ApplyExecution>>(platform.refreshEntitlement { loss }).result
        val accepted = assertIs<ApplySettlement.Accepted>(execution.settlement, execution.failure.toString())
        assertEquals(LicenseEntitlement.UNLICENSED, accepted.document.runtime.confirmedEntitlement())
        assertEquals(before.currents, accepted.document.currents)
        assertEquals(before.shared, accepted.document.shared)
        withContext(Dispatchers.EDT) {
            assertFalse(checkNotNull(manager.acceptedGlowSource()).isLicensed())
            assertNull(pane.parent)
        }

        val renewal = loss.copy(rawLicense = true, observedAtMs = loss.observedAtMs + 1)
        val refreshed = assertIs<Submission.Admitted<ApplyExecution>>(platform.refreshEntitlement { renewal }).result
        val restored = assertIs<ApplySettlement.Accepted>(refreshed.settlement, refreshed.failure.toString()).document
        val settings = checkNotNull(StudioLegacyProjection.project(restored, StudioTarget.Global)).settings
        assertEquals(LicenseEntitlement.LICENSED, restored.runtime.confirmedEntitlement())
        assertEquals(before.currents, restored.currents)
        assertEquals(before.shared, restored.shared)
        assertFalse(settings.premiumOnboardingShown)
        assertFalse(settings.proDefaultsApplied)
        assertTrue(settings.trialExpiredNotified)
        withContext(Dispatchers.EDT) {
            val glow = checkNotNull(manager.acceptedGlowSource())
            assertTrue(glow.isLicensed())
            assertTrue(glow.settings.enabled)
        }
    }

    private suspend fun verifyInterruptedLoss(
        platform: StudioPlatformApplication,
        reopen: () -> StudioPlatformApplication,
        manager: GlowOverlayManager,
    ) {
        val unsupported =
            EffectOwner.entries.filter { it != EffectOwner.GLOW }.map {
                EffectLimitation(it, LimitationReason.UNSUPPORTED_PLATFORM)
            }
        val loss = unlicensedObservation(StudioList(unsupported))
        val execution = assertIs<Submission.Admitted<ApplyExecution>>(platform.refreshEntitlement { loss }).result
        val pending = assertIs<ApplySettlement.AcceptedCleanupPending>(execution.settlement)
        assertIs<SettlementProblem.Release>(pending.problem)
        assertEquals(LicenseEntitlement.UNLICENSED, pending.document.runtime.confirmedEntitlement())
        platform.studio.close()

        val restarted = reopen().studio
        try {
            val state = assertIs<StudioApplicationState.Ready>(restarted.start())
            val saved = checkNotNull(state.document)
            assertEquals(LicenseEntitlement.UNLICENSED, saved.runtime.confirmedEntitlement())
            withContext(Dispatchers.EDT) {
                val output = checkNotNull(manager.acceptedGlowSource())
                assertTrue(output.settings.enabled)
                assertFalse("Recovery published Glow from a stale license observation", output.isLicensed())
            }
        } finally {
            restarted.close()
        }
    }

    private fun unlicensedObservation(
        limitations: StudioList<EffectLimitation> = StudioList(emptyList()),
    ): StudioEntitlementObservation =
        StudioEntitlementObservation(
            TargetObservation(StudioTarget.Global, 0, TargetPresence.ACTIVE),
            capabilityRevision = 0,
            rawLicense = false,
            observedAtMs = 200_000_000,
            limitations = limitations,
        )

    private suspend fun verifyExternalGlowDisable(
        ready: StudioApplicationState.Ready,
        manager: GlowOverlayManager,
        pane: GlowGlassPane,
        hiddenDuringApply: AtomicBoolean?,
        target: TargetObservation?,
    ) {
        val nativeFocus = withContext(Dispatchers.EDT) { checkNotNull(manager.acceptedFocusSource()) }
        every { AyuVariant.detect() } returns null
        val (appearance, parent, settings) =
            withContext(Dispatchers.EDT) {
                manager.updateGlow()
                assertTrue(checkNotNull(manager.acceptedFocusSource()).enabled)
                Triple(pane.captureAppearance(), pane.parent, checkNotNull(manager.acceptedGlowSource()).settings)
            }
        val document = checkNotNull(ready.document)
        val edit = StudioPluginsEdit.Toggle(StudioPluginsToggle.EXTERNAL_GLOW, false)
        val intents = StudioPluginsEditing.edits(document.shared.plugins, edit)
        if (hiddenDuringApply != null) {
            val interrupted = submit(ready, document, "plugins", target) { it.copy(shared = intents) }
            assertIs<ApplySettlement.NotAccepted>(interrupted.settlement, interrupted.failure.toString())
            assertTrue(hiddenDuringApply.get())
            val restored = checkNotNull(ready.document)
            assertEquals(document.currents, restored.currents)
            assertEquals(document.shared.plugins, restored.shared.plugins)
            withContext(Dispatchers.EDT) {
                val source = checkNotNull(manager.acceptedGlowSource())
                assertTrue(source.externalAllowed)
                assertEquals(settings, source.settings)
                assertSame(parent, pane.parent)
                assertEquals(appearance, pane.captureAppearance())
            }
        }
        val result = submit(ready, checkNotNull(ready.document), "plugins", target) { it.copy(shared = intents) }
        val accepted = assertIs<ApplySettlement.Accepted>(result.settlement, result.failure.toString())
        assertEquals(document.currents, accepted.document.currents)
        withContext(Dispatchers.EDT) {
            val source = checkNotNull(manager.acceptedGlowSource())
            assertFalse(source.externalAllowed)
            assertEquals(settings, source.settings)
            assertFalse(checkNotNull(manager.acceptedFocusSource()).enabled)
            manager.updateGlow()
            assertNull(pane.parent)
        }

        every { AyuVariant.detect() } returns AyuVariant.MIRAGE
        withContext(Dispatchers.EDT) {
            manager.updateGlow()
            val focus = checkNotNull(manager.acceptedFocusSource())
            assertEquals(nativeFocus, focus)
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
        val session =
            document.sessions.singleOrNull { it.id == sessionId && it.target == scope }
                ?: checkNotNull(StudioSessionRecords.current(document, scope, sessionId, DraftId("edit")))
        val edited = session.copy(generation = session.generation + 1, work = edit(session.work))
        val request = ApplyRequest(edited, targetGeneration = target?.generation ?: 0)
        val submitted = ready.coordinator.submit(request, UUID.randomUUID())
        return assertIs<Submission.Admitted<ApplyExecution>>(submitted, submitted.toString()).result
    }

    private fun glowLease(
        scenario: Scenario,
        entitlement: AtomicReference<LicenseEntitlement>,
        beforePublication: () -> Unit = {},
        confirm: suspend () -> Boolean,
    ): StudioApplyLease =
        object : StudioApplyLease {
            private var qualified = true

            override suspend fun qualifies() = qualified

            override fun qualifiesPublication(): Boolean {
                beforePublication()
                return true
            }

            override suspend fun capture(owner: EffectOwner) = null

            override suspend fun settledRuntime(candidate: StudioDocument) =
                candidate.runtime.also {
                    qualified = scenario != Scenario.INTERRUPT && confirm()
                    if (scenario == Scenario.LOSE_LICENSE) entitlement.set(LicenseEntitlement.UNLICENSED)
                }

            override suspend fun release(accepted: StudioDocument?) {
                check(accepted == null || scenario != Scenario.RESTART_CONFIRMED_LOSS) {
                    "Interrupted after the entitlement commit"
                }
            }
        }
}
