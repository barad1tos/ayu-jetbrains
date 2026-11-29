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
    openSettings: (StudioList<AcceptanceReview>) -> Unit,
) {
    private var closed = false
    private var commandsEnabled = session.hasTarget
    private var updateAccentControls: (Boolean) -> Unit = {}
    private var refreshAccent: () -> Unit = {}
    private var pendingReview = StudioList<AcceptanceReview>(emptyList())
    private var pendingRefresh: String? = null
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
            addActionListener {
                val theme = pendingRefresh
                if (theme == null) openSettings(pendingReview) else retryThemeRefresh(theme)
            }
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
        runCommand(PopupCommand.THEME, ThemeChoice(source, selected)) { session.rememberTheme(selected) }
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
        theme: ThemeChoice? = null,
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
        theme: ThemeChoice,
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
        theme: ThemeChoice?,
    ) {
        val settlement = (result as? Submission.Admitted)?.result?.settlement
        val accepted = settlement is ApplySettlement.Accepted
        val readback = theme?.let { if (accepted) switchTheme(it) else ThemeReadback(AyuLaf.currentThemeName()) }
        if (closed) return
        val sameTheme = theme == null || readback?.name == theme.source
        pendingReview = if (result is Submission.Review) result.items else StudioList(emptyList())
        val themeMessage = updateThemeFeedback(theme, readback, sameTheme, accepted)
        updateFollowUp()
        status.text = themeMessage ?: resultMessage(command, result)
        if (sameTheme && (accepted || settlement is ApplySettlement.AcceptedCleanupPending)) {
            refreshAccent()
        }
        setControlsEnabled(sameTheme && result.allowsAnotherCommand())
        review.isEnabled = true
    }

    private fun updateThemeFeedback(
        theme: ThemeChoice?,
        readback: ThemeReadback?,
        sameTheme: Boolean,
        accepted: Boolean,
    ): String? {
        val selected = accepted && theme != null && readback?.name == theme.selected
        pendingRefresh = readback?.name?.takeIf { selected && !readback.updated }
        return when {
            pendingRefresh != null -> REFRESH_FAILED
            selected -> PopupCommand.THEME.confirmed
            !sameTheme -> STALE_THEME
            theme != null && accepted -> "Theme did not change. Select it again to retry"
            else -> null
        }
    }

    private fun updateFollowUp() {
        review.text =
            when {
                pendingRefresh != null -> "Retry refresh"
                pendingReview.isNotEmpty() -> "Review changes"
                else -> "Open settings…"
            }
    }

    private fun switchTheme(choice: ThemeChoice): ThemeReadback {
        val active = AyuLaf.currentThemeName()
        if (active != choice.source) return ThemeReadback(active)
        return updateTheme(choice.selected) {
            AyuLaf.switchToThemeByName(choice.selected, shouldLockEditorScheme = false, shouldApplyLater = false)
        }
    }

    private fun retryThemeRefresh(theme: String) {
        review.isEnabled = false
        val actual = AyuLaf.currentThemeName()
        val readback =
            if (actual == theme) {
                updateTheme(theme) {
                    AyuLaf.refreshThemeUi()
                    true
                }
            } else {
                ThemeReadback(actual)
            }
        if (closed) return
        pendingRefresh = theme.takeIf { readback.name == theme && !readback.updated }
        updateFollowUp()
        status.text =
            when {
                readback.name != theme -> STALE_THEME
                readback.updated -> PopupCommand.THEME.confirmed
                else -> REFRESH_FAILED
            }
        setControlsEnabled(false)
        review.isEnabled = true
    }

    private fun updateTheme(
        theme: String,
        update: () -> Boolean,
    ): ThemeReadback {
        val updated =
            try {
                update().also { if (!it) LOG.warn("Quick Switcher could not find theme $theme") }
            } catch (failure: RuntimeException) {
                LOG.warn("Quick Switcher could not update theme $theme", failure)
                false
            }
        return ThemeReadback(AyuLaf.currentThemeName(), updated)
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
        const val REFRESH_FAILED = "Theme selected. UI refresh failed"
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

private data class ThemeChoice(
    val source: String,
    val selected: String,
)

private data class ThemeReadback(
    val name: String,
    val updated: Boolean = true,
)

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
    THEME(
        "Saving theme choice…",
        "Theme active. Reopen the switcher",
        "Theme choice saved",
        "Theme choice already saved",
        "Theme choice could not be saved",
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
