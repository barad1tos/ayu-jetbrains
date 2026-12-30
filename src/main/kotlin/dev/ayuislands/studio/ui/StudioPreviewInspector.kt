package dev.ayuislands.studio.ui

import com.intellij.util.ui.JBUI
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel

/** Keeps both Swing subtrees mounted when the inspector moves below the preview. */
internal class StudioPreviewInspector(
    private val preview: JComponent,
    private val inspector: JComponent,
) : JPanel(null) {
    private val divider = JPanel(null).apply { background = accentFrameLine() }
    private val spacing = StudioUiTokens.spacing()
    private val stackGap = JBUI.scale(STACK_GAP)
    var stacked = false
        set(value) {
            if (field == value) return
            field = value
            revalidate()
        }

    init {
        isOpaque = false
        add(preview)
        add(inspector)
        add(divider)
    }

    override fun getPreferredSize(): Dimension {
        val previewSize = preview.preferredSize
        val inspectorSize = inspector.preferredSize
        // The comparison clips long profile names. Its caption must not move the palette.
        val preferredWidth = JBUI.scale(MIN_PREVIEW_WIDTH) + spacing.pairedGap + inspectorWidth()
        val preferredHeight =
            if (stacked) {
                previewSize.height + stackGap + inspectorSize.height
            } else {
                maxOf(previewSize.height, inspectorSize.height)
            }
        return Dimension(preferredWidth, preferredHeight)
    }

    override fun doLayout() {
        val previewSize = preview.preferredSize
        val inspectorSize = inspector.preferredSize
        val inspectorWidth = inspectorWidth()
        if (stacked) {
            preview.setBounds(0, 0, width, previewSize.height)
            divider.setBounds(0, previewSize.height + stackGap - spacing.groupGap, width, JBUI.scale(1))
            inspector.setBounds(0, previewSize.height + stackGap, width, inspectorSize.height)
        } else {
            val previewWidth = width - inspectorWidth - spacing.pairedGap
            val rowHeight = maxOf(previewSize.height, inspectorSize.height)
            preview.setBounds(0, 0, previewWidth, previewSize.height)
            divider.setBounds(previewWidth + spacing.pairedGap, 0, JBUI.scale(1), rowHeight)
            val controlWidth = inspectorWidth - spacing.pairedGap
            inspector.setBounds(width - controlWidth, 0, controlWidth, inspectorSize.height)
        }
    }

    private fun inspectorWidth(): Int =
        maxOf(JBUI.scale(INSPECTOR_WIDTH), inspector.minimumSize.width + spacing.pairedGap)

    private companion object {
        const val MIN_PREVIEW_WIDTH = 289
        const val INSPECTOR_WIDTH = 245
        const val STACK_GAP = 44
    }
}
