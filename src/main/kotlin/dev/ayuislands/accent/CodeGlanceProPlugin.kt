package dev.ayuislands.accent

import com.intellij.openapi.application.ApplicationManager
import com.nasller.codeglance.config.CodeGlanceConfig
import com.nasller.codeglance.config.CodeGlanceConfigService

/** Loaded through the optional CodeGlance Pro plugin descriptor. */
internal class CodeGlanceProPlugin : CgpViewportProvider {
    override fun current(): CgpViewportAccess? =
        ApplicationManager.getApplication().getService(CodeGlanceConfigService::class.java)?.let { service ->
            PluginViewportAccess(service, service.state)
        }
}

private class PluginViewportAccess(
    override val service: CodeGlanceConfigService,
    override val config: CodeGlanceConfig,
) : CgpViewportAccess {
    override fun readViewport(): CgpViewport =
        CgpViewport(config.viewportColor, config.viewportBorderColor, config.viewportBorderThickness)

    override fun writePart(
        part: CgpPart,
        target: CgpViewport,
    ) {
        when (part) {
            CgpPart.COLOR -> config.viewportColor = target.color
            CgpPart.BORDER -> config.viewportBorderColor = target.border
            CgpPart.THICKNESS -> config.viewportBorderThickness = target.thickness
        }
    }
}
