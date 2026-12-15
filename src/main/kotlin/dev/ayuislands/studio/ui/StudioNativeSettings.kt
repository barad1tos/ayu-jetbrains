package dev.ayuislands.studio.ui

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.UnnamedConfigurable
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.components.JBLabel
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.swing.JComponent

/** Wraps the Settings host with the native dialog's synchronous lifecycle. */
internal class StudioNativeSettings(
    private val createHost: () -> StudioSettingsHost?,
    private val reportDiscardFailure: () -> Unit = ::notifyDiscardFailure,
    private val modal: StudioSettingsModal = IdeSettingsModal,
) : UnnamedConfigurable {
    private var host: StudioSettingsHost? = null
    private var needsInitialReset = true

    override fun createComponent(): JComponent =
        (host ?: createHost().also { host = it })?.panel
            ?: JBLabel("Settings are unavailable. Reopen Settings to continue.")

    override fun isModified(): Boolean = host?.isModified == true

    override fun apply() {
        val settings = host ?: return
        val operation = UUID.randomUUID()
        var result: Submission<ApplyExecution>? = null
        var settlement: Submission.Retained? = null
        val submission =
            try {
                modal.run(settings.panel, "Applying Ayu Islands", TaskCancellation.cancellable()) {
                    settings
                        .apply(operation) { id, execution ->
                            settlement = Submission.Retained(id, execution)
                        }.also { result = it }
                }
            } catch (cancelled: CancellationException) {
                // The modal caller can be cancelled after the application has settled the operation.
                result
                    ?: settlement?.forCancelledModal(operation, settings.isModified)
                    ?: throw ConfigurationException("Apply was canceled. Your draft remains available.")
                        .also { it.initCause(cancelled) }
            }
        studioSettingsApplyNotice(submission)?.let { throw ConfigurationException(it) }
        val execution =
            when (submission) {
                is Submission.Admitted -> submission.result
                is Submission.Retained -> submission.execution
                else -> null
            }
        execution?.acceptedLimitationNotice()?.let { notice ->
            notifySettings("Applied · $notice", NotificationType.INFORMATION)
        }
    }

    override fun reset() {
        if (host == null) return
        if (needsInitialReset) {
            needsInitialReset = false
            return
        }
        cancel()
    }

    override fun cancel() {
        val settings = host ?: return
        val retirement =
            modal.run(settings.panel, "Discarding Ayu Islands edits", TaskCancellation.nonCancellable()) {
                settings.cancel()
            }
        if (retirement is DraftWriteResult.Failed) reportDiscardFailure()
    }

    override fun disposeUIResources() {
        val settings = host
        host = null
        needsInitialReset = true
        settings?.close()
    }
}

internal interface StudioSettingsModal {
    fun <T> run(
        panel: JComponent,
        title: String,
        cancellation: TaskCancellation,
        action: suspend () -> T,
    ): T
}

private object IdeSettingsModal : StudioSettingsModal {
    override fun <T> run(
        panel: JComponent,
        title: String,
        cancellation: TaskCancellation,
        action: suspend () -> T,
    ): T =
        runWithModalProgressBlocking(ModalTaskOwner.component(panel), title, cancellation) {
            withContext(Dispatchers.EDT) { action() }
        }
}

internal fun Submission.Retained.forCancelledModal(
    requestedOperation: UUID,
    hasPendingEdits: Boolean,
): Submission.Retained? =
    takeIf {
        it.operation == requestedOperation || !hasPendingEdits || it.execution.settlement !is ApplySettlement.Finished
    }

private const val RECOVERY_NOTICE = "Settings recovery needs attention. Retry Apply."

internal fun studioSettingsApplyNotice(submission: Submission<ApplyExecution>): String? =
    when (submission) {
        Submission.NoChanges -> null
        is Submission.Admitted -> settlementNotice(submission.result.settlement)
        is Submission.Retained -> settlementNotice(submission.execution.settlement)
        is Submission.Blocked ->
            when (submission.reason) {
                AcceptanceBlock.ENTITLEMENT_REQUIRED -> "Ayu Islands Pro is required for the selected changes."
                AcceptanceBlock.ACTIVATE_TARGET ->
                    "Return to the IDE window where you opened Settings, then retry Apply."
                AcceptanceBlock.TARGET_REPLACED ->
                    "The project changed while Settings was open. Reopen Settings to continue."
                AcceptanceBlock.TARGET_UNAVAILABLE ->
                    "The original project is unavailable. Reopen Settings to continue."
                else -> "Changes could not be applied. Review your settings and try again."
            }
        is Submission.Review -> "Review your pending changes to finish applying them."
        is Submission.Recovery -> RECOVERY_NOTICE
        is Submission.FlushFailed -> "Draft not saved. Retry Apply."
        is Submission.StoreUnavailable -> "Ayu Islands settings storage is unavailable. Retry Apply."
    }

private fun settlementNotice(settlement: ApplySettlement): String? =
    when (settlement) {
        is ApplySettlement.Accepted -> null
        ApplySettlement.NotAccepted -> "Changes could not be applied. Your draft remains available."
        is ApplySettlement.AcceptedCleanupPending -> "Applied; cleanup needs attention"
        is ApplySettlement.RecoveryRequired -> RECOVERY_NOTICE
    }

private fun notifyDiscardFailure() =
    notifySettings(
        "Could not discard the saved draft. Reopen Settings to review recovered work.",
        NotificationType.WARNING,
    )

private fun notifySettings(
    message: String,
    type: NotificationType,
) {
    NotificationGroupManager
        .getInstance()
        .getNotificationGroup("Ayu Islands")
        .createNotification(message, type)
        .notify(null)
}
