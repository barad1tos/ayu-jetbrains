package dev.ayuislands.licensing

import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.ui.LicensingFacade
import dev.ayuislands.AyuPlugin
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.catalogTestDocument
import dev.ayuislands.studio.fields.observeEntitlement
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.persistence.StudioStateCodec
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class LicenseCheckerTest {
    @BeforeTest
    fun setUp() {
        mockkStatic(PathManager::class)
        mockkStatic(LicensingFacade::class)
        mockkObject(AyuPlugin)
        every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns null
    }

    private fun mockSandboxPluginPath() {
        val descriptor = mockk<IdeaPluginDescriptor>()
        val path = mockk<Path>()
        every { path.toString() } returns "/repo/build/idea-sandbox/plugins/ayuIslands/lib/ayuIslands.jar"
        every { descriptor.pluginPath } returns path
        every { AyuPlugin.findLoadedPlugin(AyuPlugin.ID) } returns descriptor
    }

    private fun acceptedDocument(document: StudioDocument) {
        val service = mockk<StudioService>()
        every {
            service.application.platform.studio
                .confirmedDocument()
        } returns document
        val app = mockk<Application>()
        every { app.getService(StudioService::class.java) } returns service
        mockkStatic(ApplicationManager::class)
        every { ApplicationManager.getApplication() } returns app
    }

    @Test
    fun `an unavailable license facade preserves the last confirmed decision without writing`() {
        val initial = catalogTestDocument()
        every { LicensingFacade.getInstance() } returns null
        acceptedDocument(initial)
        assertTrue(LicenseChecker.isLicensedOrGrace())
        assertFalse(LicenseChecker.canEditPremiumSettings())

        for (licensed in listOf(false, true)) {
            val document = initial.copy(runtime = initial.runtime.observeEntitlement(licensed, 1_000L))
            val before = StudioStateCodec.encode(document)
            acceptedDocument(document)
            assertEquals(expected = licensed, actual = LicenseChecker.isLicensedOrGrace())
            assertFalse(LicenseChecker.canEditPremiumSettings())
            assertContentEquals(before, StudioStateCodec.encode(document))
        }
    }

    @Test
    fun `the accepted timestamp grants grace only until the 48 hour boundary`() {
        val initial = catalogTestDocument()
        val document = initial.copy(runtime = initial.runtime.observeEntitlement(true, 1_000L))
        val before = StudioStateCodec.encode(document)
        acceptedDocument(document)
        val facade = mockk<LicensingFacade>()
        every { LicensingFacade.getInstance() } returns facade
        every { facade.getConfirmationStamp(LicenseChecker.PRODUCT_CODE) } returns null

        val expiry = 1_000L + 48.hours.inWholeMilliseconds
        LicenseCheckerClockSeam.withFixedNow(expiry - 1) {
            assertTrue(LicenseChecker.isLicensedOrGrace())
            assertTrue(LicenseChecker.canEditPremiumSettings())
        }
        LicenseCheckerClockSeam.withFixedNow(expiry) {
            assertFalse(LicenseChecker.isLicensedOrGrace())
            assertFalse(LicenseChecker.canEditPremiumSettings())
        }
        assertContentEquals(before, StudioStateCodec.encode(document))
    }

    @AfterTest
    fun tearDown() {
        System.clearProperty("ayu.islands.dev")
        unmockkAll()
    }

    @Test
    fun `isLicensed returns true when all three dev gates match`() {
        System.setProperty("ayu.islands.dev", "true")
        every { PathManager.getConfigPath() } returns "/home/user/.gradle/idea-sandbox/config"
        mockSandboxPluginPath()

        val result = LicenseChecker.isLicensed()

        assertEquals(true, result)
    }

    @Test
    fun `isLicensed does not shortcut when dev property set but not in sandbox config path`() {
        System.setProperty("ayu.islands.dev", "true")
        every { PathManager.getConfigPath() } returns "/home/user/.config/JetBrains/IntelliJIdea2025.1"
        mockSandboxPluginPath()
        every { LicensingFacade.getInstance() } returns null

        val result = LicenseChecker.isLicensed()

        // Dev shortcut skipped because config path is not a sandbox; facade is null so returns null
        assertNull(result)
    }

    @Test
    fun `isLicensed does not shortcut when dev property absent`() {
        // ayu.islands.dev not set — cleared in tearDown
        every { LicensingFacade.getInstance() } returns null

        val result = LicenseChecker.isLicensed()

        assertNull(result)
    }

    @Test
    fun `isLicensed returns null when facade not initialized`() {
        every { PathManager.getConfigPath() } returns "/home/user/.config/JetBrains/IntelliJIdea2025.1"
        every { LicensingFacade.getInstance() } returns null

        val result = LicenseChecker.isLicensed()

        assertNull(result)
    }

    @Test
    fun `isLicensed returns false when no confirmation stamp`() {
        every { PathManager.getConfigPath() } returns "/home/user/.config/JetBrains/IntelliJIdea2025.1"
        val facade = mockk<LicensingFacade>()
        every { LicensingFacade.getInstance() } returns facade
        every { facade.getConfirmationStamp(LicenseChecker.PRODUCT_CODE) } returns null

        val result = LicenseChecker.isLicensed()

        assertEquals(false, result)
    }

    @Test
    fun `isLicensed returns true for eval stamp`() {
        every { PathManager.getConfigPath() } returns "/home/user/.config/JetBrains/IntelliJIdea2025.1"
        val facade = mockk<LicensingFacade>()
        every { LicensingFacade.getInstance() } returns facade
        every { facade.getConfirmationStamp(LicenseChecker.PRODUCT_CODE) } returns "eval:12345"

        val result = LicenseChecker.isLicensed()

        assertEquals(true, result)
    }

    @Test
    fun `isLicensed returns false for unknown stamp prefix`() {
        every { PathManager.getConfigPath() } returns "/home/user/.config/JetBrains/IntelliJIdea2025.1"
        val facade = mockk<LicensingFacade>()
        every { LicensingFacade.getInstance() } returns facade
        every { facade.getConfirmationStamp(LicenseChecker.PRODUCT_CODE) } returns "unknown:data"

        val result = LicenseChecker.isLicensed()

        assertEquals(false, result)
    }
}
