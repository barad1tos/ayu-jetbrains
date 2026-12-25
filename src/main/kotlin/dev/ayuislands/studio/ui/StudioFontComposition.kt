package dev.ayuislands.studio.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import dev.ayuislands.font.FontDetector
import dev.ayuislands.font.FontPreset
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioFields
import java.util.concurrent.CancellationException
import javax.swing.SwingUtilities

/** Inventory and resource completions are delivered on the EDT. */
internal class StudioFontContext(
    val showManualInstall: Boolean,
    val requestAvailability: ((StudioFontAvailability?) -> Unit) -> Unit,
    val handleResource: (StudioFontAction.Resource, () -> Unit) -> Unit,
) {
    companion object {
        fun availabilityOnly(): StudioFontContext =
            StudioFontContext(
                showManualInstall = false,
                requestAvailability = { completed ->
                    requestFontAvailability(
                        {
                            readFontAvailability {
                                preset,
                                family,
                                ->
                                StudioCuratedFont(FontDetector.status(preset), family)
                            }
                        },
                        completed,
                    )
                },
                handleResource = { _, _ -> },
            )

        fun platform(
            project: Project?,
            observeAvailability: () -> StudioFontAvailability?,
            installFont: StudioFontInstall,
            removeFont: StudioFontRemove,
        ): StudioFontContext =
            StudioFontContext(
                showManualInstall = SystemInfo.isMac,
                requestAvailability = { completed -> requestFontAvailability(observeAvailability, completed) },
                handleResource = { action, inventoryChanged ->
                    StudioFontResources(installFont, removeFont, inventoryChanged).handle(project, action)
                },
            )
    }
}

/** Keeps the font inventory separate from the draft and rejects late UI updates after closing. */
internal class StudioFontComposition(
    private val context: StudioFontContext,
    stage: ((DraftRecord) -> DraftRecord) -> Unit,
    stageSystem: ((StudioFields) -> List<SharedIntent.Field>) -> Unit,
    private val refreshView: () -> Unit,
) : AutoCloseable {
    private var availability: StudioFontAvailability? = null
    private var inventoryGeneration = 0L
    private var isClosed = false
    private val font =
        StudioFontSection(customizeExpanded = false, stage, stageSystem) { action ->
            if (action is StudioFontAction.Resource && !isClosed) {
                context.handleResource(action, ::refreshInventory)
            }
        }

    val content = font.content

    fun open() = refreshInventory()

    fun render(
        view: StudioAccentView,
        system: StudioFields,
    ) {
        font.render(
            StudioFontView(
                current = StudioFontAppearance(view.accepted, previewAccent(view, PreviewMode.CURRENT).toColor()),
                draft = StudioFontAppearance(view.draft.appearance, previewAccent(view, PreviewMode.DRAFT).toColor()),
                availability = availability,
                editable = view.isEditable,
                system = system,
                manualInstall = context.showManualInstall,
            ),
        )
    }

    override fun close() {
        isClosed = true
    }

    private fun refreshInventory() {
        if (isClosed) return
        val generation = ++inventoryGeneration
        context.requestAvailability { result ->
            if (result != null && !isClosed && generation == inventoryGeneration) {
                availability = result
                refreshView()
            }
        }
    }
}

private fun requestFontAvailability(
    observeAvailability: () -> StudioFontAvailability?,
    completed: (StudioFontAvailability?) -> Unit,
) {
    val application = ApplicationManager.getApplication() ?: return completed(null)
    application.executeOnPooledThread {
        val inventory = observeAvailability()
        SwingUtilities.invokeLater { completed(inventory) }
    }
}

internal fun readFontAvailability(observe: (FontPreset, String?) -> StudioCuratedFont): StudioFontAvailability? =
    try {
        FontDetector.invalidateCache()
        StudioFontAvailability(
            curated =
                FontPreset.entries.filter(FontPreset::isCurated).associateWith { preset ->
                    val family = FontDetector.resolveFamily(preset)
                    observe(preset, family)
                },
            families = FontDetector.listMonospaceFonts(),
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: RuntimeException) {
        logger<StudioFontContext>().warn("Could not observe the font inventory", failure)
        null
    }
