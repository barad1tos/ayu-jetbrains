package dev.ayuislands.accent

import com.intellij.openapi.application.ApplicationManager

internal fun currentCodeGlanceViewport(): CgpViewportAccess? =
    ApplicationManager.getApplication()?.getService(CgpViewportProvider::class.java)?.current()

internal data class CgpViewport(
    val color: String,
    val border: String,
    val thickness: Int,
) {
    companion object {
        private const val AYU_BORDER_THICKNESS = 1

        fun fromAccent(color: String): CgpViewport = CgpViewport(color, color, AYU_BORDER_THICKNESS)
    }
}

internal fun interface CgpViewportProvider {
    fun current(): CgpViewportAccess?
}

internal interface CgpViewportAccess {
    val service: Any
    val config: Any

    fun readViewport(): CgpViewport

    fun writePart(
        part: CgpPart,
        target: CgpViewport,
    )
}

internal class CgpAccess(
    private val native: CgpViewportAccess,
) {
    fun readViewport(): CgpViewport = native.readViewport()

    fun isTarget(current: CgpViewportAccess?): Boolean =
        current != null && native.service === current.service && native.config === current.config

    fun writePart(
        part: CgpPart,
        target: CgpViewport,
    ) = native.writePart(part, target)
}

internal enum class CgpPart { COLOR, BORDER, THICKNESS }
