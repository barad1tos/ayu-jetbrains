package dev.ayuislands.accent.toolbar

import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.popup.SectionCard
import dev.ayuislands.studio.isAccepted
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceReview
import dev.ayuislands.studio.model.ProfileDefinition
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioQuickToggle
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.acceptedLimitationNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext

/** Browsing selects a definition. Only Activate submits appearance intent. */
internal class QuickSwitcherProfilesSection(
    private val session: StudioQuickSwitcherSession,
    private val scope: CoroutineScope,
    private val edt: CoroutineContext? = null,
    private val currentContext: () -> AccentContext? = AccentContext::detectQuickSwitcher,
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
        activate.addActionListener {
            val profile = picker.selectedItem as? ProfileDefinition ?: return@addActionListener
            runCommand(PopupCommand.PROFILE) { session.activate(profile.id) }
        }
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

    fun chooseTheme(
        source: String,
        selected: String,
    ) {
        if (!commandsEnabled || closed) return
        if (AyuLaf.currentThemeName() != source) {
            showStaleTheme()
            return
        }
        if (source == selected) return
        val choice = StudioThemeChoice(source, selected)
        runCommand(PopupCommand.THEME, choice) { session.chooseTheme(choice) }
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

    fun toggleProjectPin(context: AccentContext) {
        if (context !is AccentContext.Ayu || !hasCurrentTheme(context)) return
        runCommand(PopupCommand.PIN) { session.toggleProjectPin(context) }
    }

    private fun hasCurrentTheme(context: AccentContext): Boolean {
        if (!commandsEnabled || closed) return false
        if (currentContext() == context) return true
        showStaleTheme()
        return false
    }

    private fun showStaleTheme() {
        status.text = STALE_THEME
        setControlsEnabled(false)
        review.isEnabled = true
    }

    private fun runCommand(
        command: PopupCommand,
        theme: StudioThemeChoice? = null,
        execute: suspend () -> Submission<ApplyExecution>,
    ) {
        if (!commandsEnabled || closed) return
        setControlsEnabled(false)
        status.text = command.pending
        scope.launch {
            try {
                if (theme == null) {
                    val result = execute()
                    updateOpenPopup { finishCommand(command, result, null) }
                } else {
                    runThemeCommand(theme, execute)
                }
            } catch (failure: RuntimeException) {
                failure.rethrowIfCancelled()
                LOG.warn("Could not confirm Quick Switcher ${command.name.lowercase()} command", failure)
                updateOpenPopup {
                    status.text = command.unconfirmed
                    setControlsEnabled(true)
                }
            }
        }
    }

    private suspend fun runThemeCommand(
        theme: StudioThemeChoice,
        execute: suspend () -> Submission<ApplyExecution>,
    ) {
        themeCommands.withLock {
            val uiContext = edt ?: Dispatchers.EDT
            if (!withContext(uiContext) { AyuLaf.currentThemeName() == theme.source }) {
                updateOpenPopup(::showStaleTheme)
                return@withLock
            }
            val result = execute()
            withContext(uiContext + NonCancellable) { finishCommand(PopupCommand.THEME, result, theme) }
        }
    }

    private fun updateOpenPopup(update: () -> Unit) {
        SwingUtilities.invokeLater { if (!closed) update() }
    }

    private fun finishCommand(
        command: PopupCommand,
        result: Submission<ApplyExecution>,
        theme: StudioThemeChoice?,
    ) {
        val settlement = (result as? Submission.Admitted)?.result?.settlement
        if (closed) return
        val accepted = settlement is ApplySettlement.Accepted || settlement is ApplySettlement.AcceptedCleanupPending
        val activeTheme = theme?.let { AyuLaf.currentThemeName() }
        val sameTheme = theme == null || activeTheme == theme.source
        pendingReview = if (result is Submission.Review) result.items else StudioList(emptyList())
        review.text = if (pendingReview.isEmpty()) "Open settings…" else "Review changes"
        val message = quickSwitcherMessage(command, result)
        status.text = if (theme == null) message else themeStatus(theme, activeTheme, result, message)
        if (sameTheme && accepted) refreshAccent()
        setControlsEnabled(sameTheme && result.allowsAnotherCommand())
        review.isEnabled = true
    }

    private fun themeStatus(
        theme: StudioThemeChoice,
        activeTheme: String?,
        result: Submission<ApplyExecution>,
        message: String,
    ): String {
        val settlement = (result as? Submission.Admitted)?.result?.settlement
        return when {
            result is Submission.Recovery || settlement is ApplySettlement.RecoveryRequired -> message
            settlement is ApplySettlement.AcceptedCleanupPending || activeTheme == theme.selected -> message
            activeTheme != theme.source -> STALE_THEME
            settlement is ApplySettlement.Accepted -> "Theme did not change. Select it again to retry"
            else -> message
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        commandsEnabled = enabled
        picker.isEnabled = enabled
        activate.isEnabled = enabled && picker.selectedItem != null
        review.isEnabled = enabled
        updateAccentControls(enabled)
    }

    private companion object {
        const val STALE_THEME = "Theme changed. Reopen the switcher"
        val LOG = logger<QuickSwitcherProfilesSection>()

        // The remembered System choices belong to the IDE across all popup instances.
        val themeCommands = Mutex()
    }
}

private fun Submission<ApplyExecution>.allowsAnotherCommand(): Boolean =
    when (this) {
        is Submission.Admitted -> result.settlement is ApplySettlement.Finished
        Submission.NoChanges -> true
        is Submission.Blocked, is Submission.Review, is Submission.Retained, is Submission.FlushFailed -> true
        else -> false
    }

internal fun toolbarWarning(
    command: PopupCommand,
    result: Submission<ApplyExecution>,
): String? {
    val settlement = (result as? Submission.Admitted)?.result?.settlement
    if (result.isAccepted() && settlement !is ApplySettlement.AcceptedCleanupPending) return null
    return quickSwitcherMessage(command, result)
}

private fun quickSwitcherMessage(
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
        AcceptanceBlock.STALE_SESSION ->
            if (command == PopupCommand.PROFILE) {
                "Reopen the switcher to refresh profiles"
            } else {
                "Reopen the switcher to retry"
            }
        AcceptanceBlock.ENTITLEMENT_REQUIRED -> "Check Premium access and retry"
        AcceptanceBlock.RECOVERY -> "Recovery required"
        else -> command.failed
    }

private fun outcomeMessage(
    command: PopupCommand,
    execution: ApplyExecution,
): String =
    when (execution.settlement) {
        is ApplySettlement.Accepted ->
            execution.acceptedLimitationNotice()?.let { "${command.completed} · $it" } ?: command.confirmed
        ApplySettlement.NotAccepted -> command.failed
        is ApplySettlement.AcceptedCleanupPending -> "${command.completed} · cleanup needs attention"
        is ApplySettlement.RecoveryRequired -> "Recovery required"
    }

internal enum class PopupCommand(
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
        "Updating project accent…",
        "Project accent updated",
        "Project accent updated",
        "Project accent already set",
        "Project accent could not be updated",
        "Project accent change could not be confirmed",
    ),
    TOGGLE(
        "Applying setting…",
        "Setting saved",
        "Setting saved",
        "Setting already set",
        "Setting could not be applied",
        "Setting change could not be confirmed",
    ),
    THEME(
        "Applying theme…",
        "Theme active. Reopen the switcher",
        "Theme applied",
        "Theme already active",
        "Theme could not be applied",
        "Theme choice could not be confirmed",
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
