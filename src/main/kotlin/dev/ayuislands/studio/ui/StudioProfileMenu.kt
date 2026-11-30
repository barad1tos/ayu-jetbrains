package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.ProfileId
import dev.ayuislands.studio.model.StudioProfileChoice
import dev.ayuislands.studio.model.StudioProfileKind
import dev.ayuislands.studio.model.StudioProfileRow
import java.util.UUID
import javax.swing.JMenuItem
import javax.swing.JPopupMenu

/** Explicit commands from the profile menu capture the selected draft for the shared Settings session. */
internal class StudioProfileMenu(
    private val namePrompt: StudioProfileNamePrompt,
    private val stage: (CatalogCommand) -> Boolean,
) : JPopupMenu() {
    private var draft: DraftId? = null
    private var destination: StudioProfileRow? = null
    private val create = addItem("Create profile…", ::createProfile)
    private val update = addItem("Update profile", ::updateProfile)
    private val rename = addItem("Rename profile…", ::renameProfile)

    fun render(
        selectedDraft: DraftId,
        profile: StudioProfileRow?,
        enabled: Boolean,
    ) {
        draft = selectedDraft.takeIf { enabled }
        destination = profile?.takeIf { enabled && it.kind == StudioProfileKind.USER }
        create.isEnabled = draft != null
        update.isEnabled = destination != null
        rename.isEnabled = destination != null
        update.toolTipText = destination?.let { "Save this draft to ${it.label.pendingName ?: it.label.name}" }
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
