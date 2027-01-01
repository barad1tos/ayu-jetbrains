package dev.ayuislands.studio.ui

import com.intellij.openapi.util.io.FileUtil
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.SwingTextTrimmer
import dev.ayuislands.accent.LanguageDetectionRules
import dev.ayuislands.settings.mappings.LanguageMappingsTableModel
import dev.ayuislands.settings.mappings.ProjectMappingsTableModel
import dev.ayuislands.settings.mappings.RoundedSwatchRenderer
import dev.ayuislands.studio.model.StudioPinKind
import dev.ayuislands.studio.model.StudioPinRow
import java.awt.Component
import java.awt.Dimension
import java.io.File
import javax.swing.JTable
import javax.swing.ListSelectionModel
import javax.swing.plaf.basic.BasicHTML
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

/** Keeps the stored key for selection and editing even when the displayed path is shorter. */
internal class StudioPinTable(
    kind: StudioPinKind,
) : JBTable(StudioPinTableModel(kind)) {
    private val pinModel: StudioPinTableModel get() = model as StudioPinTableModel

    init {
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        rowHeight = JBUI.scale(ROW_HEIGHT)
        setShowGrid(false)
        setDefaultRenderer(Any::class.java, PinRenderer())
        minimumSize = Dimension(0, 0)
    }

    fun selectedPin(): StudioPinRow? =
        selectedRow.takeIf { it >= 0 }?.let { pinModel.rows.getOrNull(convertRowIndexToModel(it)) }

    fun render(rows: List<StudioPinRow>) {
        if (rows == pinModel.rows) return
        val key = selectedPin()?.key
        pinModel.replace(rows)
        if (key != null) selectKey(key)
    }

    fun selectKey(key: String) {
        val row = pinModel.rows.indexOfFirst { it.key == key }
        if (row >= 0) {
            val position = convertRowIndexToView(row)
            setRowSelectionInterval(position, position)
        }
    }

    override fun getPreferredScrollableViewportSize(): Dimension =
        Dimension(0, rowCount.coerceIn(MIN_VISIBLE_ROWS, MAX_VISIBLE_ROWS) * rowHeight)

    private companion object {
        const val ROW_HEIGHT = 24
        const val MIN_VISIBLE_ROWS = 2
        const val MAX_VISIBLE_ROWS = 8
    }

    private class PinRenderer : DefaultTableCellRenderer() {
        private val swatch = RoundedSwatchRenderer()

        override fun getTableCellRendererComponent(
            table: JTable,
            value: Any?,
            isSelected: Boolean,
            hasFocus: Boolean,
            row: Int,
            column: Int,
        ): Component {
            val raw = value?.toString().orEmpty()
            val modelColumn = table.convertColumnIndexToModel(column)
            if (modelColumn == ProjectMappingsTableModel.COLUMN_COLOR &&
                RoundedSwatchRenderer.safeDecodeColor(raw) != null
            ) {
                return swatch.getTableCellRendererComponent(table, raw, isSelected, hasFocus, row, column)
            }
            // Leading space keeps names beginning with an HTML tag literal in Swing labels.
            super.getTableCellRendererComponent(table, " $raw", isSelected, hasFocus, row, column)
            toolTipText = null
            if (modelColumn == ProjectMappingsTableModel.COLUMN_PATH) {
                val path =
                    if (FileUtil.pathsEqual(raw, System.getProperty("user.home"))) {
                        "~"
                    } else {
                        FileUtil.getLocationRelativeToUserHome(raw, false)
                    }
                val available = table.getCellRect(row, column, false).width - insets.left - insets.right
                text = SwingTextTrimmer.ELLIPSIS_AT_LEFT.trim(" $path", getFontMetrics(font), available)
                toolTipText = if (BasicHTML.isHTMLString(raw)) " $raw" else raw
            }
            return this
        }
    }
}

private class StudioPinTableModel(
    private val kind: StudioPinKind,
) : AbstractTableModel() {
    var rows: List<StudioPinRow> = emptyList()
        private set
    private var names: List<String> = emptyList()
    private val columns =
        when (kind) {
            StudioPinKind.PROJECT -> ProjectMappingsTableModel.COLUMN_NAMES
            StudioPinKind.LANGUAGE -> LanguageMappingsTableModel.COLUMN_NAMES
        }

    fun replace(next: List<StudioPinRow>) {
        rows = next
        names = next.map(::displayName)
        fireTableDataChanged()
    }

    private fun displayName(pin: StudioPinRow): String =
        when (kind) {
            StudioPinKind.PROJECT -> pin.name ?: File(pin.key).name.ifEmpty { pin.key }
            StudioPinKind.LANGUAGE -> LanguageDetectionRules.displayNameForLanguageId(pin.key)
        }

    override fun getRowCount(): Int = rows.size

    override fun getColumnCount(): Int = columns.size

    override fun getColumnName(column: Int): String = columns[column]

    override fun getValueAt(
        rowIndex: Int,
        columnIndex: Int,
    ): String =
        when (columnIndex) {
            ProjectMappingsTableModel.COLUMN_COLOR -> rows[rowIndex].color
            ProjectMappingsTableModel.COLUMN_PROJECT -> names[rowIndex]
            else -> rows[rowIndex].key
        }
}
