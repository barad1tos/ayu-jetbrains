package dev.ayuislands.licensing

import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.ui.LicensingFacade
import dev.ayuislands.AyuPlugin
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Checks the three development-build conditions and the Marketplace stamp formats
 * recognized by [LicenseChecker.isLicensed]. [LicenseEntitlementTest] covers future
 * timestamps, clock rollback and the offline grace period.
 */
class LicenseCheckerAntiCheatTest {
    private val devSandboxConfigPath = "/home/user/.gradle/idea-sandbox/config"
    private val prodConfigPath = "/home/user/.config/JetBrains/IntelliJIdea2025.1"
    private val devSandboxPluginPath = "/repo/build/idea-sandbox/plugins/ayuIslands/lib/ayuIslands.jar"
    private val prodPluginPath = "/Users/u/Library/Application Support/JetBrains/IC2025.1/plugins/ayuIslands"

    private lateinit var facade: LicensingFacade

    @BeforeTest
    fun setUp() {
        mockkStatic(LicensingFacade::class)
        facade = mockk()
        every { LicensingFacade.getInstance() } returns facade

        mockkStatic(PathManager::class)
        every { PathManager.getConfigPath() } returns "/home/user/.config/JetBrains/IntelliJIdea2025.1"

        mockkObject(AyuPlugin)
        every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns null

        System.clearProperty("ayu.islands.dev")
    }

    @AfterTest
    fun tearDown() {
        System.clearProperty("ayu.islands.dev")
        unmockkAll()
    }

    private fun setPluginPath(path: String?) {
        if (path == null) {
            every { AyuPlugin.findLoadedPlugin(any<PluginId>()) } returns null
            return
        }
        val descriptor = mockk<IdeaPluginDescriptor>()
        val pluginPath = mockk<Path>()
        every { pluginPath.toString() } returns path
        every { descriptor.pluginPath } returns pluginPath
        every { AyuPlugin.findLoadedPlugin(AyuPlugin.ID) } returns descriptor
    }

    @Test
    fun `isLicensed returns true only when all three dev gates match`() {
        // The four (sysprop, configPath, pluginPath) combinations that include any
        // false must all reject; only the all-true combination passes.
        System.setProperty("ayu.islands.dev", "true")
        every { PathManager.getConfigPath() } returns devSandboxConfigPath
        setPluginPath(devSandboxPluginPath)
        every { LicensingFacade.getInstance() } returns null

        assertEquals(true, LicenseChecker.isLicensed())
    }

    @Test
    fun `dev bypass rejected when sysprop missing`() {
        System.clearProperty("ayu.islands.dev")
        every { PathManager.getConfigPath() } returns devSandboxConfigPath
        setPluginPath(devSandboxPluginPath)
        every { LicensingFacade.getInstance() } returns null

        // facade null + no dev bypass -> isLicensed returns null (facade not initialized)
        assertEquals(null, LicenseChecker.isLicensed())
    }

    @Test
    fun `dev bypass rejected when configPath is attacker-forged but pluginPath is prod`() {
        // Attacker launches IDE with `-Didea.config.path=/tmp/idea-sandbox/config` AND
        // sets `-Dayu.islands.dev=true`, but the plugin is installed from the real
        // JetBrains plugins directory. Triple-gate must reject.
        System.setProperty("ayu.islands.dev", "true")
        every { PathManager.getConfigPath() } returns "/tmp/idea-sandbox/config"
        setPluginPath(prodPluginPath)
        every { LicensingFacade.getInstance() } returns null

        assertEquals(null, LicenseChecker.isLicensed())
    }

    @Test
    fun `dev bypass rejected when configPath is prod but pluginPath is dev`() {
        // Symmetric: suppose plugin somehow lives in idea-sandbox but configPath is prod.
        // All three must match; partial match is insufficient.
        System.setProperty("ayu.islands.dev", "true")
        every { PathManager.getConfigPath() } returns prodConfigPath
        setPluginPath(devSandboxPluginPath)
        every { LicensingFacade.getInstance() } returns null

        assertEquals(null, LicenseChecker.isLicensed())
    }

    @Test
    fun `dev bypass rejected when plugin descriptor is null`() {
        // `AyuPlugin.findLoadedPlugin` returns null if the plugin id can't be
        // found, is disabled, or the Application is not bootstrapped — unusual
        // but possible during early classloader init. Triple-gate must not
        // crash and must reject.
        System.setProperty("ayu.islands.dev", "true")
        every { PathManager.getConfigPath() } returns devSandboxConfigPath
        setPluginPath(null)
        every { LicensingFacade.getInstance() } returns null

        assertEquals(null, LicenseChecker.isLicensed())
    }

    // ---------- Marketplace-trust contract (pinning) ----------

    @Test
    fun `eval prefix stamp accepted without signature verification`() {
        // Documents the current Marketplace-trust contract: JetBrains LicensingFacade
        // vouches for eval stamps, so LicenseChecker does not re-verify them. If this
        // behavior ever changes, update the test and the KDoc together.
        every { facade.getConfirmationStamp(LicenseChecker.PRODUCT_CODE) } returns "eval:tampered-garbage"

        val result = LicenseChecker.isLicensed()

        assertEquals(true, result)
    }

    @Test
    fun `unknown prefix stamp rejected`() {
        every { facade.getConfirmationStamp(LicenseChecker.PRODUCT_CODE) } returns "fake:whatever"

        val result = LicenseChecker.isLicensed()

        assertEquals(false, result)
    }

    @Test
    fun `empty stamp rejected`() {
        every { facade.getConfirmationStamp(LicenseChecker.PRODUCT_CODE) } returns ""

        val result = LicenseChecker.isLicensed()

        assertEquals(false, result)
    }

    // ---------- Grace-idempotency across repeated unlicensed calls ----------
}
