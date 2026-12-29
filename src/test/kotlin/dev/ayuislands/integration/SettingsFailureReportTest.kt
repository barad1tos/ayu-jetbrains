package dev.ayuislands.integration

import com.intellij.openapi.util.TraceableDisposable
import com.intellij.util.lang.CompoundRuntimeException
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readLines
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SettingsFailureReportTest {
    @TempDir
    lateinit var directory: Path
    private val selected = SettingsConfigurableIntegrationTest::testStudioSettingsOpensWithAnExternalTheme.name

    @Test
    fun `keeps a cause reachable only through an ordinary exception`() {
        val cause = IllegalArgumentException("private detail").apply { stackTrace = emptyArray() }
        val root = IllegalStateException("private wrapper", cause).apply { stackTrace = emptyArray() }

        assertEquals(
            "java.lang.IllegalStateException\njava.lang.IllegalArgumentException\n",
            settingsFailureTrace(root),
        )
    }

    @Test
    fun `reports structured disposal and sibling stacks once without exception text or paths`() {
        val report = directory.resolve("report.txt")
        val cleanup =
            assertFailsWith<RuntimeException> {
                TraceableDisposable(false).throwDisposalError("private attachment\n/path/to/project")
            }
        cleanup.stackTrace =
            arrayOf(
                StackTraceElement("fixture.Resource", "dispose", "/private/source.kt", LINE),
                StackTraceElement("fixture.Hidden", "/private/method", null, LINE),
                StackTraceElement("private/path", "leak", null, LINE),
                StackTraceElement("fixture.Hidden", "leak\nprivate", null, LINE),
            )
        val nested = IllegalArgumentException("private cause").apply { stackTrace = emptyArray() }
        val first = IllegalStateException("private message\nat fake.Frame.fake(fake.kt:1)", nested)
        first.stackTrace = arrayOf(StackTraceElement(javaClass.name, "<init>", null, LINE))
        nested.addSuppressed(first)
        val suppressed = AssertionError("private suppressed").apply { stackTrace = emptyArray() }
        first.addSuppressed(suppressed)
        cleanup.addSuppressed(nested)
        val failure = CompoundRuntimeException(listOf(first, cleanup)).apply { stackTrace = emptyArray() }

        val thrown = assertFails { runWithSettingsFailureReport(selected, report.toString()) { throw failure } }

        assertSame(failure, thrown)
        assertEquals("DisposalException", cleanup.javaClass.simpleName)
        assertEquals(
            listOf(
                "com.intellij.util.lang.CompoundRuntimeException",
                "java.lang.IllegalStateException",
                "  at ${javaClass.name}.<init>:$LINE",
                cleanup.javaClass.name,
                "  at fixture.Resource.dispose:$LINE",
                "java.lang.IllegalArgumentException",
                "java.lang.AssertionError",
            ),
            report.readLines(),
        )
        assertEquals(listOf(report), directory.listDirectoryEntries())
    }

    @Test
    fun `success another method and absent destination produce no report`() {
        val path = directory.resolve("report.txt").toString()
        var calls = 0
        runWithSettingsFailureReport(selected, path) { calls++ }
        assertEquals(1, calls)
        val failure = AssertionError("not for upload")
        val other = SettingsConfigurableIntegrationTest::testPluginRegistersStudioLifecycle.name
        assertSame(failure, assertFails { runWithSettingsFailureReport(other, path) { throw failure } })
        assertSame(failure, assertFails { runWithSettingsFailureReport(selected, null) { throw failure } })
        assertTrue(failure.suppressedExceptions.isEmpty())
        assertTrue(directory.listDirectoryEntries().isEmpty())
    }

    @Test
    fun `reporting failures keep the original failure and leave no partial file`() {
        val existing = directory.resolve("existing.txt")
        existing.writeText("untouched")
        for (path in listOf(existing, directory.resolve("missing/report.txt"))) {
            val failure = object : RuntimeException(null, null, false, true) {}
            val buffer = ByteArrayOutputStream()
            val thrown =
                PrintStream(buffer, true, Charsets.UTF_8).use { errors ->
                    assertFails { runWithSettingsFailureReport(selected, path.toString(), errors) { throw failure } }
                }
            assertSame(failure, thrown)
            assertEquals("Could not save the Settings failure report", buffer.toString(Charsets.UTF_8).trimEnd())
        }
        assertEquals(listOf("untouched"), existing.readLines())
        assertEquals(listOf(existing), directory.listDirectoryEntries())
    }

    private companion object {
        const val LINE = 42
    }
}
