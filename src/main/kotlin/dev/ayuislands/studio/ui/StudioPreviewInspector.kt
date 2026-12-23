package dev.ayuislands.studio.ui

import com.intellij.util.ui.JBUI
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JSeparator
import javax.swing.SwingConstants

/** Keeps both Swing subtrees mounted when the inspector moves below the preview. */
internal class StudioPreviewInspector(
    private val preview: JComponent,
    private val inspector: JComponent,
) : JPanel(null) {
    private val divider = JSeparator()
    private val spacing = StudioUiTokens.spacing()
    private var lastStacked: Boolean? = null

    init {
        isOpaque = false
        add(preview)
        add(inspector)
        add(divider)
    }

    override fun getPreferredSize(): Dimension {
        val previewSize = preview.preferredSize
        val inspectorSize = inspector.preferredSize
        val preferredWidth = previewSize.width + spacing.pairedGap + inspectorWidth()
        val stacked = width in 1 until preferredWidth
        val preferredHeight =
            if (stacked) {
                previewSize.height + spacing.groupGap + inspectorSize.height
            } else {
                maxOf(previewSize.height, inspectorSize.height)
            }
        return Dimension(preferredWidth, preferredHeight)
    }

    override fun doLayout() {
        val previewSize = preview.preferredSize
        val inspectorSize = inspector.preferredSize
        val inspectorWidth = inspectorWidth()
        val stacked = width < previewSize.width + spacing.pairedGap + inspectorWidth
        if (stacked) {
            preview.setBounds(0, 0, width, previewSize.height)
            divider.orientation = SwingConstants.HORIZONTAL
            divider.setBounds(0, previewSize.height + spacing.groupGap / 2, width, divider.preferredSize.height)
            inspector.setBounds(0, previewSize.height + spacing.groupGap, width, inspectorSize.height)
        } else {
            val previewWidth = width - inspectorWidth - spacing.pairedGap
            val rowHeight = maxOf(previewSize.height, inspectorSize.height)
            preview.setBounds(0, 0, previewWidth, previewSize.height)
            divider.orientation = SwingConstants.VERTICAL
            divider.setBounds(previewWidth + spacing.pairedGap / 2, 0, divider.preferredSize.width, rowHeight)
            inspector.setBounds(width - inspectorWidth, 0, inspectorWidth, inspectorSize.height)
        }
        if (lastStacked != stacked) {
            lastStacked = stacked
            revalidate()
        }
    }

    private fun inspectorWidth(): Int = maxOf(JBUI.scale(INSPECTOR_WIDTH), inspector.minimumSize.width)

    private companion object {
        const val INSPECTOR_WIDTH = 245
    }
}
