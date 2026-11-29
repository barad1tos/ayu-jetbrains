package dev.ayuislands.accent.toolbar

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.popup.SectionCard
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioQuickToggle
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.SwingUtilities

/** Browsing selects a definition. Only Activate submits appearance intent. */
internal class QuickSwitcherProfilesSection(
    private val session: StudioQuickSwitcherSession,
    private val scope: CoroutineScope,
    openSettings: (StudioList<AcceptanceReview>) -> Unit,
) {
    private var closed = false
    private var commandsEnabled = session.hasTarget
    private var updateAccentControls: (Boolean) -> Unit = {}
    private var refreshAccent: () -> Unit = {}
    private var pendingReview = StudioList<AcceptanceReview>(emptyList())
    val canPinAccent = session.hasProject
    val systemAccentPolicy get() = session.systemAccentPolicy
    val rotationPausedBySystemAccent get() = session.rotationPausedBySystemAccent
    private val picker =
        ComboBox(session.profiles.toTypedArray()).apply {
            accessibleContext.accessibleName = "Saved profile"
            renderer = SavedProfileRenderer(session.profiles)
            selectedItem = session.profiles.singleOrNull { it.id == session.currentProfile }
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
        updateAccentControls = {}
        refreshAccent = {}
    }

    fun bindAccentControls(
        updateEnabled: (Boolean) -> Unit,
        refresh: () -> Unit,
    ) {
        updateAccentControls = updateEnabled
        refreshAccent = refresh
        updateEnabled(commandsEnabled)
    }

    fun chooseAccent(
        context: AccentContext,
        color: AccentHex,
    ) {
        if (hasCurrentTheme(context)) runCommand(PopupCommand.COLOR) { session.chooseAccent(context, color) }
    }

    fun confirmedAccent(context: AccentContext) = session.confirmedAccent(context)

    fun canReadAccent(context: AccentContext): Boolean = hasCurrentTheme(context)

    fun toggleSelected(toggle: StudioQuickToggle): Boolean = session.toggleSelected(toggle)

    fun setToggle(
        context: AccentContext,
        toggle: StudioQuickToggle,
        selected: Boolean,
    ) {
        if (hasCurrentTheme(context)) runCommand(PopupCommand.TOGGLE) { session.setToggle(toggle, selected) }
    }

    fun pinAccent(
        context: AccentContext,
        color: AccentHex,
    ) {
        if (hasCurrentTheme(context)) runCommand(PopupCommand.PIN) { session.pinAccent(color) }
    }

    private fun hasCurrentTheme(context: AccentContext): Boolean {
        if (!commandsEnabled || closed) return false
        if (AccentContext.detectQuickSwitcher() == context) return true
        status.text = "Theme changed. Reopen the switcher"
        setControlsEnabled(false)
        review.isEnabled = true
        return false
    }

    private fun activateProfile() {
        val profile = picker.selectedItem as? ProfileDefinition ?: return
        runCommand(PopupCommand.PROFILE) { session.activate(profile.id) }
    }

    private fun runCommand(
        command: PopupCommand,
        execute: suspend () -> Submission<ApplyExecution>,
    ) {
        if (!commandsEnabled || closed) return
        setControlsEnabled(false)
        status.text = command.pending
        scope.launch {
            val result =
                try {
                    execute()
                } catch (failure: RuntimeException) {
                    failure.rethrowIfCancelled()
                    LOG.warn("Could not confirm Quick Switcher ${command.name.lowercase()} command", failure)
                    updateOpenPopup {
                        status.text = command.unconfirmed
                        setControlsEnabled(true)
                    }
                    return@launch
                }
            updateOpenPopup { showResult(command, result) }
        }
    }

    private fun updateOpenPopup(update: () -> Unit) {
        SwingUtilities.invokeLater { if (!closed) update() }
    }

    private fun showResult(
        command: PopupCommand,
        result: Submission<ApplyExecution>,
    ) {
        pendingReview = if (result is Submission.Review) result.items else StudioList(emptyList())
        review.text = if (pendingReview.isEmpty()) "Open settings…" else "Review changes"
        status.text = resultMessage(command, result)
        val canRunCommand =
            when (result) {
                is Submission.Admitted -> result.result.settlement is ApplySettlement.Finished
                Submission.NoChanges -> true
                is Submission.Blocked, is Submission.Review, is Submission.Retained, is Submission.FlushFailed -> true
                else -> false
            }
        val settlement = (result as? Submission.Admitted)?.result?.settlement
        if (settlement is ApplySettlement.Accepted ||
            settlement is ApplySettlement.AcceptedCleanupPending
        ) {
            refreshAccent()
        }
        setControlsEnabled(canRunCommand)
        review.isEnabled = true
    }

    private fun resultMessage(
        command: PopupCommand,
        result: Submission<ApplyExecution>,
    ): String =
        when (result) {
            Submission.NoChanges -> command.unchanged
            is Submission.Review -> "Review required"
            is Submission.Blocked -> blockedMessage(command, result.reason)
            is Submission.Recovery -> "Recovery required"
            is Submission.StoreUnavailable -> "Appearance settings unavailable"
            is Submission.FlushFailed -> command.failed
            is Submission.Admitted -> outcomeMessage(command, result.result)
            is Submission.Retained -> "Previous change needs attention"
        }

    private fun setControlsEnabled(enabled: Boolean) {
        commandsEnabled = enabled
        picker.isEnabled = enabled
        activate.isEnabled = enabled && picker.selectedItem != null
        review.isEnabled = enabled
        updateAccentControls(enabled)
    }

    private fun blockedMessage(
        command: PopupCommand,
        reason: AcceptanceBlock,
    ): String =
        when (reason) {
            AcceptanceBlock.FONT_INSTALL -> "Install the profile font in Settings"
            AcceptanceBlock.FONT_SELECT -> "Choose an available font in Settings"
            AcceptanceBlock.FONT_REINSTALL -> "Reinstall the profile font in Settings"
            AcceptanceBlock.FONT_RESTART -> "Restart to use the profile font"
            AcceptanceBlock.TARGET_REPLACED, AcceptanceBlock.TARGET_UNAVAILABLE ->
                "Project changed. Reopen the switcher"
            AcceptanceBlock.ACTIVATE_TARGET -> "Activate the target project and retry"
            AcceptanceBlock.STALE_SESSION -> "Reopen the switcher to refresh profiles"
            AcceptanceBlock.RECOVERY -> "Recovery required"
            else -> command.failed
        }

    private fun outcomeMessage(
        command: PopupCommand,
        execution: ApplyExecution,
    ): String =
        when (execution.settlement) {
            is ApplySettlement.Accepted ->
                if (execution.limitations.isEmpty()) {
                    command.confirmed
                } else {
                    "${command.completed} · some effects unavailable"
                }
            ApplySettlement.NotAccepted -> command.failed
            is ApplySettlement.AcceptedCleanupPending -> "${command.completed} · cleanup needs attention"
            is ApplySettlement.RecoveryRequired -> "Recovery required"
        }

    private companion object {
        val LOG = logger<QuickSwitcherProfilesSection>()
    }
}

private enum class PopupCommand(
    val pending: String,
    val confirmed: String,
    val completed: String,
    val unchanged: String,
    val failed: String,
    val unconfirmed: String,
) {
    PROFILE(
        "Applying profile…",
        "Profile active",
        "Active",
        "Profile already active",
        "Profile could not be activated",
        "Profile activation could not be confirmed",
    ),
    COLOR(
        "Applying accent…",
        "Accent saved",
        "Accent saved",
        "Accent already set",
        "Accent could not be applied",
        "Accent change could not be confirmed",
    ),
    PIN(
        "Pinning accent…",
        "Accent pinned",
        "Accent pinned",
        "Accent already pinned",
        "Accent could not be pinned",
        "Accent pin could not be confirmed",
    ),
    TOGGLE(
        "Applying setting…",
        "Setting saved",
        "Setting saved",
        "Setting already set",
        "Setting could not be applied",
        "Setting change could not be confirmed",
    ),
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
