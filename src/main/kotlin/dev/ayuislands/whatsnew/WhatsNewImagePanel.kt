package dev.ayuislands.whatsnew

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.ImageUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.ayuislands.ui.logicalImage
import java.awt.AlphaComposite
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Image
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.awt.image.ConvolveOp
import java.awt.image.Kernel
import javax.swing.JPanel

/**
 * Paints a slide screenshot with rounded corners and a soft directional drop
 * shadow. [fitTo] clips the width budget to the manifest cap and derives the height
 * from the original aspect ratio. Painting reuses a blurred shadow while the size is stable.
 *
 * Source images are expected to be "clean" — containing only window content,
 * with no gray desktop/IDE background captured around them. We intentionally
 * do NOT trim at runtime: that's been moved to a pre-production step
 * (the maintainer runs a small cropping utility against `resources/whatsnew/`
 * before committing PNGs). Runtime rendering stays simple and predictable.
 */
internal class WhatsNewImagePanel(
    image: Image,
    widthFactor: Float,
) : JPanel() {
    private val source: BufferedImage = toBufferedImage(image)
    private val aspectRatio: Double = source.height.toDouble() / source.width.toDouble()

    /**
     * Max logical width this slide should reach, after per-slide factor.
     * A factor of 1.0 = [DEFAULT_IMAGE_WIDTH]; 1.5 = 150% of that; etc.
     * The image never grows past this even on very wide IDE windows.
     */
    private val maxLogicalImageWidth: Int = computeMaxLogicalImageWidth(widthFactor)

    private var shadowCache: BufferedImage? = null
    private var shadowCacheW: Int = -1
    private var shadowCacheH: Int = -1

    init {
        isOpaque = false
        fitTo(Int.MAX_VALUE)
    }

    fun fitTo(availableWidth: Int) {
        val frameWidth = minOf(availableWidth, JBUI.scale(maxLogicalImageWidth + SHADOW_X_SPREAD))
        val imageWidth = (frameWidth - JBUI.scale(SHADOW_X_SPREAD)).coerceAtLeast(1)
        val imageHeight = (imageWidth * aspectRatio).toInt().coerceAtLeast(1)
        setMeasuredSize(Dimension(frameWidth, imageHeight + JBUI.scale(SHADOW_Y_SPREAD)))
    }

    override fun getMaximumSize(): Dimension = preferredSize

    override fun getMinimumSize(): Dimension = Dimension(0, preferredSize.height)

    override fun removeNotify() {
        super.removeNotify()
        shadowCache = null
        shadowCacheW = -1
        shadowCacheH = -1
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val g2 = graphics.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)

            val spreadX = JBUI.scale(SHADOW_X_SPREAD)
            val spreadY = JBUI.scale(SHADOW_Y_SPREAD)
            val imgW = (width - spreadX).coerceAtLeast(1)
            val imgH = (height - spreadY).coerceAtLeast(1)
            val arc = JBUI.scale(CORNER_ARC)

            g2.translate(spreadX / 2, JBUI.scale(SHADOW_BLUR_RADIUS - SHADOW_OFFSET_Y))
            val shadow = shadowFor(imgW, imgH)
            g2.drawImage(
                shadow,
                -JBUI.scale(SHADOW_BLUR_RADIUS) + JBUI.scale(SHADOW_OFFSET_X),
                -JBUI.scale(SHADOW_BLUR_RADIUS) + JBUI.scale(SHADOW_OFFSET_Y),
                null,
            )

            val clip =
                RoundRectangle2D.Float(
                    0f,
                    0f,
                    imgW.toFloat(),
                    imgH.toFloat(),
                    arc.toFloat(),
                    arc.toFloat(),
                )
            val oldClip = g2.clip
            g2.clip(clip)
            g2.drawImage(source, 0, 0, imgW, imgH, null)
            g2.clip = oldClip

            g2.color = BORDER_COLOR
            g2.drawRoundRect(0, 0, imgW - 1, imgH - 1, arc, arc)
        } finally {
            g2.dispose()
        }
    }

    private fun shadowFor(
        imgW: Int,
        imgH: Int,
    ): BufferedImage {
        val cached = shadowCache
        if (cached != null && shadowCacheW == imgW && shadowCacheH == imgH) return cached
        val fresh = buildBlurredShadow(imgW, imgH)
        shadowCache = fresh
        shadowCacheW = imgW
        shadowCacheH = imgH
        return fresh
    }

    private fun buildBlurredShadow(
        imgW: Int,
        imgH: Int,
    ): BufferedImage {
        val margin = JBUI.scale(SHADOW_BLUR_RADIUS)
        val totalW = imgW + margin * 2
        val totalH = imgH + margin * 2
        val shadow = UIUtil.createImage(this, totalW, totalH, BufferedImage.TYPE_INT_ARGB)
        val sg = shadow.createGraphics()
        try {
            sg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            sg.composite = AlphaComposite.Src
            sg.color = ColorUtil.toAlpha(SHADOW_COLOR, SHADOW_BASE_ALPHA)
            val arc = JBUI.scale(CORNER_ARC)
            sg.fillRoundRect(margin, margin, imgW, imgH, arc, arc)
        } finally {
            sg.dispose()
        }
        return gaussianBlur(shadow)
    }

    companion object {
        // Manifest factors scale the screenshot cap in logical pixels.
        private const val DEFAULT_IMAGE_WIDTH = 800
        private const val MIN_IMAGE_WIDTH = 200
        private const val MIN_WIDTH_FACTOR = 0.3f
        private const val MAX_WIDTH_FACTOR = 2.0f

        /**
         * Pure size math: clamp [widthFactor] into the valid range, multiply by
         * [DEFAULT_IMAGE_WIDTH], and floor at [MIN_IMAGE_WIDTH] so a manifest
         * specifying an absurdly small factor still renders something visible.
         * Extracted for unit testing without instantiating the Swing panel.
         */
        @JvmStatic
        internal fun computeMaxLogicalImageWidth(widthFactor: Float): Int =
            (DEFAULT_IMAGE_WIDTH * widthFactor.coerceIn(MIN_WIDTH_FACTOR, MAX_WIDTH_FACTOR))
                .toInt()
                .coerceAtLeast(MIN_IMAGE_WIDTH)

        // Shadow footprint extends this many logical px past the image edges.
        internal const val SHADOW_MARGIN = 12
        private const val SHADOW_X_SPREAD = 2 * SHADOW_MARGIN
        private val SHADOW_COLOR = JBColor(0x000000, 0x000000)
        private const val SHADOW_Y_SPREAD = 28
        private const val SHADOW_OFFSET_X = 2
        private const val SHADOW_OFFSET_Y = 8
        private const val SHADOW_BLUR_RADIUS = 12
        private const val SHADOW_BASE_ALPHA = 90
        private const val CORNER_ARC = 10

        // Hairline border that traces the rendered image edge.
        private const val BORDER_LIGHT_ALPHA = 48
        private const val BORDER_DARK_ALPHA = 32

        private val BORDER_COLOR: JBColor =
            JBColor(
                ColorUtil.toAlpha(JBColor.BLACK, BORDER_LIGHT_ALPHA),
                ColorUtil.toAlpha(JBColor.WHITE, BORDER_DARK_ALPHA),
            )

        // Gaussian kernel sigma per the 3-sigma rule — keeps 99.7% of the
        // Gaussian curve inside the kernel window, so any clipping at the
        // kernel edge is negligible.
        private const val GAUSSIAN_SIGMA_DIVISOR = 3f

        /**
         * Passthrough when the input is already a BufferedImage; otherwise
         * copies into a fresh TYPE_INT_ARGB buffer. Exposed as `internal` so
         * tests pin the passthrough path (same instance returned) distinct
         * from the copy path (new instance with the same dimensions).
         */
        @JvmStatic
        internal fun toBufferedImage(image: Image): BufferedImage {
            if (image is BufferedImage) return image

            val width = image.getWidth(null)
            val height = image.getHeight(null)
            if (width <= 0 || height <= 0) {
                return logicalImage(width.coerceAtLeast(1), height.coerceAtLeast(1))
            }
            return ImageUtil.toBufferedImage(image)
        }

        /**
         * Separable Gaussian blur — exposed as `internal` so the kernel math
         * (sigma derivation, normalization, ConvolveOp wiring) has direct
         * red/green tests. A regression that drops the normalization step
         * would darken or brighten the shadow invisibly; pinning the kernel
         * sum preserves the visual contract.
         */
        @JvmStatic
        internal fun gaussianBlur(source: BufferedImage): BufferedImage {
            val kernelSize = SHADOW_BLUR_RADIUS * 2 + 1
            val sigma = SHADOW_BLUR_RADIUS / GAUSSIAN_SIGMA_DIVISOR
            val data = FloatArray(kernelSize)
            var total = 0f
            for (i in 0 until kernelSize) {
                val x = (i - SHADOW_BLUR_RADIUS).toFloat()
                data[i] = kotlin.math.exp(-(x * x) / (2f * sigma * sigma))
                total += data[i]
            }
            for (i in data.indices) data[i] /= total

            val horizontal = Kernel(kernelSize, 1, data)
            val vertical = Kernel(1, kernelSize, data)
            val horizontalOp = ConvolveOp(horizontal, ConvolveOp.EDGE_NO_OP, null)
            val verticalOp = ConvolveOp(vertical, ConvolveOp.EDGE_NO_OP, null)

            val intermediate = horizontalOp.filter(source, null)
            return verticalOp.filter(intermediate, null)
        }
    }
}
