package dev.ayuislands.glow

import java.lang.management.ManagementFactory
import java.util.Locale
import java.util.function.LongSupplier

/** Shares the first slow-frame warning between both operations on one Swing pane. */
internal class WaveformFrameTiming(
    private val warn: (String) -> Unit,
) {
    enum class Stage {
        PAINT,
        PREPARE,
    }

    private companion object {
        const val FRAME_BUDGET_MS = 16
        const val NANOS_PER_MILLISECOND = 1_000_000L
        val threadBean by lazy {
            ManagementFactory.getThreadMXBean().takeIf { it.isCurrentThreadCpuTimeSupported }
        }
    }

    var wallClock = LongSupplier(System::nanoTime)
    var cpuClock = LongSupplier { threadBean?.currentThreadCpuTime ?: -1L }
    private var reported = false

    inline fun <T> measure(
        stage: Stage,
        work: () -> T,
    ): T {
        if (reported) return work()
        val cpuStart = cpuNanos()
        val start = wallClock.asLong
        val result = work()
        val elapsed = wallClock.asLong - start
        reportIfSlow(stage, elapsed, cpuStart)
        return result
    }

    private fun cpuNanos(): Long =
        try {
            cpuClock.asLong
        } catch (_: UnsupportedOperationException) {
            -1L
        } catch (_: SecurityException) {
            -1L
        }

    private fun reportIfSlow(
        stage: Stage,
        elapsed: Long,
        cpuStart: Long,
    ) {
        if (reported || elapsed <= FRAME_BUDGET_MS * NANOS_PER_MILLISECOND) return
        val cpuEnd = if (cpuStart >= 0) cpuNanos() else -1L
        val cpu = if (cpuStart in 0L..cpuEnd) duration(cpuEnd - cpuStart) else "unavailable"
        reported = true
        val limit = "Waveform glow frame work exceeded ${FRAME_BUDGET_MS}ms"
        warn("$limit: ${duration(elapsed)} stage=${stage.name.lowercase()} cpu=$cpu")
    }

    private fun duration(nanos: Long): String = "%.2fms".format(Locale.ROOT, nanos.toDouble() / NANOS_PER_MILLISECOND)
}
