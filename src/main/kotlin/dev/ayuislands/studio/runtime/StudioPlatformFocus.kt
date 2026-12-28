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
import dev.ayuislands.studio.model.StudioList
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
import dev.ayuislands.studio.session.StudioThemeEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.awaitsAppearance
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

    private val serviceGeneration = nextGeneration.incrementAndGet()
    private val state = AtomicReference<Focus?>(null)
    private val pendingActivations = AtomicReference<Channel<Unit>?>(null)
    private val awaitingAppearance = AtomicReference<StudioFocusProjection?>()

    fun readContext(): RotationReadbackContext? = state.get()?.observed

    fun acceptedContext(project: Project?): RotationReadbackContext? {
        val context =
            with(state.get() ?: return null) {
                if (this.project !== project || observed != accepted) return null
                accepted ?: return null
            }
        return with(context.target) {
            if (presence != TargetPresence.ACTIVE) return null
            val belongsToTarget =
                if (project == null) {
                    target == StudioTarget.Global && !targets.hasOpenProjects()
                } else {
                    targets.matchesLifetime(project, generation)
                }
            context.takeIf { belongsToTarget }
        }
    }

    fun hasPendingStartupAppearance(): Boolean = awaitingAppearance.get() != null && state.get()?.accepted == null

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
        return with(current) { listOfNotNull(accepted?.target, observed?.target) }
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

    @RequiresEdt
    fun recordWelcome(): Boolean {
        // A delayed Welcome event must not replace a project or its in-flight close handoff.
        if (targets.hasOpenProjects() || state.get()?.accepted != null) return false
        recordActivation(null)
        return true
    }

    fun requestActivation(
        project: Project,
        reapplyAppearance: Boolean = false,
    ) {
        val activations = pendingActivations.get() ?: return
        recordActivation(project)
        if (reapplyAppearance) captureAppearanceRefresh(Activation.REAPPLY_APPEARANCE)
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
        reapplyAppearance: suspend () -> Unit,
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
                            // Capture the choice before callbacks can run out of order.
                            captureAppearanceRefresh(Activation.REAPPLY_APPEARANCE, AyuLaf.currentThemeName(source))
                            reapplyAppearance
                        }
                    launch { runNotification(action) }
                }
            val toolkit = Toolkit.getDefaultToolkit()
            val subscription = Disposer.newDisposable("Studio focus")
            check(pendingActivations.compareAndSet(null, activations))
            try {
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
                    if (state.get()?.accepted == null) {
                        // Even the same owner needs a first paint when its window takes focus.
                        captureAppearanceRefresh(Activation.REAPPLY_APPEARANCE)
                    }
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
                    awaitingAppearance.set(null)
                }
            }
        }

    suspend fun activate(
        ready: StudioApplicationState.Ready,
        activation: Activation = Activation.FOCUSED_PROJECT,
        reapply: Boolean = shouldReapply(activation),
        onProjectPending: () -> Unit = {},
    ): Submission<ApplyExecution> {
        val refresh = captureAppearanceRefresh(activation)
        val pending = observeActivation(activation, reapply) ?: return Submission.NoChanges
        val target =
            targets.observeOpeningTarget(pending.project)?.takeIf { it.presence == TargetPresence.ACTIVE }
                ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val document = ready.document ?: return Submission.Blocked(AcceptanceBlock.READ_ONLY)
        val availability =
            withContext(Dispatchers.EDT) { observePlatformRotation(document, target, observeEntitlement) }
        // A new window can take focus before projectOpened registers its appearance.
        // Registration requests another activation. Only startup also waits for a license.
        val last = pending.accepted
        val acceptedTarget = last?.target
        val entitlement = availability?.current?.entitlement
        if (awaitsAppearance(reapply, acceptedTarget?.target, target.target, entitlement)) {
            if (last != null) onProjectPending()
            return Submission.NoChanges
        }
        if (availability == null) return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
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
                        // Clear only the request processed by this Apply.
                        if (reapply) awaitingAppearance.compareAndSet(refresh, null)
                    }
                }
            }
        val syncAppearance = refresh?.syncAppearance == true
        val projection =
            StudioFocusProjection(
                reapplyAccepted = reapply && (!syncAppearance || refresh.reapplyAccepted),
                syncAppearance = syncAppearance,
                observedThemes = currentSelections(refresh),
            )
        return ready.coordinator.submitFocus(previous, incoming, UUID.randomUUID(), projection, readback)
    }

    private suspend fun currentSelections(refresh: StudioFocusProjection?): StudioList<String> {
        val choices = refresh?.observedThemes ?: return StudioList(emptyList())
        val latest = choices.lastOrNull() ?: return choices
        val current = withContext(Dispatchers.EDT) { AyuLaf.currentThemeName() }
        return if (current == latest) choices else StudioList(emptyList())
    }

    private fun captureAppearanceRefresh(
        activation: Activation,
        observedTheme: String? = null,
    ): StudioFocusProjection? =
        when (activation) {
            Activation.REAPPLY_APPEARANCE ->
                awaitingAppearance.updateAndGet { pending ->
                    val previous = pending ?: StudioFocusProjection()
                    previous.copy(
                        reapplyAccepted = true,
                        observedThemes =
                            StudioThemeEditing.observeNativeSelection(previous.observedThemes, observedTheme),
                    )
                }
            Activation.SYSTEM_APPEARANCE ->
                awaitingAppearance.updateAndGet { pending ->
                    (pending ?: StudioFocusProjection()).copy(syncAppearance = true)
                }
            Activation.WINDOW_EVENT, Activation.FOCUSED_PROJECT -> awaitingAppearance.get()
        }

    private suspend fun observeActivation(
        activation: Activation,
        reapply: Boolean,
    ): Focus? {
        if (activation == Activation.WINDOW_EVENT) return state.get()?.takeIf { it.project != null }
        return withContext(Dispatchers.EDT) {
            val project = targets.activeProject()
            when {
                project != null -> recordActivation(project)
                reapply && !targets.hasOpenProjects() && canRefreshGlobal() -> recordActivation(null)
                else -> null
            }
        }
    }

    private fun canRefreshGlobal(): Boolean {
        // Before the watcher starts, a direct request can establish Global. Once watching, wait for a real target.
        val previous = state.get() ?: return pendingActivations.get() == null
        return with(previous) {
            when (accepted?.target?.target) {
                StudioTarget.Global -> true
                is StudioTarget.Project -> false
                null -> project == null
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
