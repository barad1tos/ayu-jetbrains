package dev.ayuislands.integration

import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.JDOMUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.IdeFrame
import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.LoggedErrorProcessor
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.util.xmlb.XmlSerializer
import dev.ayuislands.AyuPlugin
import dev.ayuislands.StartupLicenseHandler
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.onboarding.FreeOnboardingVirtualFile
import dev.ayuislands.onboarding.OnboardingOrchestrator
import dev.ayuislands.onboarding.OnboardingSchedulerService
import dev.ayuislands.onboarding.OnboardingVirtualFile
import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.settings.SettingsBadges
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.StudioPlatformApplication
import dev.ayuislands.studio.StudioPlatformStorage
import dev.ayuislands.studio.createStudioPlatformApplication
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioEntitlementObservation
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.whatsnew.WhatsNewOrchestrator
import dev.ayuislands.whatsnew.WhatsNewVirtualFile
import io.mockk.CapturingSlot
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OnboardingSchedulingTest {
    @get:Rule
    val applicationRule = ApplicationRule()

    @get:Rule
    val config = TemporaryFolder()

    private val dispatcher = QueuedDispatcher()
    private val lifetime = SupervisorJob()
    private val failures = ConcurrentLinkedQueue<Throwable>()
    private val exceptionHandler = CoroutineExceptionHandler { _, failure -> failures.add(failure) }
    private val scope = CoroutineScope(lifetime + dispatcher + exceptionHandler)
    private var state = AyuIslandsState()
    private val target = mockk<Project>()
    private val editors = mockk<FileEditorManager>()
    private var isDisposed = false
    private var activeProject: Project? = target
    private val openedFiles = mutableListOf<VirtualFile>()

    @Before
    fun setUp() {
        OnboardingOrchestrator.gate.resetForTesting()
        val scheduler = mockk<OnboardingSchedulerService>()
        every { scheduler.scope() } returns scope
        every { scheduler.canShowUi } returns true
        every { target.getService(OnboardingSchedulerService::class.java) } returns scheduler
        every { target.getService(FileEditorManager::class.java) } returns editors
        every { target.isDisposed } answers { isDisposed }
        every { target.name } returns "onboarding-project"
        val frame = mockk<IdeFrame>()
        every { frame.project } answers { activeProject }
        val focusManager = mockk<IdeFocusManager>()
        every { focusManager.lastFocusedFrame } returns frame
        mockkStatic(IdeFocusManager::class)
        every { IdeFocusManager.getGlobalInstance() } returns focusManager
        allowOpening()
    }

    @After
    fun tearDown() {
        try {
            lifetime.cancel()
            drain()
        } finally {
            OnboardingOrchestrator.gate.resetForTesting()
            unmockkAll()
        }
    }

    @Test
    fun `closing a project before dispatch does not request its scheduler`() {
        isDisposed = true
        schedule()
        schedulePremiumWizard()

        verify(exactly = 0) { target.getService(OnboardingSchedulerService::class.java) }
        assertTrue(lifetime.children.none())
    }

    @Test
    fun `headless startup leaves both wizards available for the next interactive visit`() {
        val headlessScheduler = OnboardingSchedulerService(target, scope)
        every { target.getService(OnboardingSchedulerService::class.java) } returns headlessScheduler
        schedule()
        schedulePremiumWizard()
        assertTrue(lifetime.children.none())
        drain()

        assertTrue(openedFiles.isEmpty())
        assertFalse(state.freeOnboardingShown)
        assertFalse(state.premiumOnboardingShown)
        verify(exactly = 0) { editors.openFile(any(), any<Boolean>()) }
    }

    @Test
    fun `successful opening marks the free wizard once after the editor opens`() {
        state.premiumOnboardingShown = true
        state.glowEnabled = false

        schedule()
        schedule()
        assertFalse(state.freeOnboardingShown)
        assertTrue(openedFiles.isEmpty())
        drain()

        assertTrue(state.freeOnboardingShown)
        assertIs<FreeOnboardingVirtualFile>(openedFiles.single())
        assertTrue(state.premiumOnboardingShown)
        assertFalse(state.glowEnabled)
    }

    @Test
    fun `failed opening preserves unseen state and allows a later retry`() {
        val failure = IllegalStateException("editor subsystem not ready")
        every { editors.openFile(any(), true) } throws failure
        schedule()

        val logged = LoggedErrorProcessor.executeAndReturnLoggedError { drain() }

        assertSame(failure, logged)
        assertFalse(state.freeOnboardingShown)
        allowOpening()
        schedule()
        drain()
        assertTrue(state.freeOnboardingShown)
        assertIs<FreeOnboardingVirtualFile>(openedFiles.single())
    }

    @Test
    fun `opening without an editor leaves the wizard unseen and releases the claim`() {
        every { editors.openFile(any(), true) } returns emptyArray()
        schedule()

        val failure =
            LoggedErrorProcessor.executeAndReturnLoggedError {
                drain()
                assertFalse(state.freeOnboardingShown, "An empty editor result must not mark the wizard as shown")
            }

        assertIs<IllegalStateException>(failure)
        allowOpening()
        schedule()
        drain()
        assertTrue(state.freeOnboardingShown)
        assertIs<FreeOnboardingVirtualFile>(openedFiles.single())
    }

    @Test
    fun `Studio stays quiet on first install and shows the patch alert once after an update`() {
        val descriptor = mockk<IdeaPluginDescriptor>()
        every { descriptor.version } returns "2.8.8"
        mockkObject(AyuPlugin)
        every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns descriptor
        val notification = mockk<Notification>(relaxed = true)
        val group = mockk<NotificationGroup>()
        val groups = mockk<NotificationGroupManager>()
        mockkStatic(NotificationGroupManager::class)
        every { NotificationGroupManager.getInstance() } returns groups
        every { groups.getNotificationGroup("Ayu Islands") } returns group
        every {
            group.createNotification(
                "Ayu Islands updated to 2.8.9",
                any<String>(),
                NotificationType.INFORMATION,
            )
        } answers
            {
                assertTrue(SwingUtilities.isEventDispatchThread())
                notification
            }

        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val platform = platformApplication(io, config.newFolder().toPath())
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    platform.showIfUpdated(target, scope)
                    val first = assertNotNull(ready.document)
                    val installed = assertNotNull(StudioLegacyProjection.project(first, StudioTarget.Global)).settings
                    assertEquals("2.8.8", installed.lastSeenVersion)
                    assertEquals(
                        SettingsBadges.studioRegistry.map { it.id }.toSet(),
                        installed.acknowledgedSettingsBadges,
                    )
                    verify(exactly = 0) { notification.notify(target) }

                    every { descriptor.version } returns "2.8.9"
                    platform.showIfUpdated(target, scope)
                    val updated = assertNotNull(ready.document)
                    assertEquals(
                        "2.8.9",
                        StudioLegacyProjection.project(updated, StudioTarget.Global)?.settings?.lastSeenVersion,
                    )
                    platform.showIfUpdated(target, scope)
                    assertEquals(updated, ready.document)
                    verify(exactly = 1) { notification.notify(target) }
                    assertTrue(openedFiles.isEmpty())
                } finally {
                    platform.studio.close()
                }
            }
        }
    }

    @Test
    fun `Studio trial warnings preserve the seven and three day progression`() {
        mockkObject(LicenseChecker)
        val shown = recordTrialWarnings()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val platform = platformApplication(io, config.newFolder().toPath())
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    val before = assertNotNull(ready.document)
                    every { LicenseChecker.getTrialDaysRemaining() } returns 7L
                    platform.showTrialExpiryWarning(LicenseEntitlement.UNKNOWN, target)
                    assertEquals(before, ready.document)
                    assertTrue(shown.isEmpty())

                    every { LicenseChecker.getTrialDaysRemaining() } returns 8L
                    platform.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                    assertEquals(before, ready.document)
                    assertTrue(shown.isEmpty())

                    every { LicenseChecker.getTrialDaysRemaining() } returns 7L
                    platform.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                    val first = assertNotNull(ready.document)
                    assertTrialMarkerEdit(before, first, setOf("trialExpiryWarningShown"))

                    every { LicenseChecker.getTrialDaysRemaining() } returns 4L
                    platform.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                    assertEquals(first, ready.document)

                    every { LicenseChecker.getTrialDaysRemaining() } returns 3L
                    platform.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                    val second = assertNotNull(ready.document)
                    assertTrialMarkerEdit(first, second, setOf("trialExpiry3DayWarningShown"))
                    platform.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                    assertEquals(second, ready.document)
                    assertEquals(
                        listOf("Ayu Islands trial: 7 days remaining", "Ayu Islands trial: 3 days remaining"),
                        shown,
                    )
                    assertFalse(state.trialExpiryWarningShown)
                    assertFalse(state.trialExpiry3DayWarningShown)
                } finally {
                    platform.studio.close()
                }
            }
        }
    }

    @Test
    fun `Studio trial warnings retry a blocked late arrival and persist both markers together`() {
        mockkObject(LicenseChecker)
        every { LicenseChecker.getTrialDaysRemaining() } returns 2L
        val shown = recordTrialWarnings(notificationTarget = null)
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val directory = config.newFolder().toPath()
                val source =
                    """
                    <application>
                      <component name="AyuIslandsSettings">
                        <option name="settingsSelectedTab" value="3" />
                        <option name="trialExpiryWarningShown" value="false" />
                        <option name="trialExpiry3DayWarningShown" value="false" />
                      </component>
                    </application>
                    """.trimIndent()
                val legacy =
                    withContext(io) {
                        val options = Files.createDirectory(directory.resolve("options"))
                        Files.writeString(options.resolve("ayuIslands.xml"), source)
                    }
                val platform = platformApplication(io, directory)
                val accepted =
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                        val before = assertNotNull(ready.document)
                        val imported =
                            assertNotNull(StudioLegacyProjection.project(before, StudioTarget.Global)).settings
                        assertEquals(3, imported.settingsSelectedTab)
                        val journal = directory.resolve("ayu-islands/studio/pending.xml")
                        withContext(io) { Files.createDirectory(journal) }
                        platform.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                        assertEquals(before, ready.document)
                        assertTrue(shown.isEmpty())

                        withContext(io) { Files.delete(journal) }
                        every { target.isDisposed } returnsMany listOf(false, true)
                        platform.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                        every { target.isDisposed } returns false
                        val after = assertNotNull(ready.document)
                        assertTrialMarkerEdit(
                            before,
                            after,
                            setOf("trialExpiryWarningShown", "trialExpiry3DayWarningShown"),
                        )
                        assertEquals(listOf("Ayu Islands trial: 2 days remaining"), shown)
                        after
                    } finally {
                        platform.studio.close()
                    }
                val restarted = platformApplication(io, directory)
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(restarted.studio.start())
                    assertEquals(accepted, ready.document)
                    restarted.showTrialExpiryWarning(LicenseEntitlement.LICENSED, target)
                    assertEquals(accepted, ready.document)
                    assertEquals(listOf("Ayu Islands trial: 2 days remaining"), shown)
                    assertFalse(state.trialExpiryWarningShown)
                    assertFalse(state.trialExpiry3DayWarningShown)
                    assertEquals(source, withContext(io) { Files.readString(legacy) })
                } finally {
                    restarted.studio.close()
                }
            }
        }
    }

    @Test
    fun `Studio trial end acknowledges successful delivery and retries the marker without a second notice`() {
        val title = slot<String>()
        val notification = trialNotification(title)
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val directory = config.newFolder().toPath()
                val platform = platformApplication(io, directory)
                var delivered = 0
                val accepted =
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                        val before = assertNotNull(ready.document)
                        platform.showTrialEndNotice(target) { LicenseEntitlement.UNKNOWN }
                        platform.showTrialEndNotice(target) { LicenseEntitlement.LICENSED }
                        every { target.isDisposed } returns true
                        platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                        every { target.isDisposed } returnsMany listOf(false, true)
                        platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                        every { target.isDisposed } answers { isDisposed }
                        verify(exactly = 0) { notification.notify(target) }
                        assertEquals(before, ready.document)

                        every { notification.notify(target) } throws IllegalStateException("Notification failed")
                        assertFailsWith<IllegalStateException> {
                            platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                        }
                        assertEquals(before, ready.document)
                        assertFalse(state.trialExpiredNotified)

                        every { notification.notify(target) } answers {
                            assertTrue(SwingUtilities.isEventDispatchThread())
                            assertEquals(before, ready.document)
                            assertEquals("Ayu Islands trial ended", title.captured)
                            delivered += 1
                        }
                        val journal = directory.resolve("ayu-islands/studio/pending.xml")
                        withContext(io) { Files.createDirectory(journal) }
                        assertFalse(platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED })
                        assertEquals(1, delivered)
                        assertEquals(before, ready.document)

                        withContext(io) { Files.delete(journal) }
                        assertTrue(platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED })
                        val after = assertNotNull(ready.document)
                        assertTrialMarkerEdit(before, after, setOf("trialExpiredNotified"))
                        platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                        assertEquals(1, delivered)
                        assertEquals(after, ready.document)
                        after
                    } finally {
                        platform.studio.close()
                    }
                val restarted = platformApplication(io, directory)
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(restarted.studio.start())
                    assertEquals(accepted, ready.document)
                    restarted.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                    assertEquals(1, delivered)
                    assertEquals(accepted, ready.document)
                    assertFalse(state.trialExpiredNotified)
                } finally {
                    restarted.studio.close()
                }
            }
        }
    }

    @Test
    fun `accepted live renewal retires an undurable trial end acknowledgement`() {
        val notification = trialNotification(slot())
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val directory = config.newFolder().toPath()
                withContext(io) {
                    val options = Files.createDirectory(directory.resolve("options"))
                    Files.writeString(
                        options.resolve("ayuIslands.xml"),
                        """
                        <application>
                          <component name="AyuIslandsSettings">
                            <option name="everBeenPro" value="true" />
                            <option name="workspaceDefaultsApplied" value="true" />
                            <option name="glowShape" value="WAVEFORM" />
                            <option name="projectPanelWidthMode" value="FIXED" />
                            <option name="premiumOnboardingShown" value="true" />
                          </component>
                        </application>
                        """.trimIndent(),
                    )
                }
                val platform = platformApplication(io, directory)
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    val initial = assertNotNull(ready.document)
                    assertIs<Submission.Admitted<StudioDocument>>(ready.entitlement.record(false, 100))
                    val journal = directory.resolve("ayu-islands/studio/pending.xml")
                    withContext(io) { Files.createDirectory(journal) }
                    platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                    verify(exactly = 1) { notification.notify(target) }
                    withContext(io) { Files.delete(journal) }

                    assertIs<Submission.Admitted<StudioDocument>>(ready.entitlement.record(true, 200))
                    val startup =
                        StudioEntitlementObservation(
                            TargetObservation(StudioTarget.Global, 0, TargetPresence.ACTIVE),
                            capabilityRevision = 1,
                            rawLicense = true,
                            observedAtMs = 200,
                            limitations = StudioList(emptyList()),
                        )
                    assertEquals(
                        Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED),
                        platform.refreshEntitlement(initializeLicensedStartup = true) {
                            startup.copy(rawLicense = null)
                        },
                    )
                    withContext(io) { Files.createDirectory(journal) }
                    val rejected = platform.refreshEntitlement(initializeLicensedStartup = true) { startup }
                    assertFalse(rejected is Submission.Admitted)
                    platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                    verify(exactly = 1) { notification.notify(target) }
                    withContext(io) { Files.delete(journal) }

                    assertIs<Submission.Admitted<*>>(platform.refreshEntitlement { startup.copy(observedAtMs = 201) })
                    assertIs<Submission.Admitted<StudioDocument>>(ready.entitlement.record(false, 200_000_000))
                    platform.showTrialEndNotice(target) { LicenseEntitlement.UNLICENSED }
                    verify(exactly = 2) { notification.notify(target) }

                    val laterRenewal = startup.copy(observedAtMs = 200_000_100)
                    assertIs<Submission.Admitted<StudioDocument>>(
                        ready.entitlement.record(true, laterRenewal.observedAtMs),
                    )
                    assertIs<Submission.Admitted<*>>(
                        platform.refreshEntitlement(initializeLicensedStartup = true) { laterRenewal },
                    )
                    val accepted = assertNotNull(ready.document)
                    val settings = assertNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global)).settings
                    assertFalse(settings.trialExpiredNotified)
                    assertFalse(settings.premiumOnboardingShown)
                    with(initial) {
                        assertEquals(currents, accepted.currents)
                        assertEquals(shared, accepted.shared)
                        assertEquals(catalog, accepted.catalog)
                        assertEquals(sessions, accepted.sessions)
                    }
                } finally {
                    platform.studio.close()
                }
            }
        }
    }

    private fun trialNotification(title: CapturingSlot<String>): Notification {
        val notification = mockk<Notification>(relaxed = true)
        every { notification.addAction(any()) } returns notification
        val group = mockk<NotificationGroup>()
        every {
            group.createNotification(capture(title), any<String>(), NotificationType.INFORMATION)
        } returns notification
        val groups = mockk<NotificationGroupManager>()
        every { groups.getNotificationGroup("Ayu Islands") } returns group
        mockkStatic(NotificationGroupManager::class)
        every { NotificationGroupManager.getInstance() } returns groups
        return notification
    }

    private fun recordTrialWarnings(notificationTarget: Project? = target): List<String> {
        val shown = mutableListOf<String>()
        val title = slot<String>()
        val notification = trialNotification(title)
        every { notification.notify(notificationTarget) } answers {
            assertTrue(SwingUtilities.isEventDispatchThread())
            shown += title.captured
        }
        return shown
    }

    private fun changedUiFields(
        before: StudioDocument,
        after: StudioDocument,
    ): List<StudioField> {
        val priorRecords = before.auxiliary.ui.records
        val currentRecords = after.auxiliary.ui.records
        assertEquals(priorRecords.map { it.key }, currentRecords.map { it.key })
        return currentRecords.zip(priorRecords) { current, prior -> current.takeIf { it != prior } }.filterNotNull()
    }

    private fun assertTrialMarkerEdit(
        before: StudioDocument,
        after: StudioDocument,
        fields: Set<String>,
    ) {
        assertEquals(before.header.revision + 1, after.header.revision)
        val changed = changedUiFields(before, after)
        assertEquals(fields, changed.map { it.key.name }.toSet())
        assertTrue(changed.all { it.value == RawValue.BooleanValue(true) })
        assertEquals(
            before,
            after.copy(header = before.header, auxiliary = after.auxiliary.copy(ui = before.auxiliary.ui)),
        )
    }

    @Test
    fun `Studio confirms the installed version and badge expiry before offering What's New`() {
        val gate = WhatsNewOrchestrator.gate
        gate.resetForTesting()
        every { editors.openFiles } returns emptyArray()
        mockkObject(AyuPlugin)
        every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns
            mockk<IdeaPluginDescriptor> { every { version } returns "2.6.0-SNAPSHOT" }
        try {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    verifyStudioUpdate(io)
                }
            }
        } finally {
            gate.resetForTesting()
        }
    }

    private suspend fun verifyStudioUpdate(io: CoroutineDispatcher) {
        val directory = config.newFolder().toPath()
        val source =
            """
            <application>
              <component name="AyuIslandsSettings">
                <option name="lastSeenVersion" value="2.5.0" />
                <option name="lastWhatsNewShownVersion" value="2.5.0-SNAPSHOT" />
                <option name="settingsBadgesExpireAtMs" value="1" />
                <option name="settingsSelectedTab" value="3" />
              </component>
            </application>
            """.trimIndent()
        val legacy =
            withContext(io) {
                val options = Files.createDirectory(directory.resolve("options"))
                Files.writeString(options.resolve("ayuIslands.xml"), source)
            }
        val platform = platformApplication(io, directory)
        val accepted =
            try {
                val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                val before = assertNotNull(ready.document)
                val journalPath = directory.resolve("ayu-islands/studio/pending.xml")
                withContext(io) { Files.createDirectory(journalPath) }
                platform.showIfUpdated(target, scope)
                drain()
                assertEquals(before, ready.document)
                assertTrue(openedFiles.isEmpty())

                withContext(io) { Files.delete(journalPath) }
                platform.showIfUpdated(target, scope)
                val after = assertNotNull(ready.document)
                val updated = assertNotNull(StudioLegacyProjection.project(after, StudioTarget.Global)).settings
                assertEquals(before.header.revision + 1, after.header.revision)
                assertEquals("2.6.0-SNAPSHOT", updated.lastSeenVersion)
                assertEquals("2.5.0-SNAPSHOT", updated.lastWhatsNewShownVersion)
                assertEquals(0L, updated.settingsBadgesExpireAtMs)
                val legacyBadgeIds = SettingsBadges.registry.map { it.id }.toSet()
                val newBadgeIds = SettingsBadges.studioRegistry.map { it.id }.toSet() - legacyBadgeIds
                assertEquals(legacyBadgeIds, updated.acknowledgedSettingsBadges)
                assertEquals(newBadgeIds, updated.settingsBadgeDeadlines.keys)
                assertTrue(updated.settingsBadgeDeadlines.values.all { it.toLong() > 1L })
                val expected =
                    before.copy(
                        header = after.header,
                        auxiliary = before.auxiliary.copy(ui = after.auxiliary.ui),
                    )
                assertEquals(expected, after)
                val changedFields = changedUiFields(before, after).map { it.key.name }.toSet()
                assertEquals(
                    setOf(
                        "lastSeenVersion",
                        "acknowledgedSettingsBadges",
                        "settingsBadgeDeadlines",
                        "settingsBadgesExpireAtMs",
                    ),
                    changedFields,
                )
                platform.showIfUpdated(target, scope)
                drain()
                assertIs<WhatsNewVirtualFile>(openedFiles.single())
                assertEquals(
                    "2.6.0",
                    StudioLegacyProjection
                        .project(assertNotNull(ready.document), StudioTarget.Global)
                        ?.settings
                        ?.lastWhatsNewShownVersion,
                )
                assertNull(state.lastSeenVersion)
                assertNotNull(ready.document)
            } finally {
                platform.studio.close()
            }
        val restarted = platformApplication(io, directory)
        try {
            val reopened = assertIs<StudioApplicationState.Ready>(restarted.studio.start())
            assertEquals(accepted, reopened.document)
            restarted.showIfUpdated(target, scope)
            drain()
            assertEquals(1, openedFiles.size)
            assertEquals(source, withContext(io) { Files.readString(legacy) })
        } finally {
            restarted.studio.close()
        }
    }

    @Test
    fun `Studio retries What's New history and reloads the confirmed version`() {
        val gate = WhatsNewOrchestrator.gate
        gate.resetForTesting()
        try {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    val directory = config.newFolder().toPath()
                    val legacyXml =
                        """
                        <application>
                          <component name="AyuIslandsSettings">
                            <option name="lastSeenVersion" value="2.8.9" />
                            <option name="lastWhatsNewShownVersion" value="2.5.0-SNAPSHOT" />
                          </component>
                        </application>
                        """.trimIndent()
                    val legacy =
                        withContext(io) {
                            val options = Files.createDirectory(directory.resolve("options"))
                            Files.writeString(options.resolve("ayuIslands.xml"), legacyXml)
                        }
                    state.lastWhatsNewShownVersion = "2.6.0-SNAPSHOT"
                    every { editors.openFiles } returns emptyArray()
                    val platform = platformApplication(io, directory)
                    val accepted =
                        try {
                            assertFalse(platform.scheduleWhatsNew(target, "2.6.0", scope))
                            assertFalse(platform.openWhatsNew(target, scope))
                            val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                            val before = assertNotNull(ready.document)
                            val imported = assertNotNull(StudioLegacyProjection.project(before, StudioTarget.Global))
                            assertEquals("2.5.0-SNAPSHOT", imported.settings.lastWhatsNewShownVersion)
                            assertFalse(platform.scheduleWhatsNew(target, "2.5.0", scope))
                            assertFalse(platform.scheduleWhatsNew(target, "0.0.0", scope))
                            val journalPath = directory.resolve("ayu-islands/studio/pending.xml")
                            val journal = withContext(io) { Files.createDirectory(journalPath) }
                            assertTrue(platform.scheduleWhatsNew(target, "2.6.0-SNAPSHOT", scope))
                            drain()
                            assertIs<WhatsNewVirtualFile>(openedFiles.single())
                            assertEquals(before, ready.document)

                            withContext(io) { Files.delete(journal) }
                            val recovered = assertIs<StudioApplicationState.Ready>(platform.studio.retry())
                            val after = assertNotNull(recovered.document)
                            val (key, value) = changedUiFields(before, after).single()
                            assertEquals("lastWhatsNewShownVersion", key.name)
                            assertEquals(RawValue.Text("2.6.0"), value)
                            assertFalse(platform.scheduleWhatsNew(target, "2.6.0", scope))
                            assertEquals(1, openedFiles.size)

                            assertEquals("2.6.0-SNAPSHOT", state.lastWhatsNewShownVersion)
                            after
                        } finally {
                            platform.studio.close()
                        }
                    val restarted = platformApplication(io, directory).studio
                    try {
                        val reopened = assertIs<StudioApplicationState.Ready>(restarted.start())
                        assertEquals(accepted, reopened.document)
                        assertEquals(legacyXml, withContext(io) { Files.readString(legacy) })
                    } finally {
                        restarted.close()
                    }
                }
            }
        } finally {
            gate.resetForTesting()
        }
    }

    @Test
    fun `Studio records an opened What's New tab when the store recovers before shutdown`() {
        val gate = WhatsNewOrchestrator.gate
        gate.resetForTesting()
        try {
            every { editors.openFiles } returns emptyArray()
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    val directory = config.newFolder().toPath()
                    val platform = platformApplication(io, directory)
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                        val before = assertNotNull(ready.document)
                        val journalPath = directory.resolve("ayu-islands/studio/pending.xml")
                        withContext(io) { Files.createDirectory(journalPath) }
                        assertTrue(platform.scheduleWhatsNew(target, "2.6.0", scope))
                        drain()
                        assertIs<WhatsNewVirtualFile>(openedFiles.single())
                        assertEquals(before, ready.document)
                        withContext(io) { Files.delete(journalPath) }
                    } finally {
                        platform.studio.close()
                    }

                    val restarted = platformApplication(io, directory).studio
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(restarted.start())
                        val document = assertNotNull(ready.document)
                        val projected = assertNotNull(StudioLegacyProjection.project(document, StudioTarget.Global))
                        assertEquals("2.6.0", projected.settings.lastWhatsNewShownVersion)
                    } finally {
                        restarted.close()
                    }
                }
            }
        } finally {
            gate.resetForTesting()
        }
    }

    @Test
    fun `Studio records the first manual What's New opening and lets the user reopen it`() {
        val gate = WhatsNewOrchestrator.gate
        gate.resetForTesting()
        try {
            assertTrue(gate.tryAcquire())
            activeProject = mockk<Project>()
            state.lastWhatsNewShownVersion = "2.5.0"
            every { editors.openFiles } returns emptyArray()
            mockkObject(AyuPlugin)
            every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns
                mockk<IdeaPluginDescriptor> { every { version } returns "2.6.0-SNAPSHOT" }

            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
                runBlocking {
                    val platform = platformApplication(io, config.newFolder().toPath())
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                        val before = assertNotNull(ready.document)
                        assertTrue(platform.openWhatsNew(target, scope))
                        drain()
                        val file = assertIs<WhatsNewVirtualFile>(openedFiles.single())
                        val after = assertNotNull(ready.document)
                        val projected = assertNotNull(StudioLegacyProjection.project(after, StudioTarget.Global))
                        assertEquals("2.6.0", projected.settings.lastWhatsNewShownVersion)
                        assertEquals(before.header.revision + 1, after.header.revision)
                        assertEquals("2.5.0", state.lastWhatsNewShownVersion)

                        every { editors.openFiles } returns arrayOf(file)
                        assertTrue(platform.openWhatsNew(target, scope))
                        drain()
                        assertEquals(listOf<VirtualFile>(file, file), openedFiles)
                        assertEquals(after, ready.document)
                    } finally {
                        platform.studio.close()
                    }
                }
            }
        } finally {
            gate.resetForTesting()
        }
    }

    @Test
    fun `Studio records the free wizard only after opening its editor`() =
        verifyStudioAcknowledgement(
            WizardAction.ShowFreeWizard,
            "freeOnboardingShown",
            FreeOnboardingVirtualFile::class.java,
        )

    @Test
    fun `Studio records the premium wizard only after opening its editor`() =
        verifyStudioAcknowledgement(
            WizardAction.ShowPremiumWizard,
            "premiumOnboardingShown",
            OnboardingVirtualFile::class.java,
        )

    @Test
    fun `the first interactive project still gets a welcome after a headless restart`() {
        val descriptor = mockk<IdeaPluginDescriptor>()
        every { descriptor.version } returns "3.0.0"
        mockkObject(AyuPlugin)
        every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns descriptor

        val interactive = OnboardingSchedulerService.getInstance(target)
        val headless = OnboardingSchedulerService(target, scope)
        val directory = config.newFolder().toPath()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                every { target.getService(OnboardingSchedulerService::class.java) } returns headless
                val first = platformApplication(io, directory)
                try {
                    assertIs<StudioApplicationState.Ready>(first.studio.start())
                    first.scheduleStartupOnboarding(LicenseEntitlement.UNLICENSED, target, 0, scope)
                    first.showIfUpdated(target, scope)
                    drain()
                    assertTrue(openedFiles.isEmpty())
                } finally {
                    first.studio.close()
                }

                every { target.getService(OnboardingSchedulerService::class.java) } returns interactive
                val restarted = platformApplication(io, directory)
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(restarted.studio.start())
                    assertFalse(ready.returningUserAtStartup)
                    restarted.scheduleStartupOnboarding(LicenseEntitlement.UNLICENSED, target, 0, scope)
                    drain()
                    assertIs<FreeOnboardingVirtualFile>(openedFiles.single())
                } finally {
                    restarted.studio.close()
                }
            }
        }
    }

    @Test
    fun `a fresh Studio startup still opens the free wizard after recognizing the installed version`() {
        val descriptor = mockk<IdeaPluginDescriptor>()
        every { descriptor.version } returns "3.0.0"
        mockkObject(AyuPlugin)
        every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns descriptor

        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val platform = platformApplication(io, config.newFolder().toPath())
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    platform.showIfUpdated(target, scope)
                    val installed = assertNotNull(ready.document)
                    assertEquals(
                        "3.0.0",
                        StudioLegacyProjection.project(installed, StudioTarget.Global)?.settings?.lastSeenVersion,
                    )

                    platform.scheduleStartupOnboarding(LicenseEntitlement.UNKNOWN, target, 0, scope)
                    drain()
                    assertTrue(openedFiles.isEmpty())
                    assertEquals(installed, ready.document)

                    platform.scheduleStartupOnboarding(LicenseEntitlement.LICENSED, target, 0, scope)
                    drain()
                    assertIs<FreeOnboardingVirtualFile>(openedFiles.single())
                    val accepted = assertNotNull(ready.document)
                    val projected = assertNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
                    assertTrue(projected.settings.freeOnboardingShown)
                    assertFalse(projected.settings.premiumOnboardingShown)
                    assertEquals(installed.currents, accepted.currents)
                    assertEquals(installed.sessions, accepted.sessions)
                } finally {
                    platform.studio.close()
                }
            }
        }
    }

    @Test
    fun `Studio startup keeps the wizard decision across accepted license renewal`() {
        mockkObject(LicenseChecker)
        every { LicenseChecker.getTrialDaysRemaining() } returns null
        val notification = trialNotification(slot())

        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val directory = config.newFolder().toPath()
                withContext(io) {
                    val options = Files.createDirectory(directory.resolve("options"))
                    Files.writeString(
                        options.resolve("ayuIslands.xml"),
                        """
                        <application>
                          <component name="AyuIslandsSettings">
                            <option name="lastSeenVersion" value="2.8.9" />
                            <option name="freeOnboardingShown" value="true" />
                            <option name="premiumOnboardingShown" value="true" />
                            <option name="trialExpiredNotified" value="true" />
                            <option name="everBeenPro" value="true" />
                            <option name="proDefaultsApplied" value="true" />
                            <option name="workspaceDefaultsApplied" value="true" />
                          </component>
                        </application>
                        """.trimIndent(),
                    )
                }
                val platform = platformApplication(io, directory)
                try {
                    assertFalse(
                        platform.runStartupEntitlement(LicenseEntitlement.LICENSED, target, 0, scope) {
                            error("Startup must wait for Studio authority")
                        },
                    )
                    val observation =
                        StudioEntitlementObservation(
                            TargetObservation(StudioTarget.Global, 0, TargetPresence.ACTIVE),
                            capabilityRevision = 1,
                            rawLicense = true,
                            observedAtMs = 200,
                            limitations = StudioList(emptyList()),
                        )
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    assertIs<Submission.Admitted<StudioDocument>>(ready.entitlement.record(false, 100))
                    assertTrue(
                        platform.runStartupEntitlement(LicenseEntitlement.UNLICENSED, target, 0, scope) {
                            observation.copy(rawLicense = false, observedAtMs = 100)
                        },
                    )
                    assertIs<Submission.Admitted<StudioDocument>>(ready.entitlement.record(true, 200))
                    val before = assertNotNull(ready.document)

                    assertFalse(
                        platform.runStartupEntitlement(LicenseEntitlement.UNKNOWN, target, 0, scope) { observation },
                    )
                    assertFalse(
                        platform.runStartupEntitlement(LicenseEntitlement.LICENSED, target, 0, scope) {
                            observation.copy(rawLicense = null)
                        },
                    )
                    every { target.isDisposed } returnsMany listOf(false, false, true)
                    assertFalse(
                        platform.runStartupEntitlement(LicenseEntitlement.LICENSED, target, 0, scope) {
                            error("Startup must not read the license for a disposed project")
                        },
                    )
                    every { target.isDisposed } answers { isDisposed }
                    drain()
                    assertEquals(before, ready.document)
                    assertTrue(openedFiles.isEmpty())

                    assertTrue(
                        platform.runStartupEntitlement(LicenseEntitlement.LICENSED, target, 0, scope) { observation },
                    )
                    drain()
                    val accepted = assertNotNull(ready.document)
                    val projected = assertNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
                    val settings = projected.settings
                    assertFalse(settings.trialExpiredNotified)
                    assertFalse(settings.premiumOnboardingShown)
                    assertTrue(openedFiles.isEmpty())
                    assertEquals(before.currents, accepted.currents)
                    assertEquals(before.shared, accepted.shared)
                    assertFalse(
                        platform.runStartupEntitlement(LicenseEntitlement.UNLICENSED, target, 0, scope) { observation },
                    )
                    assertEquals(accepted, ready.document)
                    verify(exactly = 0) { notification.notify(target) }

                    assertTrue(
                        platform.runStartupEntitlement(LicenseEntitlement.LICENSED, target, 0, scope) { observation },
                    )
                    assertEquals(accepted, ready.document)
                    drain()
                    assertIs<OnboardingVirtualFile>(openedFiles.single())
                    val afterWizard = assertNotNull(ready.document)
                    val afterWizardSettings =
                        assertNotNull(StudioLegacyProjection.project(afterWizard, StudioTarget.Global)).settings
                    assertTrue(afterWizardSettings.premiumOnboardingShown)
                } finally {
                    platform.studio.close()
                }
            }
        }
    }

    @Test
    fun `Studio persists the returning user free skip and retains premium eligibility`() {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val directory = config.newFolder().toPath()
                val source =
                    """
                    <application>
                      <component name="AyuIslandsSettings">
                        <option name="lastSeenVersion" value="2.8.9" />
                      </component>
                    </application>
                    """.trimIndent()
                val legacy =
                    withContext(io) {
                        val options = Files.createDirectory(directory.resolve("options"))
                        Files.writeString(options.resolve("ayuIslands.xml"), source)
                    }
                val platform = platformApplication(io, directory)
                try {
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    val before = assertNotNull(ready.document)
                    val journal =
                        withContext(io) { Files.createDirectory(directory.resolve("ayu-islands/studio/pending.xml")) }
                    platform.scheduleStartupOnboarding(LicenseEntitlement.LICENSED, target, 0, scope)
                    drain()
                    assertTrue(openedFiles.isEmpty())
                    assertEquals(before, ready.document)
                    withContext(io) { Files.delete(journal) }

                    platform.scheduleStartupOnboarding(LicenseEntitlement.UNLICENSED, target, 0, scope)
                    drain()
                    assertTrue(openedFiles.isEmpty())
                    val skipped = assertNotNull(ready.document)
                    val changed = changedUiFields(before, skipped)
                    assertEquals(listOf("freeOnboardingShown"), changed.map { it.key.name })
                    assertEquals(RawValue.BooleanValue(true), changed.single().value)
                    assertEquals(
                        before,
                        skipped.copy(
                            header = before.header,
                            auxiliary = skipped.auxiliary.copy(ui = before.auxiliary.ui),
                        ),
                    )

                    platform.scheduleStartupOnboarding(LicenseEntitlement.LICENSED, target, 0, scope)
                    drain()
                    assertIs<OnboardingVirtualFile>(openedFiles.single())
                    val accepted = assertNotNull(ready.document)
                    val projected = assertNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
                    assertTrue(projected.settings.premiumOnboardingShown)
                    assertEquals(source, withContext(io) { Files.readString(legacy) })
                } finally {
                    platform.studio.close()
                }
            }
        }
    }

    @Test
    fun `Studio retries a shown wizard after its store becomes available`() {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val directory = config.newFolder().toPath()
                val platform = platformApplication(io, directory)
                try {
                    platform.scheduleOnboardingWizard(WizardAction.ShowFreeWizard, target, 0, scope)
                    drain()
                    assertTrue(openedFiles.isEmpty())
                    val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                    val before = assertNotNull(ready.document)
                    val journal =
                        withContext(io) { Files.createDirectory(directory.resolve("ayu-islands/studio/pending.xml")) }
                    platform.scheduleOnboardingWizard(WizardAction.ShowFreeWizard, target, 0, scope)
                    drain()
                    assertIs<FreeOnboardingVirtualFile>(openedFiles.single())
                    assertEquals(before, ready.document)

                    withContext(io) { Files.delete(journal) }
                    val recovered = assertIs<StudioApplicationState.Ready>(platform.studio.retry())
                    val accepted = assertNotNull(recovered.document)
                    val projected = assertNotNull(StudioLegacyProjection.project(accepted, StudioTarget.Global))
                    assertTrue(
                        projected.settings.freeOnboardingShown,
                        "Retry must record the wizard that already opened",
                    )
                    assertFalse(state.freeOnboardingShown)
                    assertEquals(1, openedFiles.size)
                } finally {
                    platform.studio.close()
                }
            }
        }
    }

    @Test
    fun `premium recovery marks shown without rewriting reloaded preferences`() {
        state.apply {
            freeOnboardingShown = true
            premiumOnboardingShown = false
            trialWelcomeShown = false
            glowEnabled = true
            glowPreset = "CUSTOM"
            glowStyle = "SHARP_NEON"
            sharpNeonIntensity = 87
            fontPresetEnabled = true
            fontPresetName = "FUTURE_PRESET"
            fontPresetCustomizations["FUTURE_PRESET"] = "opaque|future|customization"
        }
        state.glowEnabled = false
        val disabledXml = encodeState(state)
        val failure = IllegalStateException("premium editor subsystem not ready")
        every { editors.openFile(any(), true) } throws failure

        schedulePremiumWizard()
        val logged = LoggedErrorProcessor.executeAndReturnLoggedError { drain() }

        assertSame(failure, logged)
        assertTrue(openedFiles.isEmpty())
        assertEquals(disabledXml, encodeState(state))

        state = decodeState(disabledXml)
        val disabledState = state
        assertFalse(disabledState.glowEnabled)
        assertEquals("SHARP_NEON", disabledState.glowStyle)
        assertEquals(87, disabledState.sharpNeonIntensity)
        assertEquals("FUTURE_PRESET", disabledState.fontPresetName)
        assertTrue(disabledState.freeOnboardingShown)
        assertFalse(disabledState.trialWelcomeShown)
        assertFalse(disabledState.premiumOnboardingShown)

        disabledState.glowEnabled = true
        val reenabledXml = encodeState(disabledState)
        state = decodeState(reenabledXml)
        val reloadedState = state
        assertTrue(reloadedState.glowEnabled)
        assertEquals(reenabledXml, encodeState(reloadedState))
        val expectedState = decodeState(reenabledXml).apply { premiumOnboardingShown = true }
        val expectedXml = encodeState(expectedState)
        every { editors.openFile(any(), true) } answers {
            assertTrue(SwingUtilities.isEventDispatchThread())
            val stateAtOpen = state
            assertFalse(stateAtOpen.premiumOnboardingShown, "Opening must complete before the premium wizard is marked")
            assertTrue(stateAtOpen.freeOnboardingShown)
            assertFalse(stateAtOpen.trialWelcomeShown)
            assertTrue(stateAtOpen.glowEnabled)
            assertEquals("FUTURE_PRESET", stateAtOpen.fontPresetName)
            val file = firstArg<VirtualFile>()
            assertIs<OnboardingVirtualFile>(file)
            openedFiles += file
            arrayOf(mockk<FileEditor>())
        }

        schedulePremiumWizard()
        drain()

        assertIs<OnboardingVirtualFile>(openedFiles.single())
        assertEquals(expectedXml, encodeState(state))
        assertTrue(state.premiumOnboardingShown)
        assertTrue(state.freeOnboardingShown)
        assertFalse(state.trialWelcomeShown)
    }

    @Test
    fun `cancelled opening preserves unseen state and allows a later retry`() {
        val cancellation = ProcessCanceledException()
        every { editors.openFile(any(), true) } throws cancellation
        schedule()
        var completionCause: Throwable? = null
        lifetime.children.single().invokeOnCompletion { completionCause = it }

        drain()

        assertSame(cancellation, completionCause)
        assertFalse(state.freeOnboardingShown)
        allowOpening()
        schedule()
        drain()
        assertTrue(state.freeOnboardingShown)
        assertIs<FreeOnboardingVirtualFile>(openedFiles.single())
    }

    @Test
    fun `cancelling queued work does not open or mark the wizard`() {
        schedule()
        lifetime.children.single().cancel()

        drain()

        assertFalse(state.freeOnboardingShown)
        verify(exactly = 0) { editors.openFile(any(), any<Boolean>()) }
    }

    @Test
    fun `cancelling during the startup delay leaves the wizard unseen`() {
        StartupLicenseHandler.handleWizardAction(WizardAction.ShowFreeWizard, target, 60_000) {
            state.freeOnboardingShown =
                true
        }
        SwingUtilities.invokeAndWait { dispatcher.runPending() }
        assertFalse(state.freeOnboardingShown)
        assertTrue(openedFiles.isEmpty())
        lifetime.children.single().cancel()

        drain()

        assertFalse(state.freeOnboardingShown)
        verify(exactly = 0) { editors.openFile(any(), any<Boolean>()) }
    }

    @Test
    fun `focus deferral preserves unseen state until the active project retries`() {
        activeProject = mockk<Project>()
        schedule()
        drain()

        assertFalse(state.freeOnboardingShown)
        verify(exactly = 0) { editors.openFile(any(), any<Boolean>()) }
        activeProject = target
        schedule()
        drain()
        assertTrue(state.freeOnboardingShown)
        assertEquals(1, openedFiles.size)
    }

    @Test
    fun `project disposed before launch does not open or mark the wizard`() {
        schedule()
        isDisposed = true

        drain()

        assertFalse(state.freeOnboardingShown)
        verify(exactly = 0) { editors.openFile(any(), any<Boolean>()) }
    }

    @Test
    fun `disposed project leaves queued premium onboarding unseen`() {
        state.apply {
            freeOnboardingShown = true
            premiumOnboardingShown = false
            trialWelcomeShown = false
            glowEnabled = false
            fontPresetEnabled = true
            fontPresetName = "FUTURE_PRESET"
        }
        val expectedXml = encodeState(state)
        schedulePremiumWizard()
        isDisposed = true

        drain()

        assertEquals(expectedXml, encodeState(state))
        assertTrue(openedFiles.isEmpty())
        verify(exactly = 0) { editors.openFile(any(), any<Boolean>()) }
    }

    @Test
    fun `project disposed after the EDT callback is queued stays unseen`() {
        schedule()
        SwingUtilities.invokeAndWait {
            // Keep the EDT occupied while the real opener queues its withContext continuation.
            ApplicationManager
                .getApplication()
                .executeOnPooledThread { dispatcher.runPending() }
                .get(10, TimeUnit.SECONDS)
            assertTrue(lifetime.children.any(), "The EDT continuation must still be pending")
            isDisposed = true
        }

        drain()

        assertFalse(state.freeOnboardingShown)
        verify(exactly = 0) { editors.openFile(any(), any<Boolean>()) }
    }

    private fun schedule() {
        StartupLicenseHandler.handleWizardAction(WizardAction.ShowFreeWizard, target, 0) {
            state.freeOnboardingShown =
                true
        }
    }

    private fun schedulePremiumWizard() {
        StartupLicenseHandler.handleWizardAction(WizardAction.ShowPremiumWizard, target, 0) {
            state.premiumOnboardingShown =
                true
        }
    }

    private fun verifyStudioAcknowledgement(
        wizard: WizardAction.Open,
        shownField: String,
        fileType: Class<out VirtualFile>,
    ) {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            runBlocking {
                val directory = config.newFolder().toPath()
                val platform = platformApplication(io, directory)
                val accepted =
                    try {
                        val ready = assertIs<StudioApplicationState.Ready>(platform.studio.start())
                        val before = assertNotNull(ready.document)
                        val applicationLifetime = SupervisorJob(lifetime)
                        val applicationScope = CoroutineScope(applicationLifetime + Dispatchers.EDT + exceptionHandler)
                        every { editors.openFile(any(), true) } answers {
                            assertEquals(before, ready.document)
                            openedFiles += firstArg<VirtualFile>()
                            applicationLifetime.cancel()
                            arrayOf(mockk<FileEditor>())
                        }

                        platform.scheduleOnboardingWizard(wizard, target, 0, applicationScope)
                        platform.scheduleOnboardingWizard(wizard, target, 0, applicationScope)
                        drain()

                        assertEquals(fileType, openedFiles.single().javaClass)
                        val after = assertNotNull(assertNotNull(platform.studio.readyAuthority()).document)
                        assertEquals(before.header.revision + 1, after.header.revision)
                        val (key, value) = changedUiFields(before, after).single()
                        assertEquals(shownField, key.name)
                        assertEquals(RawValue.BooleanValue(true), value)
                        assertEquals(
                            before,
                            after.copy(
                                header = before.header,
                                auxiliary = after.auxiliary.copy(ui = before.auxiliary.ui),
                            ),
                        )
                        assertFalse(state.freeOnboardingShown)
                        assertFalse(state.premiumOnboardingShown)
                        after
                    } finally {
                        platform.studio.close()
                    }
                val restarted = platformApplication(io, directory).studio
                try {
                    val reopened = assertIs<StudioApplicationState.Ready>(restarted.start())
                    assertEquals(accepted, reopened.document)
                } finally {
                    restarted.close()
                }
            }
        }
    }

    private fun platformApplication(
        io: CoroutineDispatcher,
        directory: Path,
    ): StudioPlatformApplication =
        createStudioPlatformApplication(
            storage = StudioPlatformStorage(io, directory),
            observeEffects = { _, _ -> EffectObservation(capabilityRevision = 1) },
            observeEntitlement = { LicenseEntitlement.UNKNOWN },
            applyLeases =
                StudioApplyLeases(
                    acquire = { error("Onboarding history does not prepare native effects") },
                    recover = { _, _ -> error("Onboarding history has no native recovery") },
                ),
        )

    private fun allowOpening() {
        every { editors.openFile(any(), true) } answers {
            assertTrue(SwingUtilities.isEventDispatchThread())
            assertFalse(state.freeOnboardingShown, "Scheduling must not mark the wizard before the editor opens")
            openedFiles += firstArg<VirtualFile>()
            arrayOf(mockk<FileEditor>())
        }
    }

    private fun drain() {
        SwingUtilities.invokeAndWait {
            PlatformTestUtil.waitWithEventsDispatching(
                "Onboarding coroutine did not complete",
                {
                    dispatcher.runPending()
                    lifetime.children.none()
                },
                10,
            )
        }
        failures.poll()?.let { throw it }
    }

    private fun encodeState(source: AyuIslandsState): String = JDOMUtil.writeElement(XmlSerializer.serialize(source))

    private fun decodeState(xml: String): AyuIslandsState =
        XmlSerializer.deserialize(JDOMUtil.load(xml), AyuIslandsState::class.java)
}

private class QueuedDispatcher : CoroutineDispatcher() {
    private val pending = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        pending.add(block)
    }

    fun runPending() {
        while (true) {
            val next = pending.poll() ?: return
            next.run()
        }
    }
}
