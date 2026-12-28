package dev.ayuislands.integration

import com.intellij.util.lang.CompoundRuntimeException
import java.io.PrintStream
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.io.path.Path
import kotlin.io.path.absolute
import kotlin.io.path.createTempFile
import kotlin.io.path.deleteIfExists
import kotlin.io.path.moveTo
import kotlin.io.path.writeText

/** Observe the whole fixture lifecycle and always propagate the original failure. */
internal fun runWithSettingsFailureReport(
    testName: String?,
    reportPath: String?,
    errors: PrintStream = System.err,
    runTest: () -> Unit,
) {
    if (reportPath.isNullOrBlank() ||
        testName != SettingsConfigurableIntegrationTest::testStudioSettingsOpensWithAnExternalTheme.name
    ) {
        return runTest()
    }
    val failure = runCatching(runTest).exceptionOrNull() ?: return
    runCatching { saveReport(reportPath, settingsFailureTrace(failure)) }.onFailure {
        errors.println("Could not save the Settings failure report")
    }
    throw failure
}

private fun saveReport(
    path: String,
    trace: String,
) {
    val report = Path(path).absolute()
    val partial = createTempFile(report.parent, "ayu-settings-", ".part")
    try {
        partial.writeText(trace)
        partial.moveTo(report)
    } finally {
        partial.deleteIfExists()
    }
}

private val className = Regex("""[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)*""")
private val methodName = Regex("""[A-Za-z_$][A-Za-z0-9_$-]*|<init>|<clinit>""")

/** Use only structured symbols. Throwable text and even frame file names can contain local paths. */
internal fun settingsFailureTrace(root: Throwable): String =
    buildString {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val pending = ArrayDeque<Throwable>()
        pending.addLast(root)
        while (pending.isNotEmpty()) {
            val failure = pending.removeFirst()
            if (!seen.add(failure)) continue
            val type = failure.javaClass.name
            appendLine(if (className.matches(type)) type else "Unknown exception")
            for (frame in failure.stackTrace) {
                if (className.matches(frame.className) && methodName.matches(frame.methodName)) {
                    appendLine("  at ${frame.className}.${frame.methodName}:${frame.lineNumber}")
                }
            }
            // CompoundRuntimeException.cause only exposes the first failure.
            if (failure is CompoundRuntimeException) pending.addAll(failure.exceptions)
            failure.cause?.let(pending::addLast)
            pending.addAll(failure.suppressedExceptions)
        }
    }
