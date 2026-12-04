package dev.ayuislands.accent

import com.intellij.openapi.application.Application
import io.mockk.every

internal class TestCgpService {
    private val state = TestCgpViewport(this)

    fun getState(): TestCgpViewport = state

    fun install(application: Application) {
        every { application.getService(CgpViewportProvider::class.java) } returns CgpViewportProvider(::getState)
    }
}

internal class TestCgpViewport(
    override val service: TestCgpService,
) : CgpViewportAccess {
    override val config: TestCgpViewport get() = this

    override fun readViewport(): CgpViewport = CgpViewport(viewportColor, viewportBorderColor, viewportBorderThickness)

    override fun writePart(
        part: CgpPart,
        target: CgpViewport,
    ) {
        when (part) {
            CgpPart.COLOR -> setViewportColor(target.color)
            CgpPart.BORDER -> setViewportBorderColor(target.border)
            CgpPart.THICKNESS -> setViewportBorderThickness(target.thickness)
        }
    }

    var shouldRejectNextBorder = false
    var shouldRejectNextThicknessAndRollbackBorder = false
    private var shouldRejectRollbackBorder = false

    var viewportColor: String = ""
        private set

    var viewportBorderColor: String = ""
        private set

    var viewportBorderThickness: Int = -1
        private set

    fun setViewportColor(value: String) {
        viewportColor = value
    }

    fun setViewportBorderColor(value: String) {
        viewportBorderColor = value
        if (shouldRejectNextBorder || shouldRejectRollbackBorder) {
            shouldRejectNextBorder = false
            shouldRejectRollbackBorder = false
            error("viewport border write rejected after mutation")
        }
    }

    fun setViewportBorderThickness(value: Int) {
        viewportBorderThickness = value
        if (shouldRejectNextThicknessAndRollbackBorder) {
            shouldRejectNextThicknessAndRollbackBorder = false
            shouldRejectRollbackBorder = true
            error("viewport thickness write rejected after mutation")
        }
    }
}
