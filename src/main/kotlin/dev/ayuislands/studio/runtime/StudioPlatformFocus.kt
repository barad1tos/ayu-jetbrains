package dev.ayuislands.studio.runtime

import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.IdeFrame
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.AyuLaf
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.ExternalAccentSource
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.studio.StudioApplicationState
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.observePlatformRotation
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioApplyCoordinator.FocusReadback
import dev.ayuislands.studio.session.StudioFocusProjection
import dev.ayuislands.studio.session.StudioPluginsEditing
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
    enum class Activation {
        WINDOW_EVENT,
        FOCUSED_PROJECT,
        REAPPLY_APPEARANCE,
        SYSTEM_APPEARANCE,
    }

    private data class Focus(
        val project: Project?,
        val observed: RotationReadbackContext? = null,
        val accepted: RotationReadbackContext? = null,
    )

    private class AppearanceRefresh(
        val syncAppearance: Boolean,
        val reapplyAccepted: Boolean,
    )

    private val serviceGeneration = nextGeneration.incrementAndGet()
    private val state = AtomicReference<Focus?>(null)
    private val pendingActivations = AtomicReference<Channel<Unit>?>(null)
    private val awaitingAppearance = AtomicReference<AppearanceRefresh?>()

    fun readContext(): RotationReadbackContext? = state.get()?.observed

    fun acceptedContext(project: Project?): RotationReadbackContext? {
        val current = state.get() ?: return null
        val observed = current.observed ?: return null
        if (current.project !== project ||
            observed != current.accepted ||
            observed.target.presence != TargetPresence.ACTIVE
        ) {
            return null
        }
        val target = observed.target
        val belongsToTarget =
            if (project == null) {
                target.target == StudioTarget.Global && !targets.hasOpenProjects()
            } else {
                targets.matchesLifetime(project, target.generation)
            }
        return observed.takeIf { belongsToTarget }
    }

    fun shouldReapply(activation: Activation): Boolean =
        activation == Activation.REAPPLY_APPEARANCE ||
            activation == Activation.SYSTEM_APPEARANCE ||
            awaitingAppearance.get() != null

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

    fun requestActivation(
        project: Project,
        reapplyAppearance: Boolean = false,
    ) {
        val activations = pendingActivations.get() ?: return
        recordActivation(project)
        if (reapplyAppearance) {
            // A completed Apply may clear only the request it processed.
            awaitingAppearance.updateAndGet { pending ->
                AppearanceRefresh(syncAppearance = pending?.syncAppearance == true, reapplyAccepted = true)
            }
        }
        activations.trySend(Unit)
    }

    @RequiresEdt
    fun refreshLanguageAccent(
        project: Project,
        document: StudioDocument?,
    ) {
        if (project.isDisposed || !targets.isFocused(project)) return
        val context =
            AccentContext.detect {
                val shared = document?.shared ?: return@detect false
                val plugins = StudioPluginsEditing.settings(shared.plugins)
                plugins.isEnabled(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS) &&
                    ExternalAccentSource.fromName(plugins.externalAccentSource) == ExternalAccentSource.AUTOMATIC
            }
        if (context != null) requestActivation(project, reapplyAppearance = true)
    }

    suspend fun watch(
        activate: suspend () -> Unit,
        refreshRotation: suspend () -> Unit,
        reapplyAppearance: suspend (String?) -> Unit,
        syncAppearance: suspend () -> Unit,
    ): Unit =
        coroutineScope {
            val activations = Channel<Unit>(Channel.CONFLATED)
            val listener =
                AWTEventListener { event ->
                    if (event is WindowEvent && event.id == WindowEvent.WINDOW_ACTIVATED) {
                        targets.projectForWindow(event.window)?.let(::requestActivation)
                    }
                }
            val themeListener =
                LafManagerListener { source ->
                    val action =
                        if (AyuLaf.ownsThemeChange(source)) {
                            refreshRotation
                        } else {
                            val themeName = AyuLaf.currentThemeName(source)
                            suspend { reapplyAppearance(themeName) }
                        }
                    launch { runNotification(action) }
                }
            val toolkit = Toolkit.getDefaultToolkit()
            val subscription = Disposer.newDisposable("Studio focus")
            check(pendingActivations.compareAndSet(null, activations))
            try {
                val startWithoutProject =
                    withContext(Dispatchers.EDT) {
                        toolkit.addAWTEventListener(listener, AWTEvent.WINDOW_EVENT_MASK)
                        val bus = ApplicationManager.getApplication().messageBus.connect(subscription)
                        bus.subscribe(LafManagerListener.TOPIC, themeListener)
                        bus.subscribe(
                            ApplicationActivationListener.TOPIC,
                            object : ApplicationActivationListener {
                                override fun applicationActivated(ideFrame: IdeFrame) {
                                    launch { runNotification(syncAppearance) }
                                }
                            },
                        )
                        targets.activeProject()?.let(::requestActivation)
                        !targets.hasOpenProjects()
                    }
                if (startWithoutProject) runNotification { reapplyAppearance(null) }
                activations.receiveAsFlow().collect { runNotification(activate) }
            } finally {
                withContext(NonCancellable + Dispatchers.EDT) {
                    Disposer.dispose(subscription)
                    toolkit.removeAWTEventListener(listener)
                    activations.close()
                    pendingActivations.compareAndSet(activations, null)
                    state.set(null)
                    awaitingAppearance.set(null)
                }
            }
        }

    suspend fun activate(
        ready: StudioApplicationState.Ready,
        activation: Activation = Activation.FOCUSED_PROJECT,
        reapply: Boolean = shouldReapply(activation),
        observedTheme: String? = null,
    ): Submission<ApplyExecution> {
        val refresh = captureAppearanceRefresh(activation)
        val pending = observeActivation(activation, reapply)
        if (pending == null) {
            if (reapply) {
                val systemNotification = activation == Activation.SYSTEM_APPEARANCE
                awaitingAppearance.compareAndSet(
                    null,
                    AppearanceRefresh(syncAppearance = systemNotification, reapplyAccepted = !systemNotification),
                )
            }
            return Submission.NoChanges
        }
        val target =
            if (pending.project == null) {
                targets.observe(StudioTarget.Global).takeIf { it.presence == TargetPresence.ACTIVE }
            } else {
                targets.observeFocusedProject(pending.project)
            } ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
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
                        if (reapply) awaitingAppearance.compareAndSet(refresh, null)
                    }
                }
            }
        val syncAppearance = refresh?.syncAppearance == true
        val nativeChoice =
            observedTheme?.takeIf { name ->
                withContext(Dispatchers.EDT) { AyuLaf.currentThemeName() == name }
            }
        val projection =
            StudioFocusProjection(
                reapplyAccepted = reapply && (!syncAppearance || refresh.reapplyAccepted),
                syncAppearance = syncAppearance,
                observedTheme = nativeChoice,
            )
        return ready.coordinator.submitFocus(previous, incoming, UUID.randomUUID(), projection, readback)
    }

    private fun captureAppearanceRefresh(activation: Activation): AppearanceRefresh? =
        if (activation == Activation.SYSTEM_APPEARANCE) {
            awaitingAppearance.updateAndGet { pending ->
                AppearanceRefresh(syncAppearance = true, reapplyAccepted = pending?.reapplyAccepted == true)
            }
        } else {
            awaitingAppearance.get()
        }

    private suspend fun observeActivation(
        activation: Activation,
        reapply: Boolean,
    ): Focus? {
        if (activation == Activation.WINDOW_EVENT) return state.get()?.takeIf { it.project != null }
        return withContext(Dispatchers.EDT) {
            val project = targets.activeProject()
            val lastTarget =
                state
                    .get()
                    ?.accepted
                    ?.target
                    ?.target
            when {
                project != null -> recordActivation(project)
                reapply && !targets.hasOpenProjects() && lastTarget !is StudioTarget.Project -> recordActivation(null)
                else -> null
            }
        }
    }

    private suspend fun runNotification(action: suspend () -> Unit) {
        runCatchingPreservingCancellation { action() }.onFailure { LOG.warn("Studio focus notification failed", it) }
    }

    private fun recordActivation(project: Project?): Focus? =
        state.updateAndGet { previous ->
            if (previous != null &&
                previous.project === project
            ) {
                previous
            } else {
                Focus(project, accepted = previous?.accepted)
            }
        }

    private companion object {
        val LOG = logger<StudioPlatformFocus>()
        val nextGeneration = AtomicLong()
    }
}
