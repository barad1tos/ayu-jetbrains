package dev.ayuislands.studio.runtime

import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.observePlatformRotation
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyCoordinator.FocusReadback
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.AWTEvent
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
        val project: Project?,
        val observed: RotationReadbackContext? = null,
        val accepted: RotationReadbackContext? = null,
    )

    private val serviceGeneration = nextGeneration.incrementAndGet()
    private val state = AtomicReference<Focus?>(null)
    private val pendingActivations = AtomicReference<Channel<Unit>?>(null)

    fun readContext(): RotationReadbackContext? = state.get()?.observed

    fun isAcceptedTarget(target: TargetObservation): Boolean = state.get()?.accepted?.target == target

    @RequiresEdt
    fun retireClosingTarget(project: Project): TargetObservation? {
        val current =
            state.getAndUpdate { previous ->
                if (previous == null || previous.project !== project) {
                    previous
                } else {
                    val global = previous.accepted?.takeIf { it.target.target == StudioTarget.Global }
                    previous.copy(observed = global)
                }
            } ?: return null
        return listOfNotNull(current.accepted?.target, current.observed?.target)
            .firstOrNull { targets.matchesLifetime(project, it.generation) }
    }

    fun continueWithoutProject(
        closing: Project,
        outgoing: TargetObservation,
        global: TargetObservation,
    ) {
        state.updateAndGet { current ->
            val accepted = current?.accepted ?: return@updateAndGet current
            if (accepted.target.target != outgoing.target || accepted.target.generation != outgoing.generation) {
                return@updateAndGet current
            }
            val context = accepted.copy(target = global)
            if (current.project !== closing && targets.hasOpenProjects()) {
                current.copy(accepted = context)
            } else {
                Focus(project = null, observed = context, accepted = context)
            }
        }
    }

    suspend fun refreshRotationContext(
        document: StudioDocument,
        expected: RotationReadbackContext,
    ): RotationReadbackContext? {
        val captured = state.get() ?: return null
        if (captured.observed != expected) return null
        val availability =
            withContext(Dispatchers.EDT) { observePlatformRotation(document, expected.target, observeEntitlement) }
                ?: return null
        if (availability == expected.availability) return expected
        val refreshed = expected.copy(capabilityRevision = expected.capabilityRevision + 1, availability = availability)
        val accepted = captured.accepted?.let { if (it.target == expected.target) refreshed else it }
        return refreshed.takeIf { state.compareAndSet(captured, captured.copy(observed = it, accepted = accepted)) }
    }

    fun requestActivation(project: Project) {
        val activations = pendingActivations.get() ?: return
        recordActivation(project)
        activations.trySend(Unit)
    }

    suspend fun watch(
        activate: suspend () -> Unit,
        refreshRotation: suspend () -> Unit,
    ): Unit =
        coroutineScope {
            val activations = Channel<Unit>(Channel.CONFLATED)
            val listener =
                AWTEventListener { event ->
                    if (event is WindowEvent && event.id == WindowEvent.WINDOW_ACTIVATED) {
                        targets.projectForWindow(event.window)?.let(::requestActivation)
                    }
                }
            val themeListener = LafManagerListener { launch { runNotification(refreshRotation) } }
            val toolkit = Toolkit.getDefaultToolkit()
            val subscription = Disposer.newDisposable("Studio focus")
            check(pendingActivations.compareAndSet(null, activations))
            try {
                withContext(Dispatchers.EDT) {
                    toolkit.addAWTEventListener(listener, AWTEvent.WINDOW_EVENT_MASK)
                    val bus = ApplicationManager.getApplication().messageBus.connect(subscription)
                    bus.subscribe(LafManagerListener.TOPIC, themeListener)
                    targets.activeProject()?.let(::requestActivation)
                }
                activations.receiveAsFlow().collect { runNotification(activate) }
            } finally {
                withContext(NonCancellable + Dispatchers.EDT) {
                    Disposer.dispose(subscription)
                    toolkit.removeAWTEventListener(listener)
                    activations.close()
                    pendingActivations.compareAndSet(activations, null)
                    state.set(null)
                }
            }
        }

    suspend fun activate(
        ready: StudioApplicationState.Ready,
        refreshFocus: Boolean = true,
    ): Submission<ApplyExecution> {
        val pending =
            if (refreshFocus) {
                withContext(Dispatchers.EDT) { targets.activeProject()?.let(::recordActivation) }
            } else {
                state.get()
            } ?: return Submission.NoChanges
        val focused = pending.project?.let { targets.observeFocusedProject(it) }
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

        val readback =
            object : FocusReadback {
                override fun observe(): RotationReadbackContext? = readContext()

                override fun settled(submission: Submission<ApplyExecution>) {
                    val execution = (submission as? Submission.Admitted)?.result
                    if (submission == Submission.NoChanges || execution?.settlement is ApplySettlement.Accepted) {
                        state.updateAndGet { it?.copy(accepted = incoming) }
                    }
                }
            }
        return ready.coordinator.submitFocus(previous, incoming, UUID.randomUUID(), readback = readback)
    }

    private suspend fun runNotification(action: suspend () -> Unit) {
        runCatchingPreservingCancellation { action() }.onFailure { LOG.warn("Studio focus notification failed", it) }
    }

    private fun recordActivation(project: Project): Focus? =
        state.updateAndGet { previous ->
            if (previous?.project === project) previous else Focus(project, accepted = previous?.accepted)
        }

    private companion object {
        val LOG = logger<StudioPlatformFocus>()
        val nextGeneration = AtomicLong()
    }
}
