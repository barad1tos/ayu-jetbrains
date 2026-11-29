package dev.ayuislands.accent.toolbar

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.popup.SectionCard
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioQuickSwitcherProfiles
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.SwingUtilities

/** Browsing selects a definition. Only Activate submits appearance intent. */
internal class QuickSwitcherProfilesSection(
    private val profiles: StudioQuickSwitcherProfiles,
    private val scope: CoroutineScope,
    openSettings: (StudioList<AcceptanceReview>) -> Unit,
) {
    private var closed = false
    private var pendingReview = StudioList<AcceptanceReview>(emptyList())
    private val picker =
        ComboBox(profiles.profiles.toTypedArray()).apply {
            accessibleContext.accessibleName = "Saved profile"
            renderer = SavedProfileRenderer(profiles.profiles)
            selectedItem = profiles.profiles.singleOrNull { it.id == profiles.currentProfile }
            isEnabled = itemCount > 0
        }
    private val activate = JButton("Activate").apply { isEnabled = picker.selectedItem != null }
    private val status = JLabel("Accent · Font · Glow · Syntax · VCS")
    private val review =
        JButton("Open settings…").apply {
            addActionListener { openSettings(pendingReview) }
        }

    val component =
        panel {
            row {
                cell(picker).align(AlignX.FILL).resizableColumn()
                cell(activate)
            }
            row {
                cell(status).resizableColumn()
                cell(review)
            }
        }
    val card = SectionCard("Profile").apply { setContent(component) }

    init {
        picker.addActionListener { activate.isEnabled = picker.isEnabled && picker.selectedItem != null }
        activate.addActionListener { activateProfile() }
    }

    fun close() {
        closed = true
        setControlsEnabled(false)
    }

    private fun activateProfile() {
        val profile = picker.selectedItem as? ProfileDefinition ?: return
        setControlsEnabled(false)
        status.text = "Applying profile…"
        scope.launch {
            val result =
                try {
                    profiles.activate(profile.id)
                } catch (failure: RuntimeException) {
                    failure.rethrowIfCancelled()
                    LOG.warn("Could not confirm Quick Switcher profile activation", failure)
                    updateOpenPopup {
                        status.text = "Profile activation could not be confirmed"
                        setControlsEnabled(true)
                    }
                    return@launch
                }
            updateOpenPopup { showResult(result) }
        }
    }

    private fun updateOpenPopup(update: () -> Unit) {
        SwingUtilities.invokeLater { if (!closed) update() }
    }

    private fun showResult(result: Submission<ApplyExecution>) {
        pendingReview = if (result is Submission.Review) result.items else StudioList(emptyList())
        review.text = if (pendingReview.isEmpty()) "Open settings…" else "Review changes"
        status.text = resultMessage(result)
        val canActivate =
            when (result) {
                is Submission.Admitted -> result.result.settlement is ApplySettlement.Finished
                Submission.NoChanges -> true
                is Submission.Blocked, is Submission.Review, is Submission.Retained, is Submission.FlushFailed -> true
                else -> false
            }
        setControlsEnabled(canActivate)
        review.isEnabled = true
    }

    private fun resultMessage(result: Submission<ApplyExecution>): String =
        when (result) {
            Submission.NoChanges -> "Profile already active"
            is Submission.Review -> "Review required"
            is Submission.Blocked -> blockedMessage(result.reason)
            is Submission.Recovery -> "Recovery required"
            is Submission.StoreUnavailable -> "Appearance settings unavailable"
            is Submission.FlushFailed -> "Profile selection could not be saved"
            is Submission.Admitted -> outcomeMessage(result.result)
            is Submission.Retained -> "Previous change needs attention"
        }

    private fun setControlsEnabled(enabled: Boolean) {
        picker.isEnabled = enabled
        activate.isEnabled = enabled && picker.selectedItem != null
        review.isEnabled = enabled
    }

    private fun blockedMessage(reason: AcceptanceBlock): String =
        when (reason) {
            AcceptanceBlock.FONT_INSTALL -> "Install the profile font in Settings"
            AcceptanceBlock.FONT_SELECT -> "Choose an available font in Settings"
            AcceptanceBlock.FONT_REINSTALL -> "Reinstall the profile font in Settings"
            AcceptanceBlock.FONT_RESTART -> "Restart to use the profile font"
            AcceptanceBlock.TARGET_REPLACED, AcceptanceBlock.TARGET_UNAVAILABLE ->
                "Project changed. Reopen the switcher"
            AcceptanceBlock.STALE_SESSION -> "Reopen the switcher to refresh profiles"
            AcceptanceBlock.RECOVERY -> "Recovery required"
            else -> "Profile could not be activated"
        }

    private fun outcomeMessage(execution: ApplyExecution): String =
        when (execution.settlement) {
            is ApplySettlement.Accepted ->
                if (execution.limitations.isEmpty()) "Profile active" else "Active · some effects unavailable"
            ApplySettlement.NotAccepted -> "Profile could not be activated"
            is ApplySettlement.AcceptedCleanupPending -> "Active · cleanup needs attention"
            is ApplySettlement.RecoveryRequired -> "Recovery required"
        }

    private companion object {
        val LOG = logger<QuickSwitcherProfilesSection>()
    }
}

private class SavedProfileRenderer(
    profiles: List<ProfileDefinition>,
) : ColoredListCellRenderer<ProfileDefinition>() {
    private val duplicateNames =
        profiles
            .groupingBy(ProfileDefinition::name)
            .eachCount()
            .filterValues { it > 1 }
            .keys

    override fun customizeCellRenderer(
        list: JList<out ProfileDefinition>,
        value: ProfileDefinition?,
        index: Int,
        selected: Boolean,
        hasFocus: Boolean,
    ) {
        val profile = value ?: return
        append(profile.name)
        if (profile.name in duplicateNames) {
            val qualifier =
                if (profile is ProfileDefinition.Factory) {
                    "Built-in"
                } else {
                    profile.id.value.take(PROFILE_ID_PREFIX_LENGTH)
                }
            append(" · $qualifier", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        }
    }

    private companion object {
        const val PROFILE_ID_PREFIX_LENGTH = 8
    }
}
