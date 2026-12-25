package dev.ayuislands.settings.mappings

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import dev.ayuislands.studio.StudioService
import dev.ayuislands.studio.persistence.AccentMappingsView

/** Reads the same confirmed mapping generation as Studio and the accent resolver. */
@Service(Service.Level.APP)
internal class AccentMappingsSettings {
    val state: AccentMappingsView?
        get() = service<StudioService>().application.acceptedMappings()

    companion object {
        fun getInstance(): AccentMappingsSettings = service()
    }
}
