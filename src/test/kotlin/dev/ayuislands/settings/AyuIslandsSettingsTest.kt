package dev.ayuislands.settings

import dev.ayuislands.glow.waveform.WaveformBaseline
import dev.ayuislands.glow.waveform.WaveformConfig
import kotlin.test.Test
import kotlin.test.assertEquals

class AyuIslandsSettingsTest {
    @Test
    fun `fresh settings use the calibrated ECG profile`() {
        val state = freshSettingsState()
        val waveform = WaveformConfig()

        assertEquals(waveform.movement.name, state.waveformDirection)
        assertEquals(waveform.baseline.name, state.waveformBaseline)
        assertEquals(waveform.traceDensity, state.waveformTraceDensity)
        assertEquals(waveform.traceLength, state.waveformTraceLength)
        assertEquals(waveform.amplitude, state.waveformAmplitude)
        assertEquals(waveform.intensity, state.waveformIntensity)
        assertEquals(waveform.loopSeconds, state.waveformLoopSeconds)
    }

    @Test
    fun `loading legacy settings preserves the existing ECG profile`() {
        val legacy = AyuIslandsState()

        assertEquals(WaveformBaseline.OUTSIDE.name, legacy.waveformBaseline)
        assertEquals(167, legacy.waveformTraceLength)
        assertEquals(10, legacy.waveformAmplitude)
        assertEquals(70, legacy.waveformIntensity)
        assertEquals(30f, legacy.waveformLoopSeconds)
    }
}
