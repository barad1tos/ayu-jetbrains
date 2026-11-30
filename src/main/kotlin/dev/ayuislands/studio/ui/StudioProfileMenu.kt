package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogIntent
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.StudioProfileChange
import dev.ayuislands.studio.model.StudioProfileChoice
import dev.ayuislands.studio.model.StudioProfileKind
import dev.ayuislands.studio.model.StudioProfileRow
import java.util.UUID
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPopupMenu

/** Explicit commands from the profile menu capture the selected draft for the shared Settings session. */
internal class StudioProfileMenu(
    private val namePrompt: StudioProfileNamePrompt,
    savedDrafts: List<JMenu>,
    private val stage: (CatalogCommand) -> Boolean,
) : JPopupMenu() {
    private var draft: DraftId? = null
    private var destination: StudioProfileRow? = null
    private var renderedIntents: List<CatalogIntent> = emptyList()
    private val create = addItem("Create profile…", ::createProfile)
    private val update = addItem("Update profile", ::updateProfile)
    private val rename = addItem("Rename profile…", ::renameProfile)
    private val remove = addItem("Remove profile…", ::removeProfile)
    private val undo = JMenu("Undo profile change").also { add(it) }

    init {
        savedDrafts.forEach { add(it) }
    }

    fun render(
        selectedDraft: DraftId,
        profile: StudioProfileRow?,
        intents: List<CatalogIntent>,
        enabled: Boolean,
    ) {
        draft = selectedDraft.takeIf { enabled }
        destination =
            profile?.takeIf {
                enabled && it.kind == StudioProfileKind.USER && StudioProfileChange.DELETE !in it.pending
            }
        create.isEnabled = draft != null
        update.isEnabled = destination != null
        rename.isEnabled = destination != null
        remove.isEnabled = destination != null
        update.toolTipText = destination?.let { "Save this draft to ${it.label.pendingName ?: it.label.name}" }
        renderUndo(intents)
        undo.isEnabled = enabled && intents.isNotEmpty()
    }

    private fun createProfile() {
        val selected = draft ?: return
        val name =
            askName(
                "Create Profile",
                "Save the draft’s Accent, Font, Glow, Syntax, and VCS settings as a profile.",
            ) ?: return
        submit(CatalogCommand.Create(selected, ProfileId(UUID.randomUUID().toString()), name))
    }

    private fun updateProfile() {
        val selected = draft ?: return
        val profile = destination?.choice as? StudioProfileChoice.Profile ?: return
        submit(CatalogCommand.Update(selected, profile.id))
    }

    private fun renameProfile() {
        val profile = destination ?: return
        val choice = profile.choice as? StudioProfileChoice.Profile ?: return
        val name = askName("Rename Profile", "Profile name", profile.label.pendingName ?: profile.label.name) ?: return
        submit(CatalogCommand.Rename(choice.id, name))
    }

    private fun removeProfile() {
        val profile = destination?.choice as? StudioProfileChoice.Profile ?: return
        submit(CatalogCommand.Delete(profile.id))
    }

    private fun renderUndo(intents: List<CatalogIntent>) {
        if (intents === renderedIntents) return
        renderedIntents = intents
        undo.removeAll()
        val actions =
            intents.map { intent ->
                val label =
                    when (intent) {
                        is CatalogIntent.Create -> "Create ${intent.definition.name}"
                        is CatalogIntent.Update -> "Update ${intent.before.name}"
                        is CatalogIntent.Rename -> "Rename ${intent.before.name}"
                        is CatalogIntent.Delete -> "Remove ${intent.before.name}"
                    }
                intent to label
            }
        val counts = actions.groupingBy { (_, label) -> label }.eachCount()
        for ((intent, label) in actions) {
            val caption = if (counts.getValue(label) > 1) "$label · ${intent.profileId.shortLabel()}" else label
            undo.add(JMenuItem(caption).apply { addActionListener { submit(CatalogCommand.Unstage(intent)) } })
        }
    }

    private fun submit(command: CatalogCommand) {
        if (!stage(command)) {
            Messages.showErrorDialog(requireNotNull(invoker), "Select the profile again and retry.", "Profile Changes")
        }
    }

    private fun askName(
        title: String,
        message: String,
        initial: String = "",
    ): String? = namePrompt(requireNotNull(invoker), title, message, initial)

    private fun addItem(
        label: String,
        action: () -> Unit,
    ): JMenuItem = add(JMenuItem(label).apply { addActionListener { action() } })
}
