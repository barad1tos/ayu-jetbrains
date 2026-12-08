package dev.ayuislands.font

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.util.SystemInfo
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.AyuIslandsSettings
import dev.ayuislands.settings.AyuIslandsState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.SocketException
import java.net.UnknownHostException
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream
import javax.net.ssl.SSLException
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Unit tests for [FontInstaller] helper branches plus the cache-backed failure path
 * reachable from the queued [FontInstaller.install] task.
 */
class FontInstallerTest {
    private val tmpRoot: File = createTempDirectory("ayu-font-installer-test").toFile()
    private val whisper = FontCatalog.requirePreset(FontPreset.WHISPER)
    private val installedFont = File(tmpRoot, "installed/VictorMono-Light.ttf")
    private val archiveContents = byteArrayOf(1, 2, 3)

    @BeforeTest
    fun setUp() {
        mockkObject(LicenseChecker)
        every { LicenseChecker.isLicensedOrGrace() } returns true
    }

    @AfterTest
    fun cleanup() {
        unmockkAll()
        tmpRoot.deleteRecursively()
    }

    private fun makeZip(
        name: String,
        entries: Map<String, ByteArray>,
    ): File {
        val file = File(tmpRoot, name)
        file.parentFile?.mkdirs()
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            for ((entryName, data) in entries) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun acceptedInstallConsent(entry: FontCatalog.Entry): FontInstallConsent.InstallConsent {
        mockkObject(MessageDialogBuilder.Companion)
        val project = mockk<Project>(relaxed = true)
        val dialog = mockk<MessageDialogBuilder.YesNo>(relaxed = true)
        every { MessageDialogBuilder.yesNo(any<String>(), any<String>()) } returns dialog
        every { dialog.yesText(any()) } returns dialog
        every { dialog.noText(any()) } returns dialog
        every { dialog.ask(project) } returns true
        return FontInstallConsent.confirmInstall(entry, project) ?: error("Accepted dialog must return install consent")
    }

    @Test
    fun `platformFontDir returns OS-specific path for current platform`() {
        val dir = FontInstaller.platformFontDir()
        val path = dir.absolutePath
        when {
            SystemInfo.isMac -> {
                assertTrue(
                    path.contains("Library/Fonts"),
                    "macOS platform font dir should contain 'Library/Fonts', got: $path",
                )
            }
            SystemInfo.isWindows -> {
                assertTrue(
                    path.contains("Fonts", ignoreCase = true),
                    "Windows platform font dir should contain 'Fonts', got: $path",
                )
            }
            else -> {
                assertTrue(
                    path.contains(".local/share/fonts"),
                    "Linux platform font dir should contain '.local/share/fonts', got: $path",
                )
            }
        }
    }

    @Test
    fun `cachedZipFile derives filename from URL`() {
        mockkStatic(PathManager::class)
        every { PathManager.getTempPath() } returns tmpRoot.absolutePath

        val url = "https://github.com/x/y/releases/download/v1/font.zip"
        val file = FontInstaller.cachedZipFile(url, FontPreset.AMBIENT)

        assertEquals("font.zip", file.name)
        assertTrue(file.parentFile.absolutePath.endsWith("ayu-fonts"))
    }

    @Test
    fun `cachedZipFile falls back to preset name for URL without filename`() {
        mockkStatic(PathManager::class)
        every { PathManager.getTempPath() } returns tmpRoot.absolutePath

        val url = "https://example.com/path/"
        val file = FontInstaller.cachedZipFile(url, FontPreset.WHISPER)

        assertEquals("WHISPER.zip", file.name)
    }

    @Test
    fun `downloadFailureKind maps UnknownHostException to OFFLINE`() {
        val kind = FontInstaller.downloadFailureKind(UnknownHostException("no DNS"))
        assertEquals(FontInstaller.FailureKind.OFFLINE, kind)
    }

    @Test
    fun `downloadFailureKind maps SocketException to OFFLINE`() {
        val kind = FontInstaller.downloadFailureKind(SocketException("connection refused"))
        assertEquals(FontInstaller.FailureKind.OFFLINE, kind)
    }

    @Test
    fun `downloadFailureKind maps SSLException to OFFLINE`() {
        val kind = FontInstaller.downloadFailureKind(SSLException("handshake failed"))
        assertEquals(FontInstaller.FailureKind.OFFLINE, kind)
    }

    @Test
    fun `downloadFailureKind maps generic IOException to HTTP_ERROR`() {
        val kind = FontInstaller.downloadFailureKind(IOException("500 server error"))
        assertEquals(FontInstaller.FailureKind.HTTP_ERROR, kind)
    }

    @Test
    fun `extractionFailureKind maps No matching files cause to ASSET_NOT_FOUND`() {
        val cause = FontArchiveException("No matching files in archive")
        val exception = IOException(cause.message, cause)
        val zipFile = File(tmpRoot, "dummy.zip").apply { writeBytes(ByteArray(4)) }

        val kind = FontInstaller.extractionFailureKind(exception, zipFile)

        assertEquals(FontInstaller.FailureKind.ASSET_NOT_FOUND, kind)
        // ASSET_NOT_FOUND path must not touch the cached zip
        assertTrue(zipFile.exists(), "ASSET_NOT_FOUND must not delete cached zip")
    }

    @Test
    fun `extractionFailureKind on ZipException deletes corrupt cache`() {
        val zipFile = File(tmpRoot, "corrupt.zip").apply { writeBytes(ByteArray(8)) }
        assertTrue(zipFile.exists())

        val exception = IOException("wrap", ZipException("bad central directory"))
        val kind = FontInstaller.extractionFailureKind(exception, zipFile)

        assertEquals(FontInstaller.FailureKind.EXTRACTION_FAILED, kind)
        assertFalse(zipFile.exists(), "Corrupt cache zip should be deleted on ZipException")
    }

    @Test
    fun `extractionFailureKind on generic IOException keeps cache`() {
        val zipFile = File(tmpRoot, "ok.zip").apply { writeBytes(ByteArray(4)) }
        val exception = IOException("transient IO glitch")

        val kind = FontInstaller.extractionFailureKind(exception, zipFile)

        assertEquals(FontInstaller.FailureKind.EXTRACTION_FAILED, kind)
        assertTrue(zipFile.exists(), "Non-zip IOException should not delete cache")
    }

    @Test
    fun `extractFonts extracts only matching font files`() {
        val payload = "fontdata".toByteArray()
        val zip =
            makeZip(
                "maple.zip",
                mapOf(
                    "MapleMono-Regular.ttf" to payload,
                    "README.md" to "docs".toByteArray(),
                ),
            )
        val extractDir = File(tmpRoot, "extracted").apply { mkdirs() }
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)

        val extracted = FontInstaller.extractFonts(zip, extractDir, entry)

        assertEquals(1, extracted.size)
        assertEquals("MapleMono-Regular.ttf", extracted[0].name)
        assertTrue(extracted[0].exists())
    }

    @Test
    fun `extractFonts wraps No matching files in IOException with FontArchiveException cause`() {
        val zip =
            makeZip(
                "empty.zip",
                mapOf("README.md" to "docs".toByteArray()),
            )
        val extractDir = File(tmpRoot, "extracted-empty").apply { mkdirs() }
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)

        val thrown =
            runCatching { FontInstaller.extractFonts(zip, extractDir, entry) }
                .exceptionOrNull()

        assertTrue(thrown is IOException, "Expected IOException, got: $thrown")
        assertTrue(
            thrown.cause is FontArchiveException,
            "IOException cause should be FontArchiveException, got: ${thrown.cause}",
        )
        // Feed the wrapped exception back into extractionFailureKind to verify the full loop.
        assertEquals(
            FontInstaller.FailureKind.ASSET_NOT_FOUND,
            FontInstaller.extractionFailureKind(thrown, zip),
        )
    }

    @Test
    fun `copyToPlatformFontDir copies source files into dest dir`() {
        val destDir = File(tmpRoot, "fake-platform-fonts").apply { mkdirs() }
        val source = File(tmpRoot, "test-font.ttf").apply { writeBytes(ByteArray(16) { it.toByte() }) }

        val copied = FontInstaller.copyToPlatformFontDir(listOf(source), destDir = destDir)

        assertEquals(1, copied.size)
        assertEquals("test-font.ttf", copied[0].name)
        assertEquals(destDir.absolutePath, copied[0].parentFile.absolutePath)
        assertTrue(copied[0].exists(), "Copied file must exist in dest dir")
        assertEquals(source.length(), copied[0].length())
    }

    @Test
    fun `copyToPlatformFontDir throws AccessDeniedException when dest not writable`() {
        val destDir =
            File(tmpRoot, "readonly-dest").apply {
                mkdirs()
                setWritable(false)
            }
        val source = File(tmpRoot, "src.ttf").apply { writeBytes(ByteArray(4)) }

        try {
            val thrown =
                runCatching { FontInstaller.copyToPlatformFontDir(listOf(source), destDir = destDir) }
                    .exceptionOrNull()
            assertTrue(
                thrown is java.nio.file.AccessDeniedException,
                "Expected AccessDeniedException, got: $thrown",
            )
        } finally {
            destDir.setWritable(true)
        }
    }

    @Test
    fun `cleanupQuietly removes directory recursively`() {
        val dir =
            File(tmpRoot, "to-cleanup").apply {
                mkdirs()
                File(this, "nested.txt").writeText("hi")
            }
        assertTrue(dir.exists())

        FontInstaller.cleanupQuietly(dir)

        assertFalse(dir.exists(), "Directory should be removed")
    }

    @Test
    fun `applyOnly invokes FontPresetApplicator inside invokeLater`() {
        mockkStatic(ApplicationManager::class)
        mockkObject(FontPresetApplicator)
        val appMock = mockk<Application>(relaxed = true)
        every { ApplicationManager.getApplication() } returns appMock
        every { appMock.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        every { FontPresetApplicator.applyInstalled(any()) } answers { /* no-op */ }

        FontInstaller.applyOnly(FontPreset.AMBIENT, project = null)

        verify(exactly = 1) { FontPresetApplicator.applyInstalled(any()) }
    }

    @Test
    fun `resource installation records the files and leaves font preferences and the editor alone`() {
        val state = registrationState()
        val tasks = captureCachedInstallTasks()
        val graphics = mockInstalledFamily(whisper.familyName)

        val result = installResource(tasks)

        assertEquals(FontInstaller.InstallResult.Success(whisper.familyName), result)
        assertTrue(archiveContents.contentEquals(installedFont.readBytes()))
        assertTrue(whisper.familyName in state.installedFonts)
        assertContains(state.installedFontFiles.getValue(whisper.familyName), installedFont.absolutePath)
        assertEquals(FontPreset.NEON.name, state.fontPresetName)
        verify(exactly = 1) { graphics.registerFont(any()) }
        verify(exactly = 0) { FontPresetApplicator.applyInstalled(any()) }
        verify(exactly = 0) { Notifications.Bus.notify(any<Notification>(), null) }
    }

    @Test
    fun `a malformed archive font leaves the user's existing file and inventory intact`() {
        val state = registrationState()
        installedFont.parentFile.mkdirs()
        installedFont.writeText("existing font")

        val result = installResource(captureCachedInstallTasks()) as FontInstaller.InstallResult.Failure

        assertEquals(FontInstaller.FailureKind.REGISTER_FAILED, result.kind)
        assertEquals("existing font", installedFont.readText())
        assertTrue(state.installedFontFiles.isEmpty())
    }

    @Test
    fun `delete can proceed after reinstall finishes updating inventory`() {
        val state = registrationState()
        val family = whisper.familyName
        installedFont.parentFile.mkdirs()
        installedFont.writeText("existing font")
        state.installedFontFiles[family] = installedFont.absolutePath
        state.installedFonts.add(family)
        val tasks = captureCachedInstallTasks()
        mockInstalledFamily(family)
        val app = ApplicationManager.getApplication()
        val pending = mutableListOf<Runnable>()
        every { app.invokeLater(capture(pending)) } answers { }

        FontInstaller.install(whisper, acceptedInstallConsent(whisper), project = null, applyPreset = false) { }
        tasks.single().run(mockk(relaxed = true))
        val completeInstall = pending.removeFirst()
        var rejected: FontUninstaller.UninstallResult? = null
        try {
            FontUninstaller.uninstall(whisper.preset, project = null) { rejected = it }
            tasks.last().run(mockk(relaxed = true))
            assertTrue(installedFont.exists())
        } finally {
            completeInstall.run()
        }
        pending.removeFirst().run()
        assertTrue(rejected is FontUninstaller.UninstallResult.Failure)
        verify(exactly = 1) { Notifications.Bus.notify(any<Notification>(), null) }
        assertEquals(installedFont.absolutePath, state.installedFontFiles[family])

        every { FontPresetApplicator.revert(family) } answers { }
        FontUninstaller.uninstall(whisper.preset, project = null) { }
        tasks.last().run(mockk(relaxed = true))
        pending.single().run()
        assertFalse(installedFont.exists())
        assertTrue(state.installedFontFiles.isEmpty())
    }

    private fun mockInstalledFamily(family: String): GraphicsEnvironment {
        val graphics = mockk<GraphicsEnvironment>()
        val font = mockk<Font>()
        mockkStatic(Font::class, GraphicsEnvironment::class)
        every { Font.createFont(Font.TRUETYPE_FONT, any<InputStream>()) } returns font
        every { font.family } returns family
        every { GraphicsEnvironment.getLocalGraphicsEnvironment() } returns graphics
        every { graphics.registerFont(font) } returns true
        every { graphics.availableFontFamilyNames } returns arrayOf(family)
        return graphics
    }

    @Test
    fun `inventory installation keeps the resource task until the registration is recorded`() {
        val legacy = registrationState()
        val family = whisper.familyName
        val tasks = captureCachedInstallTasks()
        mockInstalledFamily(family)
        val consent = acceptedInstallConsent(whisper)
        val recorded = mutableListOf<(Boolean) -> Unit>()
        val results = mutableListOf<FontInstaller.InstallResult>()

        fun install() =
            FontInstaller.installForInventory(
                whisper,
                consent,
                project = null,
                record = { registration, complete ->
                    assertEquals(family, registration.family)
                    assertEquals(listOf(installedFont), registration.files)
                    recorded.add(complete)
                },
                onComplete = { results.add(it) },
            )

        install()
        tasks.single().run(mockk(relaxed = true))
        try {
            assertTrue(results.isEmpty())
            assertTrue(legacy.installedFontFiles.isEmpty())
            val overlapping = mutableListOf<FontInstaller.InstallResult>()
            FontInstaller.install(whisper, consent, project = null) { overlapping.add(it) }
            tasks.last().run(mockk(relaxed = true))
            val failure = assertIs<FontInstaller.InstallResult.Failure>(overlapping.single())
            assertEquals(FontInstaller.FailureKind.BUSY, failure.kind)
        } finally {
            recorded.single()(true)
        }
        assertEquals(FontInstaller.InstallResult.Success(family), results.single())

        install()
        tasks.last().run(mockk(relaxed = true))
        recorded.last()(false)
        val unconfirmed = assertIs<FontInstaller.InstallResult.Failure>(results.last())
        assertEquals(FontInstaller.FailureKind.INVENTORY_UNCONFIRMED, unconfirmed.kind)
        assertTrue(installedFont.isFile)
        assertTrue(legacy.installedFonts.isEmpty())
        verify(exactly = 0) { FontPresetApplicator.applyInstalled(any()) }
    }

    private fun captureCachedInstallTasks(): List<Task.Backgroundable> {
        makeZip("ayu-fonts/VictorMonoAll.zip", mapOf(installedFont.name to archiveContents))
        val tasks = mutableListOf<Task.Backgroundable>()
        val progress = mockk<ProgressManager>()
        mockkObject(FontInstaller)
        mockkStatic(PathManager::class, ProgressManager::class, Notifications.Bus::class)
        every { PathManager.getTempPath() } returns tmpRoot.absolutePath
        every { ProgressManager.getInstance() } returns progress
        every { progress.run(capture(tasks)) } answers { }
        every { FontInstaller.platformFontDir() } returns installedFont.parentFile
        every { Notifications.Bus.notify(any<Notification>(), null) } answers { }
        return tasks
    }

    private fun installResource(tasks: List<Task.Backgroundable>): FontInstaller.InstallResult {
        val consent = acceptedInstallConsent(whisper)
        val results = mutableListOf<FontInstaller.InstallResult>()
        FontInstaller.install(whisper, consent, project = null, applyPreset = false) { results.add(it) }
        tasks.single().run(mockk(relaxed = true))
        return results.single()
    }

    @Test
    fun `legacy installation applies the verified family after recording the files`() {
        val state = registrationState()
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
        val installed = File(tmpRoot, "MapleMono.ttf")
        val colors = mockk<EditorColorsManager>()
        mockkStatic(EditorColorsManager::class)
        every { EditorColorsManager.getInstance() } returns colors
        every { colors.globalScheme.editorFontName } returns entry.familyName
        every { FontPresetApplicator.applyInstalled(any()) } answers {
            assertContains(state.installedFontFiles.getValue(entry.familyName), installed.absolutePath)
        }
        val results = mutableListOf<FontInstaller.InstallResult>()

        FontInstaller.completeRegistration(
            entry,
            project = null,
            registration = FontInstaller.Registration(entry.familyName, listOf(installed), availableInJvm = true),
            applyPreset = true,
        ) { results.add(it) }

        verify(exactly = 1) { FontPresetApplicator.applyInstalled(match { it.preset == entry.preset }) }
        verify(exactly = 1) { colors.globalScheme.editorFontName }
        val success = FontInstaller.InstallResult.Success(entry.familyName)
        assertEquals(listOf<FontInstaller.InstallResult>(success), results)
    }

    private fun registrationState(): AyuIslandsState {
        mockkStatic(ApplicationManager::class)
        mockkObject(AyuIslandsSettings.Companion, FontPresetApplicator)
        val app = mockk<Application>(relaxed = true)
        every { ApplicationManager.getApplication() } returns app
        every { app.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        val service = mockk<AyuIslandsSettings>()
        val state = AyuIslandsState().apply { fontPresetName = FontPreset.NEON.name }
        every { AyuIslandsSettings.getInstance() } returns service
        every { service.state } returns state
        every { FontPresetApplicator.applyInstalled(any()) } answers { }
        return state
    }

    @Test
    fun `install with matching consent queues background task`() {
        mockkStatic(ProgressManager::class)
        val progressMgr = mockk<ProgressManager>(relaxed = true)
        every { ProgressManager.getInstance() } returns progressMgr
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
        val consent = acceptedInstallConsent(entry)

        FontInstaller.install(entry, consent, project = null) { }

        verify(exactly = 1) { progressMgr.run(any<Task.Backgroundable>()) }
    }

    @Test
    fun `install without a license reports premium required without queuing work`() {
        every { LicenseChecker.isLicensedOrGrace() } returns false
        mockkStatic(ProgressManager::class)
        mockkStatic(ApplicationManager::class)
        mockkStatic(Notifications.Bus::class)
        val progressManager = mockk<ProgressManager>(relaxed = true)
        val application = mockk<Application>(relaxed = true)
        every { ProgressManager.getInstance() } returns progressManager
        every { ApplicationManager.getApplication() } returns application
        every { application.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        every { Notifications.Bus.notify(any<Notification>(), null) } answers { }
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
        val consent = acceptedInstallConsent(entry)
        var result: FontInstaller.InstallResult? = null

        FontInstaller.install(entry, consent, project = null) { result = it }

        val failure = assertNotNull(result) as FontInstaller.InstallResult.Failure
        assertEquals(FontInstaller.FailureKind.PREMIUM_REQUIRED, failure.kind)
        assertTrue(failure.message.contains("license", ignoreCase = true))
        verify(exactly = 0) { progressManager.run(any<Task.Backgroundable>()) }
    }

    @Test
    fun `install queued task reports asset missing when cached archive lacks font file`() {
        mockkStatic(ProgressManager::class)
        mockkStatic(PathManager::class)
        mockkStatic(ApplicationManager::class)
        mockkStatic(Notifications.Bus::class)
        val progressMgr = mockk<ProgressManager>(relaxed = true)
        val appMock = mockk<Application>(relaxed = true)
        val capturedTasks = mutableListOf<Task.Backgroundable>()
        every { ProgressManager.getInstance() } returns progressMgr
        every { progressMgr.run(any<Task.Backgroundable>()) } answers {
            capturedTasks += firstArg<Task.Backgroundable>()
        }
        every { PathManager.getTempPath() } returns tmpRoot.absolutePath
        every { ApplicationManager.getApplication() } returns appMock
        every { appMock.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        every { Notifications.Bus.notify(any<Notification>(), null) } answers { }
        val entry = FontCatalog.requirePreset(FontPreset.WHISPER)
        val consent = acceptedInstallConsent(entry)
        // Seed the exact cache path cachedZipFile derives from fallbackUrl; the existing
        // non-empty zip keeps downloadZip offline and drives extraction into ASSET_NOT_FOUND.
        val cachedZip = makeZip("ayu-fonts/VictorMonoAll.zip", mapOf("README.md" to "docs".toByteArray()))
        assertEquals(cachedZip.absolutePath, FontInstaller.cachedZipFile(entry.fallbackUrl, entry.preset).absolutePath)
        var result: FontInstaller.InstallResult? = null

        FontInstaller.install(entry, consent, project = null) { result = it }
        capturedTasks.single().run(mockk(relaxed = true))

        val completedResult = assertNotNull(result, "Install task should report a result")
        assertTrue(
            completedResult is FontInstaller.InstallResult.Failure,
            "Expected install failure, got: $completedResult",
        )
        assertEquals(FontInstaller.FailureKind.ASSET_NOT_FOUND, completedResult.kind)
        verify(exactly = 1) {
            Notifications.Bus.notify(
                match<Notification> {
                    it.type == NotificationType.ERROR &&
                        it.content.contains("GitHub didn't return the expected asset")
                },
                null,
            )
        }
    }

    @Test
    fun `install with mismatched consent fails before queuing background task`() {
        mockkStatic(ProgressManager::class)
        val progressMgr = mockk<ProgressManager>(relaxed = true)
        every { ProgressManager.getInstance() } returns progressMgr
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
        val consent = acceptedInstallConsent(FontCatalog.requirePreset(FontPreset.WHISPER))

        val error =
            assertFailsWith<IllegalArgumentException> {
                FontInstaller.install(entry, consent, project = null) { }
            }

        assertContains(error.message.orEmpty(), "Install consent does not match")
        verify(exactly = 0) { progressMgr.run(any<Task.Backgroundable>()) }
    }

    @Test
    fun `install rejects copied catalog entry before queuing background task`() {
        mockkStatic(ProgressManager::class)
        val progressMgr = mockk<ProgressManager>(relaxed = true)
        every { ProgressManager.getInstance() } returns progressMgr
        val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
        val copiedEntry = entry.copy()
        val consent = acceptedInstallConsent(entry)

        val error =
            assertFailsWith<IllegalArgumentException> {
                FontInstaller.install(copiedEntry, consent, project = null) { }
            }

        assertContains(error.message.orEmpty(), "canonical entry")
        verify(exactly = 0) { progressMgr.run(any<Task.Backgroundable>()) }
    }

    @Test
    fun `applyOnly invokes applicator with CUSTOM-decoded settings for non-curated preset`() {
        // Assert applicator runs with the RIGHT preset, not any preset. An
        // earlier version used `any()` and would pass on a future refactor
        // that called `apply` with WHISPER instead of CUSTOM.
        mockkStatic(ApplicationManager::class)
        mockkStatic(Notifications.Bus::class)
        mockkObject(FontPresetApplicator)
        val appMock = mockk<Application>(relaxed = true)
        every { ApplicationManager.getApplication() } returns appMock
        every { appMock.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        every { FontPresetApplicator.applyInstalled(any()) } answers { /* no-op */ }
        every { Notifications.Bus.notify(any<Notification>(), null) } answers { }

        FontInstaller.applyOnly(FontPreset.CUSTOM, project = null)

        // Hard-coded "JetBrains Mono" rather than `FontPreset.CUSTOM.fontFamily`
        // so the test fails loudly if either side (preset constant OR apply call)
        // moves independently. Coupling to the same enum field both sides would
        // weaken the lock to "they happen to agree right now".
        verify(exactly = 1) {
            FontPresetApplicator.applyInstalled(match { it.fontFamily == "JetBrains Mono" })
        }
        // Success path — no notification (the "couldn't apply" notification is
        // for the catch branch, not the happy path).
        verify(exactly = 0) { Notifications.Bus.notify(any<Notification>(), null) }
    }

    @Test
    fun `applyOnly emits generic notification when applicator throws and preset is non-curated`() {
        // When entry is null AND apply throws, the user clicked something that
        // visibly failed. An earlier version left this path silent (log only);
        // the current contract emits a generic notification pointing to manual
        // recovery (Settings → Editor → Font). Lock that contract.
        mockkStatic(ApplicationManager::class)
        mockkStatic(Notifications.Bus::class)
        mockkObject(FontPresetApplicator)
        val appMock = mockk<Application>(relaxed = true)
        every { ApplicationManager.getApplication() } returns appMock
        every { appMock.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        every { FontPresetApplicator.applyInstalled(any()) } throws RuntimeException("boom")
        every { Notifications.Bus.notify(any<Notification>(), null) } answers { }

        FontInstaller.applyOnly(FontPreset.CUSTOM, project = null)

        verify(exactly = 1) {
            Notifications.Bus.notify(
                match<Notification> {
                    it.content.contains("Settings") && it.content.contains("Editor")
                },
                null,
            )
        }
    }

    @Test
    fun `applyOnly notifies user when apply fails (regression for silent warn)`() {
        mockkStatic(ApplicationManager::class)
        mockkStatic(Notifications.Bus::class)
        mockkObject(FontPresetApplicator)
        val appMock = mockk<Application>(relaxed = true)
        every { ApplicationManager.getApplication() } returns appMock
        every { appMock.invokeLater(any()) } answers { firstArg<Runnable>().run() }
        every { FontPresetApplicator.applyInstalled(any()) } throws RuntimeException("boom")
        every { Notifications.Bus.notify(any(), null) } answers { }

        FontInstaller.applyOnly(FontPreset.AMBIENT, project = null)

        verify(exactly = 1) {
            Notifications.Bus.notify(
                match<Notification> { it.content.contains("Editor → Font") },
                null,
            )
        }
    }

    // ---- persistFontState ----

    private fun stubPersistFontStateSettings(state: AyuIslandsState = AyuIslandsState()): AyuIslandsState {
        mockkObject(AyuIslandsSettings.Companion)
        val settings = AyuIslandsSettings().apply { loadState(state) }
        every { AyuIslandsSettings.getInstance() } returns settings
        return state
    }

    @Test
    fun `persistFontState recordsWrittenPaths`() {
        val state = stubPersistFontStateSettings()
        val files =
            listOf(
                File("/tmp/fonts/MapleMono-Regular.ttf"),
                File("/tmp/fonts/MapleMono-Italic.ttf"),
            )

        FontInstaller.persistFontState("Maple Mono", files)

        assertEquals(
            "/tmp/fonts/MapleMono-Regular.ttf\n/tmp/fonts/MapleMono-Italic.ttf",
            state.installedFontFiles["Maple Mono"],
        )
    }

    @Test
    fun `persistFontState stillWritesInstalledFonts`() {
        val state = stubPersistFontStateSettings()

        FontInstaller.persistFontState("Victor Mono", listOf(File("/tmp/victor.ttf")))

        assertTrue(state.installedFonts.contains("Victor Mono"))
    }

    @Test
    fun `persistFontState overwritesStaleFilePaths`() {
        val state = stubPersistFontStateSettings()
        state.installedFontFiles["Maple Mono"] = "/old/stale/path.ttf"

        FontInstaller.persistFontState("Maple Mono", listOf(File("/new/MapleMono.ttf")))

        assertEquals("/new/MapleMono.ttf", state.installedFontFiles["Maple Mono"])
        assertFalse(state.installedFontFiles["Maple Mono"]!!.contains("old/stale"))
    }

    @Test
    fun `persistFontState emptyFilesList clearsPathEntry`() {
        val state = stubPersistFontStateSettings()

        FontInstaller.persistFontState("Maple Mono", emptyList())

        assertEquals("", state.installedFontFiles["Maple Mono"])
    }

    @Test
    fun `persistFontState removesFromExplicitlyUninstalledFonts`() {
        val state = stubPersistFontStateSettings()
        state.explicitlyUninstalledFonts.add("Maple Mono")

        FontInstaller.persistFontState("Maple Mono", listOf(File("/tmp/MapleMono.ttf")))

        assertFalse(state.explicitlyUninstalledFonts.contains("Maple Mono"))
    }
}
