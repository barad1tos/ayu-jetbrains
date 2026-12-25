package dev.ayuislands.font

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.application.Application
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FontUninstallerTest {
    @TempDir
    lateinit var directory: Path

    private val entry = FontCatalog.requirePreset(FontPreset.AMBIENT)
    private lateinit var fontDirectory: Path

    @BeforeTest
    fun setUp() {
        fontDirectory = Files.createDirectory(directory.resolve("Fonts"))
        mockkStatic(ApplicationManager::class, ProgressManager::class, Notifications.Bus::class)
        mockkObject(FontInstaller)
        every { FontInstaller.platformFontDir() } returns fontDirectory.toFile()
        every { Notifications.Bus.notify(any<Notification>(), null) } answers { }
        val app = mockk<Application>()
        every { ApplicationManager.getApplication() } returns app
        every { app.invokeLater(any<Runnable>()) } answers { firstArg<Runnable>().run() }
        every { app.executeOnPooledThread(any<Runnable>()) } answers {
            firstArg<Runnable>().run()
            mockk()
        }
        val progress = mockk<ProgressManager>()
        every { ProgressManager.getInstance() } returns progress
        every { progress.run(any<Task.Backgroundable>()) } answers {
            firstArg<Task.Backgroundable>().run(mockk(relaxed = true))
        }
    }

    @AfterTest
    fun tearDown() = unmockkAll()

    @Test
    fun `confirmed removal preserves an unrelated installed font`() {
        val tracked = Files.writeString(fontDirectory.resolve("Maple.ttf"), "tracked")
        val unrelated = Files.writeString(fontDirectory.resolve("Unrelated.ttf"), "unrelated")

        val result =
            remove(listOf(tracked)) { removal, record ->
                assertEquals(listOf(tracked.toString()), removal.files.map { it.path })
                completeFontRemoval(removal)
                record(true)
            }

        assertEquals(FontUninstaller.UninstallResult.Success(entry.familyName, 1), result)
        assertFalse(Files.exists(tracked))
        assertEquals("unrelated", Files.readString(unrelated))
    }

    @Test
    fun `a stored path outside the platform font directory blocks removal`() {
        val outside = Files.writeString(directory.resolve("protected.ttf"), "outside")
        val tracked = Files.writeString(fontDirectory.resolve("Maple.ttf"), "tracked")

        val result = remove(listOf(tracked, outside)) { _, _ -> error("Out-of-scope paths must not enter the journal") }

        assertIs<FontUninstaller.UninstallResult.Failure>(result)
        assertTrue(Files.exists(tracked))
        assertEquals("outside", Files.readString(outside))
    }

    @Test
    fun `unconfirmed removal leaves the file available to retry`() {
        val tracked = Files.writeString(fontDirectory.resolve("Maple.ttf"), "tracked")

        val result = remove(listOf(tracked)) { _, record -> record(false) }

        assertIs<FontUninstaller.UninstallResult.Failure>(result)
        assertEquals("tracked", Files.readString(tracked))
    }

    private fun remove(
        paths: List<Path>,
        record: (FontRemovalFiles, (Boolean) -> Unit) -> Unit,
    ): FontUninstaller.UninstallResult {
        val results = mutableListOf<FontUninstaller.UninstallResult>()
        FontUninstaller.uninstallFromInventory(
            preset = entry.preset,
            project = null,
            read = { FontUninstaller.Registration(entry.familyName, paths.map(Path::toString)) },
            record = record,
            onComplete = { results.add(it) },
        )
        return results.single()
    }
}
