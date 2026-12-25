package dev.ayuislands.licensing

import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroup
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.ui.LicensingFacade
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LicenseCheckerTrialExpiryTest {
    private lateinit var facade: LicensingFacade
    private lateinit var notificationGroup: NotificationGroup
    private lateinit var notification: Notification

    @BeforeTest
    fun setUp() {
        facade = mockk<LicensingFacade>()
        mockkStatic(LicensingFacade::class)

        // Disable dev build shortcut
        System.clearProperty("ayu.islands.dev")

        // Notification mocks
        notification = mockk<Notification>(relaxed = true)
        every { notification.addAction(any()) } returns notification

        notificationGroup = mockk<NotificationGroup>()
        every {
            notificationGroup.createNotification(any<String>(), any<String>(), any<NotificationType>())
        } returns notification

        val groupManager = mockk<NotificationGroupManager>()
        every { groupManager.getNotificationGroup("Ayu Islands") } returns notificationGroup
        mockkStatic(NotificationGroupManager::class)
        every { NotificationGroupManager.getInstance() } returns groupManager
    }

    @AfterTest
    fun tearDown() {
        unmockkAll()
    }

    // --- getTrialDaysRemaining tests ---

    @Test
    fun `returns days remaining when trial active with 3 days left`() {
        every { LicensingFacade.getInstance() } returns facade
        every { facade.isEvaluationLicense } returns true
        every { facade.getExpirationDate(LicenseChecker.PRODUCT_CODE) } returns dateFromNow(3)

        val result = LicenseChecker.getTrialDaysRemaining()

        assertEquals(3L, result)
    }

    @Test
    fun `returns days remaining when trial active with 7 days left`() {
        every { LicensingFacade.getInstance() } returns facade
        every { facade.isEvaluationLicense } returns true
        every { facade.getExpirationDate(LicenseChecker.PRODUCT_CODE) } returns dateFromNow(7)

        val result = LicenseChecker.getTrialDaysRemaining()

        assertEquals(7L, result)
    }

    @Test
    fun `returns 0 when trial expires today`() {
        every { LicensingFacade.getInstance() } returns facade
        every { facade.isEvaluationLicense } returns true
        every { facade.getExpirationDate(LicenseChecker.PRODUCT_CODE) } returns dateFromNow(0)

        val result = LicenseChecker.getTrialDaysRemaining()

        assertEquals(0L, result)
    }

    @Test
    fun `returns null when facade is null`() {
        every { LicensingFacade.getInstance() } returns null

        val result = LicenseChecker.getTrialDaysRemaining()

        assertNull(result)
    }

    @Test
    fun `returns null when not evaluation license`() {
        every { LicensingFacade.getInstance() } returns facade
        every { facade.isEvaluationLicense } returns false

        val result = LicenseChecker.getTrialDaysRemaining()

        assertNull(result)
    }

    @Test
    fun `returns null when expiration date is null`() {
        every { LicensingFacade.getInstance() } returns facade
        every { facade.isEvaluationLicense } returns true
        every { facade.getExpirationDate(LicenseChecker.PRODUCT_CODE) } returns null

        val result = LicenseChecker.getTrialDaysRemaining()

        assertNull(result)
    }

    @Test
    fun `returns null when trial already expired`() {
        every { LicensingFacade.getInstance() } returns facade
        every { facade.isEvaluationLicense } returns true
        every { facade.getExpirationDate(LicenseChecker.PRODUCT_CODE) } returns dateFromNow(-1)

        val result = LicenseChecker.getTrialDaysRemaining()

        assertNull(result)
    }

    // --- checkTrialExpiryWarning tests ---

    private fun dateFromNow(daysFromNow: Long): Date {
        val localDate = LocalDate.now(ZoneId.of("UTC")).plusDays(daysFromNow)
        val instant = localDate.atStartOfDay(ZoneId.of("UTC")).toInstant()
        return Date.from(instant)
    }
}
