package dev.ayuislands.glow.waveform

import java.awt.Rectangle
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WaveformTrackPropertyTest {
    @Test
    fun `perimeter is closed with monotonic distance and outward unit normals`() {
        val track =
            Rectangle(0, 0, 240, 160).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )

        assertTrue(track.isClosed)
        assertTrue(track.samples.size > 100)
        assertEquals(0f, track.samples.first().distance)
        assertTrue(track.samples.zipWithNext().all { (first, second) -> second.distance > first.distance })
        assertTrue(track.length > track.samples.last().distance)
        assertTrue(track.samples.all { it.hasUnitNormal() })

        with(track.samples.first()) {
            assertEquals(0f, normalX, 0.001f)
            assertEquals(-1f, normalY, 0.001f)
        }
        assertTrue(track.samples.any { it.normalX > 0.999f }, "right edge normal must point outward")
        assertTrue(track.samples.any { it.normalY > 0.999f }, "bottom edge normal must point outward")
        assertTrue(track.samples.any { it.normalX < -0.999f }, "left edge normal must point outward")
    }

    @Test
    fun `occupied tabs on an offset pane mask both upper arcs without changing the perimeter`() {
        val pane = Rectangle(37, 23, 48, 36)

        fun track(spans: List<IntRange>) =
            pane.toWaveformTrack(
                margin = 4f,
                arcRadius = 4f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
                occupiedTopSpans = spans,
            )

        val clear = track(emptyList())
        val occupied = track(listOf(4..44))

        assertEquals(68, clear.samples.size)
        assertTrue(clear.samples.all { it.amplitudeMask == 1f })
        // Sixteen top samples, four along the upper right arc, then the upper left arc closes the loop.
        val expected =
            clear.samples.mapIndexed { index, sample ->
                if (index !in 20..<64) sample.copy(amplitudeMask = 0f) else sample
            }
        assertEquals(expected, occupied.samples)
        var distance = 0f
        for (index in clear.samples.indices) {
            val next = (index + 1) % clear.samples.size
            assertEquals(distance, clear.samples[index].distance)
            distance += clear.samples[index].separationFrom(clear.samples[next]).toFloat()
        }
        assertEquals(distance, clear.length)
        assertEquals(distance, occupied.length)
    }

    @Test
    fun `occupied top spans mask only the signal with smooth shoulders`() {
        val track =
            Rectangle(0, 0, 600, 240).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
                occupiedTopSpans = listOf(0..220),
            )
        val topEdge = track.samples.filter { with(it) { normalY < -0.999f && normalX in -0.001f..0.001f } }
        val shoulders = track.samples.filter { it.amplitudeMask > 0f && it.amplitudeMask < 1f }

        assertTrue(topEdge.isNotEmpty())
        assertTrue(topEdge.filter { it.x <= 220f }.all { it.amplitudeMask == 0f })
        assertTrue(topEdge.any { with(it) { x >= 300f && amplitudeMask == 1f } })
        assertTrue(shoulders.isNotEmpty())
        assertTrue(track.samples.all { it.amplitudeMask in 0f..1f })
        assertTrue(track.samples.any { it.amplitudeMask == 1f })
    }

    @Test
    fun `empty occupancy anchors the signal at two thirds of the top edge`() {
        val track =
            Rectangle(0, 0, 900, 400).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )

        with(track.sampleNearest(track.signalAnchorDistance)) {
            assertEquals(600f, x, 3f)
            assertEquals(16f, y, 0.1f)
        }
    }

    @Test
    fun `largest free top span centers a full complex`() {
        val direction = TravelDirection.CLOCKWISE
        val track =
            Rectangle(0, 0, 900, 400).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = direction,
                occupiedTopSpans = listOf(0..300, 700..899),
            )

        with(track.visibleTraceMidpoint(direction)) {
            assertEquals(500f, x, 3f)
            assertEquals(16f, y, 0.1f)
        }
        assertEquals(DEFAULT_TRACE_LENGTH.toFloat(), track.signalSpan * TRACE_PHASE_SPAN, 0.1f)
    }

    @Test
    fun `moving trace stays centered inside a free top span in both directions`() {
        for (direction in TravelDirection.entries) {
            val config = WaveformConfig(traceLength = 360)
            val track =
                Rectangle(0, 0, 900, 400).toWaveformTrack(
                    margin = 16f,
                    arcRadius = 12f,
                    config = config,
                    direction = direction,
                    occupiedTopSpans = listOf(0..300, 700..899),
                )
            with(track.visibleTraceEndpoints(direction)) {
                val midpoint = track.sampleAt((first.distance + second.distance) / 2f)
                assertTrue(first.x in 301f..700f, "$direction trace start escaped the free span")
                assertTrue(second.x in 301f..700f, "$direction trace end escaped the free span")
                assertEquals(500f, midpoint.x, 3f)
            }
        }
    }

    @Test
    fun `tab occupancy moves the perimeter trace to the right edge without changing its length`() {
        for (direction in TravelDirection.entries) {
            val config = WaveformConfig(traceLength = 360)
            val roomyTrack =
                Rectangle(0, 0, 900, 400).toWaveformTrack(
                    margin = 16f,
                    arcRadius = 12f,
                    config = config,
                    direction = direction,
                    occupiedTopSpans = listOf(0..300, 700..899),
                )
            val crowdedTrack =
                Rectangle(0, 0, 900, 400).toWaveformTrack(
                    margin = 16f,
                    arcRadius = 12f,
                    config = config,
                    direction = direction,
                    occupiedTopSpans = listOf(0..400, 650..899),
                )
            assertEquals(360f, roomyTrack.signalSpan * TRACE_PHASE_SPAN, 0.1f)
            assertEquals(360f, crowdedTrack.signalSpan * TRACE_PHASE_SPAN, 0.1f)
            assertTrue(roomyTrack.sampleNearest(roomyTrack.signalAnchorDistance).normalY < -0.999f)
            assertTrue(crowdedTrack.sampleNearest(crowdedTrack.signalAnchorDistance).normalX > 0.999f)
        }
    }

    @Test
    fun `top gaps below minimum move the anchor to the upper right edge`() {
        val direction = TravelDirection.CLOCKWISE
        val traceLength = 167
        val track =
            Rectangle(0, 0, 500, 360).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config =
                    WaveformConfig(
                        baseline = WaveformBaseline.OUTSIDE,
                        traceLength = traceLength,
                    ),
                direction = direction,
                occupiedTopSpans = listOf(0..170, 290..499),
            )

        with(track.visibleTraceMidpoint(direction)) {
            assertEquals(484f, x, 0.1f)
            assertEquals(120f, y, 2f)
        }
        assertEquals(
            traceLength.toFloat().coerceAtMost(track.length * 0.3f),
            track.signalSpan * TRACE_PHASE_SPAN,
            0.1f,
        )
    }

    @Test
    fun `right edge keeps a fitting trace on its straight segment in both directions`() {
        val bounds = Rectangle(40, 20, 900, 400)
        val margin = 16f
        val radius = 12f
        val traceLength = 240

        for (direction in TravelDirection.entries) {
            val track =
                bounds.toWaveformTrack(
                    margin = margin,
                    arcRadius = radius,
                    config = WaveformConfig(traceLength = traceLength),
                    direction = direction,
                    occupiedTopSpans = listOf(0..400, 600..899),
                )
            with(track.visibleTraceMidpoint(direction)) {
                assertEquals(bounds.maxX.toFloat() - margin, x, 0.1f)
                assertEquals(bounds.y + margin + radius + traceLength / 2f, y, 0.1f)
            }
            with(track.visibleTraceEndpoints(direction)) {
                assertTrue(first.normalX > 0.999f, "$direction trace start escaped the right edge")
                assertTrue(second.normalX > 0.999f, "$direction trace end escaped the right edge")
            }
        }
    }

    @Test
    fun `right edge preserves the requested midpoint when the trace cannot fit in both directions`() {
        val bounds = Rectangle(40, 20, 900, 400)
        val margin = 16f
        val radius = 12f
        val traceLength = 360

        for (direction in TravelDirection.entries) {
            val track =
                bounds.toWaveformTrack(
                    margin = margin,
                    arcRadius = radius,
                    config = WaveformConfig(traceLength = traceLength),
                    direction = direction,
                    occupiedTopSpans = listOf(0..400, 650..899),
                )
            assertTrue(traceLength > bounds.height - 2f * (margin + radius))
            with(track.visibleTraceMidpoint(direction)) {
                assertEquals(bounds.maxX.toFloat() - margin, x, 0.1f)
                assertEquals(bounds.y + bounds.height / 3f, y, 1f)
            }
        }
    }

    @Test
    fun `complex span is capped at thirty percent of a small perimeter`() {
        val track =
            Rectangle(0, 0, 180, 120).toWaveformTrack(
                margin = 8f,
                arcRadius = 8f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )

        assertEquals(track.length * 0.3f, track.signalSpan * TRACE_PHASE_SPAN, 0.1f)
    }

    @Test
    fun `perimeter trace keeps the configured span on large islands`() {
        val compactTrack =
            Rectangle(0, 0, 256, 1_323).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(traceLength = 360),
                direction = TravelDirection.CLOCKWISE,
            )
        val wideTrack =
            Rectangle(0, 0, 1_498, 1_323).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(traceLength = 360),
                direction = TravelDirection.CLOCKWISE,
            )

        assertEquals(360f, compactTrack.signalSpan * TRACE_PHASE_SPAN, 0.1f)
        assertEquals(360f, wideTrack.signalSpan * TRACE_PHASE_SPAN, 0.1f)
    }

    @Test
    fun `perimeter trace clamps raw configured lengths before rendering`() {
        val minimum =
            Rectangle(0, 0, 1_498, 1_323).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(traceLength = Int.MIN_VALUE),
                direction = TravelDirection.CLOCKWISE,
            )
        val maximum =
            Rectangle(0, 0, 1_498, 1_323).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(traceLength = Int.MAX_VALUE),
                direction = TravelDirection.CLOCKWISE,
            )

        assertEquals(
            MIN_TRACE_LENGTH.toFloat(),
            minimum.signalSpan * TRACE_PHASE_SPAN,
            0.1f,
        )
        assertEquals(
            MAX_TRACE_LENGTH.toFloat(),
            maximum.signalSpan * TRACE_PHASE_SPAN,
            0.1f,
        )
    }

    @Test
    fun `bounds smaller than the outward margin produce an empty track`() {
        val track =
            Rectangle(0, 0, 20, 20).toWaveformTrack(
                margin = 12f,
                arcRadius = 8f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )

        assertTrue(track.samples.isEmpty())
        assertEquals(0f, track.length)
        assertTrue(!track.isClosed)
    }

    @Test
    fun `zero radius track keeps one strictly increasing representation of each corner`() {
        val track =
            Rectangle(0, 0, 240, 160).toWaveformTrack(
                margin = 16f,
                arcRadius = 0f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )

        assertTrue(track.samples.zipWithNext().all { (first, second) -> first.distance < second.distance })
        assertTrue(track.samples.last().distance < track.length)
    }

    @Test
    fun `interpolated samples remain distinct and continuous across the track seam`() {
        val track =
            Rectangle(0, 0, 240, 160).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )
        val distances = listOf(track.length - 0.75f, track.length - 0.25f, 0.25f, 0.75f)
        val samples = distances.map(track::sampleAt)

        assertEquals(distances[0], samples[0].distance, 0.001f)
        assertEquals(distances[1], samples[1].distance, 0.001f)
        assertEquals(distances[2], samples[2].distance, 0.001f)
        assertEquals(distances[3], samples[3].distance, 0.001f)
        assertTrue(samples.zipWithNext().all { (first, second) -> first.separationFrom(second) in 0.1..1.0 })
        assertTrue(samples.all { it.hasUnitNormal() })
    }

    @Test
    fun `translation preserves track geometry while shifting every sample`() {
        val track =
            Rectangle(0, 0, 240, 160).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )
        val originalFirst = track.samples.first()

        val translated = track.translated(deltaX = 41f, deltaY = -13f)

        assertEquals(track.length, translated.length)
        assertEquals(track.signalAnchorDistance, translated.signalAnchorDistance)
        assertEquals(track.signalSpan, translated.signalSpan)
        assertEquals(originalFirst, track.samples.first())
        assertEquals(track.samples.size, translated.samples.size)
        for (index in track.samples.indices) {
            with(track.samples[index]) {
                assertEquals(copy(x = x + 41f, y = y - 13f), translated.samples[index])
            }
        }
    }

    @Test
    fun `traversal follows each direction in ordered two pixel samples`() {
        val track =
            Rectangle(0, 0, 240, 160).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )
        val startDistance = track.length - 3f
        val travelDistance = 7f

        for (direction in TravelDirection.entries) {
            val traversal = track.traversal(startDistance, travelDistance, direction)
            val expectedEnd = track.sampleAt(startDistance + travelDistance * direction.travelSign)

            assertEquals(5, traversal.size)
            assertEquals(track.sampleAt(startDistance), traversal.first())
            assertEquals(expectedEnd, traversal.last())
            assertTrue(
                traversal.zipWithNext().all { (first, second) ->
                    val directedDistance =
                        if (direction == TravelDirection.CLOCKWISE) {
                            (second.distance - first.distance + track.length) % track.length
                        } else {
                            (first.distance - second.distance + track.length) % track.length
                        }
                    directedDistance in 0f..2f
                },
            )
        }
    }

    @Test
    fun `traversal rejects open tracks and negative distance`() {
        val closed =
            Rectangle(0, 0, 240, 160).toWaveformTrack(
                margin = 16f,
                arcRadius = 12f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )
        val open =
            Rectangle(0, 0, 20, 20).toWaveformTrack(
                margin = 12f,
                arcRadius = 8f,
                config = WaveformConfig(),
                direction = TravelDirection.CLOCKWISE,
            )

        assertFailsWith<IllegalArgumentException> {
            open.traversal(0f, 10f, TravelDirection.CLOCKWISE)
        }
        assertFailsWith<IllegalArgumentException> {
            closed.traversal(0f, -1f, TravelDirection.CLOCKWISE)
        }
    }

    @Test
    fun `interpolation rejects a track that does not start at distance zero`() {
        val invalidTrack =
            WaveformTrack(
                samples =
                    listOf(
                        WaveformSample(0f, 0f, 0f, -1f, 1f, 1f),
                        WaveformSample(1f, 0f, 0f, -1f, 2f, 1f),
                    ),
                length = 3f,
                signalAnchorDistance = 0f,
                signalSpan = 1f,
            )

        assertFailsWith<IllegalStateException> { invalidTrack.sampleAt(0f) }
    }

    private fun WaveformSample.hasUnitNormal(): Boolean = hypot(normalX.toDouble(), normalY.toDouble()) in 0.999..1.001

    private fun WaveformSample.separationFrom(other: WaveformSample): Double =
        hypot((other.x - x).toDouble(), (other.y - y).toDouble())

    private fun WaveformTrack.sampleNearest(distance: Float): WaveformSample =
        samples.minBy { sample -> kotlin.math.abs(sample.distance - distance) }

    private fun WaveformTrack.visibleTraceEndpoints(direction: TravelDirection): Pair<WaveformSample, WaveformSample> =
        sampleAt(signalAnchorDistance - WaveformPainter.R_PEAK_PHASE * signalSpan / direction.travelSign) to
            sampleAt(
                signalAnchorDistance +
                    (TRACE_PHASE_SPAN - WaveformPainter.R_PEAK_PHASE) * signalSpan / direction.travelSign,
            )

    private fun WaveformTrack.visibleTraceMidpoint(direction: TravelDirection): WaveformSample =
        sampleAt(
            signalAnchorDistance +
                (TRACE_PHASE_SPAN / 2f - TRACE_ANCHOR_PHASE) * signalSpan / direction.travelSign,
        )
}
