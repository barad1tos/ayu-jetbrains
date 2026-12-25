package dev.ayuislands.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import dev.ayuislands.glow.waveform.WaveformConfig
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.persistence.AyuSettingsView

/** The legacy service identity exposes the accepted Studio settings generation. */
@Service
internal class AyuIslandsSettings {
    val state: AyuSettingsView?
        get() = service<StudioService>().application.acceptedLegacyView()?.settings

    companion object {
        fun getInstance(): AyuIslandsSettings =
            ApplicationManager
                .getApplication()
                .getService(AyuIslandsSettings::class.java)
    }
}

internal fun freshSettingsState(): AyuIslandsState {
    val waveform = WaveformConfig()
    return AyuIslandsState().apply {
        waveformDirection = waveform.movement.name
        waveformBaseline = waveform.baseline.name
        waveformTraceDensity = waveform.traceDensity
        waveformTraceLength = waveform.traceLength
        waveformAmplitude = waveform.amplitude
        waveformIntensity = waveform.intensity
        waveformLoopSeconds = waveform.loopSeconds
    }
}
