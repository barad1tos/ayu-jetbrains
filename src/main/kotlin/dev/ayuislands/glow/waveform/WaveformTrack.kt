package dev.ayuislands.glow.waveform

import java.awt.Rectangle
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One arc-length sample on an ordered waveform track. */
data class WaveformSample(
    val x: Float,
    val y: Float,
    val normalX: Float,
    val normalY: Float,
    val distance: Float,
    val amplitudeMask: Float,
)

/** Ordered samples of a closed perimeter or an open routed path. */
class WaveformTrack internal constructor(
    val samples: List<WaveformSample>,
    val length: Float,
    val signalAnchorDistance: Float,
    val signalSpan: Float,
    val isClosed: Boolean = true,
) {
    internal fun sampleAt(distance: Float): WaveformSample {
        require(samples.isNotEmpty()) { "Cannot sample an empty waveform track" }
        val sampledDistance =
            if (isClosed) {
                ((distance % length) + length) % length
            } else {
                distance.coerceIn(0f, length)
            }
        val foundIndex = samples.binarySearch { sample -> sample.distance.compareTo(sampledDistance) }
        if (foundIndex >= 0) return samples[foundIndex]

        val nextIndex = -foundIndex - 1
        check(nextIndex > 0) { "Waveform track samples must start at distance zero" }
        if (!isClosed && nextIndex == samples.size) return samples.last()
        val previous = samples[nextIndex - 1]
        val next = if (nextIndex == samples.size) samples.first() else samples[nextIndex]
        val nextDistance = if (nextIndex == samples.size) next.distance + length else next.distance
        val progress = (sampledDistance - previous.distance) / (nextDistance - previous.distance)
        return previous.interpolateTo(next, progress, sampledDistance)
    }

    private fun WaveformSample.interpolateTo(
        next: WaveformSample,
        progress: Float,
        sampledDistance: Float,
    ): WaveformSample {
        val blendedX = normalX + (next.normalX - normalX) * progress
        val blendedY = normalY + (next.normalY - normalY) * progress
        val normalLength = hypot(blendedX.toDouble(), blendedY.toDouble()).toFloat().coerceAtLeast(MIN_NORMAL_LENGTH)
        return WaveformSample(
            x = x + (next.x - x) * progress,
            y = y + (next.y - y) * progress,
            normalX = blendedX / normalLength,
            normalY = blendedY / normalLength,
            distance = sampledDistance,
            amplitudeMask = amplitudeMask + (next.amplitudeMask - amplitudeMask) * progress,
        )
    }

    internal fun translated(
        deltaX: Float,
        deltaY: Float,
    ): WaveformTrack =
        WaveformTrack(
            samples =
                samples.map { sample ->
                    sample.copy(
                        x = sample.x + deltaX,
                        y = sample.y + deltaY,
                    )
                },
            length = length,
            signalAnchorDistance = signalAnchorDistance,
            signalSpan = signalSpan,
            isClosed = isClosed,
        )

    internal fun traversal(
        startDistance: Float,
        travelDistance: Float,
        direction: TravelDirection,
    ): List<WaveformSample> {
        require(isClosed) { "Perimeter traversal requires a closed waveform track" }
        require(travelDistance >= 0f) { "Travel distance must not be negative" }
        val stepCount = ceil(travelDistance / ROUTE_SAMPLE_STEP).toInt().coerceAtLeast(1)
        return List(stepCount + 1) { index ->
            val offset = travelDistance * index / stepCount
            sampleAt(startDistance + offset * direction.travelSign)
        }
    }
}

private const val ROUTE_SAMPLE_STEP = 2f
private const val HALF_DIVISOR = 2f
private const val HALF_PI = PI / 2
private const val THREE_HALVES_PI = PI * 1.5
private const val MIN_NORMAL_LENGTH = 0.0001f

private fun WaveformSample.distanceTo(
    targetX: Float,
    targetY: Float,
): Float = hypot((targetX - x).toDouble(), (targetY - y).toDouble()).toFloat()

internal fun openWaveformTrack(samples: List<WaveformSample>): WaveformTrack {
    if (samples.isEmpty()) return WaveformTrack(emptyList(), 0f, 0f, 0f, isClosed = false)
    var distance = 0f
    val measured =
        samples.mapIndexed { index, sample ->
            if (index > 0) distance += samples[index - 1].distanceTo(sample.x, sample.y)
            sample.copy(distance = distance)
        }
    return WaveformTrack(measured, distance, 0f, 0f, isClosed = false)
}

internal fun Rectangle.toWaveformTrack(
    margin: Float,
    arcRadius: Float,
    config: WaveformConfig,
    direction: TravelDirection,
    occupiedTopSpans: List<IntRange> = emptyList(),
): WaveformTrack {
    val overlayBounds = this
    val left = overlayBounds.x + margin
    val top = overlayBounds.y + margin
    val right = overlayBounds.x + overlayBounds.width - margin
    val bottom = overlayBounds.y + overlayBounds.height - margin
    if (right <= left || bottom <= top) return WaveformTrack(emptyList(), 0f, 0f, 0f, isClosed = false)

    val radius =
        min(
            arcRadius.coerceAtLeast(0f),
            min((right - left) / HALF_DIVISOR, (bottom - top) / HALF_DIVISOR),
        )
    val builder = TrackBuilder(overlayBounds.x, occupiedTopSpans)
    builder.addLine(LineSpec(left + radius, top, right - radius, top, 0f, -1f), maskTop = true)
    builder.addArc(ArcSpec(right - radius, top + radius, radius, -HALF_PI, 0.0), maskTop = true)
    builder.addLine(LineSpec(right, top + radius, right, bottom - radius, 1f, 0f))
    builder.addArc(ArcSpec(right - radius, bottom - radius, radius, 0.0, HALF_PI))
    builder.addLine(LineSpec(right - radius, bottom, left + radius, bottom, 0f, 1f))
    builder.addArc(ArcSpec(left + radius, bottom - radius, radius, HALF_PI, PI))
    builder.addLine(LineSpec(left, bottom - radius, left, top + radius, -1f, 0f))
    builder.addArc(ArcSpec(left + radius, top + radius, radius, PI, THREE_HALVES_PI), maskTop = true)
    val track = builder.build()
    return track.withSignalGeometry(overlayBounds, margin, config, direction, occupiedTopSpans)
}

private fun signalMask(
    x: Float,
    occupiedSpans: List<IntRange>,
): Float =
    occupiedSpans.minOfOrNull { span ->
        when {
            x < span.first -> smoothStep((span.first - x) / MASK_SHOULDER)
            x > span.last -> smoothStep((x - span.last) / MASK_SHOULDER)
            else -> 0f
        }
    } ?: 1f

private fun WaveformTrack.withSignalGeometry(
    bounds: Rectangle,
    margin: Float,
    config: WaveformConfig,
    direction: TravelDirection,
    occupiedSpans: List<IntRange>,
): WaveformTrack {
    if (!isClosed) return this

    val top = bounds.y + margin
    val right = bounds.x + bounds.width - margin
    val bottom = bounds.y + bounds.height - margin
    val freeSpan = largestFreeSpan(bounds, occupiedSpans)
    val signalSpan =
        min(config.effectiveTraceLength.toFloat(), length * MAX_PERIMETER_FRACTION) /
            TRACE_PHASE_SPAN
    val visibleLength = signalSpan * TRACE_PHASE_SPAN
    val requiredTopSpan = max(MIN_TOP_SPAN.toFloat(), visibleLength)
    val useRightEdge =
        occupiedSpans.isNotEmpty() && (freeSpan == null || freeSpan.width < requiredTopSpan)
    val anchorX =
        when {
            useRightEdge -> right
            freeSpan != null -> freeSpan.center
            else -> bounds.x + bounds.width * FALLBACK_ANCHOR_FRACTION
        }
    val anchorY = if (useRightEdge) bounds.y + bounds.height * RIGHT_EDGE_FRACTION else top
    val requestedAnchorDistance = nearestDistance(anchorX, anchorY.coerceIn(top, bottom))
    val centeredAnchorDistance =
        if (useRightEdge) {
            rightEdgeCenter(requestedAnchorDistance, visibleLength)
        } else {
            requestedAnchorDistance
        }
    val anchorDistance =
        adjustedAnchorDistance(
            centeredAnchorDistance,
            length,
            freeSpan != null || useRightEdge,
            signalSpan,
            direction,
        )
    return WaveformTrack(samples, length, anchorDistance, signalSpan)
}

private fun adjustedAnchorDistance(
    centeredDistance: Float,
    trackLength: Float,
    shouldCenter: Boolean,
    signalSpan: Float,
    direction: TravelDirection,
): Float {
    if (!shouldCenter) {
        return centeredDistance
    }
    val centerOffset =
        direction.travelSign *
            (TRACE_PHASE_SPAN / HALF_DIVISOR - TRACE_ANCHOR_PHASE) *
            signalSpan
    val distance = centeredDistance - centerOffset
    return ((distance % trackLength) + trackLength) % trackLength
}

private fun largestFreeSpan(
    bounds: Rectangle,
    occupiedSpans: List<IntRange>,
): FreeSpan? {
    if (occupiedSpans.isEmpty() || bounds.width <= 0) return null

    val occupied =
        occupiedSpans
            .mapNotNull { span ->
                val start = max(0, span.first)
                val end = min(bounds.width - 1, span.last)
                if (start <= end) start..end else null
            }.sortedBy(IntRange::first)
    var cursor = 0
    val free = mutableListOf<FreeSpan>()
    for (span in occupied) {
        if (span.first > cursor) free += FreeSpan(cursor.toFloat(), span.first.toFloat())
        cursor = max(cursor, span.last + 1)
    }
    if (cursor < bounds.width) free += FreeSpan(cursor.toFloat(), bounds.width.toFloat())
    return free.maxByOrNull(FreeSpan::width)?.shifted(bounds.x.toFloat())
}

private fun WaveformTrack.nearestDistance(
    targetX: Float,
    targetY: Float,
): Float =
    samples
        .minBy { (x, y) ->
            val deltaX = x - targetX
            val deltaY = y - targetY
            deltaX * deltaX + deltaY * deltaY
        }.distance

private fun WaveformSample.isRightEdge(): Boolean = normalX == 1f && normalY == 0f

private fun WaveformTrack.rightEdgeCenter(
    requestedDistance: Float,
    visibleLength: Float,
): Float {
    val safeStart = samples.firstOrNull(WaveformSample::isRightEdge)?.distance ?: return requestedDistance
    val safeEnd = samples.lastOrNull(WaveformSample::isRightEdge)?.distance ?: return requestedDistance
    val halfLength = visibleLength / HALF_DIVISOR
    val minimumCenter = safeStart + halfLength
    val maximumCenter = safeEnd - halfLength
    return if (minimumCenter <= maximumCenter) {
        requestedDistance.coerceIn(minimumCenter, maximumCenter)
    } else {
        requestedDistance
    }
}

private data class FreeSpan(
    val start: Float,
    val end: Float,
) {
    val width: Int get() = (end - start).toInt()
    val center: Float get() = (start + end) / HALF_DIVISOR

    fun shifted(offset: Float): FreeSpan = FreeSpan(start + offset, end + offset)
}

private const val MASK_SHOULDER = 50f
private const val MIN_TOP_SPAN = 140
private const val MAX_PERIMETER_FRACTION = 0.3f
private const val FALLBACK_ANCHOR_FRACTION = 2f / 3f
private const val RIGHT_EDGE_FRACTION = 1f / 3f

private data class LineSpec(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val normalX: Float,
    val normalY: Float,
)

private data class ArcSpec(
    val centerX: Float,
    val centerY: Float,
    val radius: Float,
    val startAngle: Double,
    val endAngle: Double,
)

private class TrackBuilder(
    private val originX: Int,
    private val occupiedTopSpans: List<IntRange>,
) {
    private val samples = mutableListOf<WaveformSample>()

    fun addLine(
        spec: LineSpec,
        maskTop: Boolean = false,
    ) {
        val deltaX = spec.endX - spec.startX
        val deltaY = spec.endY - spec.startY
        val length = hypot(deltaX.toDouble(), deltaY.toDouble()).toFloat()
        if (length <= 0f) return
        val count = ceil(length / ROUTE_SAMPLE_STEP).toInt().coerceAtLeast(1)
        repeat(count) { index ->
            val progress = index.toFloat() / count
            addSample(
                x = spec.startX + deltaX * progress,
                y = spec.startY + deltaY * progress,
                normalX = spec.normalX,
                normalY = spec.normalY,
                maskTop = maskTop,
            )
        }
    }

    fun addArc(
        spec: ArcSpec,
        maskTop: Boolean = false,
    ) {
        val sweep = spec.endAngle - spec.startAngle
        val length = (sweep * spec.radius).toFloat()
        if (length <= 0f) return
        val count = ceil(length / ROUTE_SAMPLE_STEP).toInt().coerceAtLeast(1)
        repeat(count) { index ->
            val progress = index.toFloat() / count
            val angle = spec.startAngle + sweep * progress
            val normalX = cos(angle).toFloat()
            val normalY = sin(angle).toFloat()
            addSample(
                x = spec.centerX + spec.radius * normalX,
                y = spec.centerY + spec.radius * normalY,
                normalX = normalX,
                normalY = normalY,
                maskTop = maskTop,
            )
        }
    }

    private fun addSample(
        x: Float,
        y: Float,
        normalX: Float,
        normalY: Float,
        maskTop: Boolean,
    ) {
        val previous = samples.lastOrNull()
        val distance = if (previous == null) 0f else previous.distance + previous.distanceTo(x, y)
        val mask =
            if (maskTop && occupiedTopSpans.isNotEmpty()) {
                signalMask(x - originX, occupiedTopSpans).coerceIn(0f, 1f)
            } else {
                1f
            }
        samples += WaveformSample(x, y, normalX, normalY, distance, mask)
    }

    fun build(): WaveformTrack {
        if (samples.isEmpty()) return WaveformTrack(emptyList(), 0f, 0f, 0f, isClosed = false)
        val (x, y) = samples.first()
        val last = samples.last()
        val perimeter = last.distance + last.distanceTo(x, y)
        return WaveformTrack(samples, perimeter, 0f, 0f)
    }
}
