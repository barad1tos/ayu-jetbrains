package dev.ayuislands.studio.runtime

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.observePlatformRotation
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import java.awt.AWTEvent
import java.awt.Frame
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.WindowEvent
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Captures native focus for the same Apply and rotation coordinator that owns the store. */
internal class StudioPlatformFocus(
    private val targets: StudioPlatformTargets,
    private val observeEntitlement: () -> LicenseEntitlement,
) {
    private data class Focus(
        val project: Project,
        val observed: RotationReadbackContext? = null,
        val accepted: RotationReadbackContext? = null,
    )

    private val serviceGeneration = nextGeneration.incrementAndGet()
    private val state = AtomicReference<Focus?>(null)
    private val pendingActivations = AtomicReference<Channel<Unit>?>(null)

    fun readContext(): RotationReadbackContext? = state.get()?.observed

    fun requestActivation() {
        pendingActivations.get()?.trySend(Unit)
    }

    suspend fun watch(activate: suspend () -> Unit) {
        val activations = Channel<Unit>(Channel.CONFLATED)
        val listener =
            AWTEventListener { event ->
                if (event is WindowEvent && event.id == WindowEvent.WINDOW_ACTIVATED && event.window is Frame) {
                    observeActivation()
                    activations.trySend(Unit)
                }
            }
        val toolkit = Toolkit.getDefaultToolkit()
        check(pendingActivations.compareAndSet(null, activations))
        try {
            withContext(Dispatchers.EDT) {
                toolkit.addAWTEventListener(listener, AWTEvent.WINDOW_EVENT_MASK)
                if (observeActivation() != null) activations.trySend(Unit)
            }
            activations.receiveAsFlow().collect { activate() }
        } finally {
            withContext(NonCancellable + Dispatchers.EDT) {
                toolkit.removeAWTEventListener(listener)
                activations.close()
                pendingActivations.compareAndSet(activations, null)
                state.set(null)
            }
        }
    }

    suspend fun activate(ready: StudioApplicationState.Ready): Submission<ApplyExecution> {
        val pending = withContext(Dispatchers.EDT) { observeActivation() } ?: return Submission.NoChanges
        val focused = targets.observeFocusedProject(pending.project)
        val target = focused ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val document = ready.document ?: return Submission.Blocked(AcceptanceBlock.READ_ONLY)
        val availability =
            withContext(Dispatchers.EDT) { observePlatformRotation(document, target, observeEntitlement) }
                ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val last = pending.accepted
        val capabilityRevision = (last?.capabilityRevision ?: 0) + if (last?.availability == availability) 0 else 1
        val incoming = RotationReadbackContext(target, capabilityRevision, availability, serviceGeneration)
        val owner = document.runtime.rotation?.owner
        val previousTarget = owner?.target ?: StudioTarget.Global
        val previous =
            last?.takeIf { it.target.target == previousTarget }
                ?: incoming.copy(target = targets.observe(previousTarget))
        if (!state.compareAndSet(pending, pending.copy(observed = incoming))) {
            return Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
        }

        val operation = UUID.randomUUID()
        val submission = ready.coordinator.submitFocus(previous, incoming, operation, readContext = ::readContext)
        val execution = (submission as? Submission.Admitted)?.result
        if (submission == Submission.NoChanges || execution?.settlement is ApplySettlement.Accepted) {
            state.updateAndGet { it?.copy(accepted = incoming) }
        }
        return submission
    }

    @RequiresEdt
    private fun observeActivation(): Focus? {
        val project = targets.activeProject() ?: return null
        return state.updateAndGet { previous ->
            if (previous?.project === project) previous else Focus(project, accepted = previous?.accepted)
        }
    }

    private companion object {
        val nextGeneration = AtomicLong()
    }
}
