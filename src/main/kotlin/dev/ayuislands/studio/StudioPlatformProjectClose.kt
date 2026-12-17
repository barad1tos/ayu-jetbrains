package dev.ayuislands.studio

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ProjectManagerListener
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.rotation.RuntimeOwner
import dev.ayuislands.studio.model.AcceptedAppearance
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.runtime.StudioPlatformFocus
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.session.StudioLastProjectClose
import dev.ayuislands.studio.session.StudioLastProjectObservation
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.UUID

/** Captures the accepted project before IntelliJ removes it, then transfers it through the store. */
internal class StudioPlatformProjectClose(
    private val targets: StudioPlatformTargets,
    private val focus: StudioPlatformFocus,
    private val confirmedDocument: () -> StudioDocument?,
    private val accent: StudioPlatformAccent,
) : ProjectManagerListener {
    private data class ClosingProject(
        val project: Project,
        val target: TargetObservation,
        val previousGlobal: AcceptedAppearance,
    )

    private val requests = Channel<ClosingProject>(Channel.CONFLATED)
    private val subscription = Disposer.newDisposable("Studio last project close")
    private var awaitingSubscription = true
    private var pending: ClosingProject? = null

    @RequiresEdt
    fun listen() {
        if (!awaitingSubscription) return
        val bus = ApplicationManager.getApplication().messageBus.connect(subscription)
        bus.subscribe(ProjectManager.TOPIC, this)
        awaitingSubscription = false
    }

    @RequiresEdt
    fun stop() {
        awaitingSubscription = false
        Disposer.dispose(subscription)
        requests.close()
    }

    @RequiresEdt
    override fun projectClosing(project: Project) {
        if (!targets.isLastOpenProject(project)) return
        val target = focus.retireClosingTarget(project) ?: return
        val baseline = confirmedDocument()?.currents?.global ?: return
        pending = ClosingProject(project, target, baseline)
    }

    @RequiresEdt
    override fun projectClosed(project: Project) {
        val closing = pending?.takeIf { it.project === project } ?: return
        pending = null
        requests.trySend(closing)
    }

    suspend fun watch(ready: StudioApplicationState.Ready) {
        requests.receiveAsFlow().collect { closing ->
            runCatchingPreservingCancellation { transfer(ready, closing) }
                .onFailure { LOG.warn("Studio could not transfer the last project", it) }
        }
    }

    private suspend fun transfer(
        ready: StudioApplicationState.Ready,
        closing: ClosingProject,
    ) {
        if (targets.hasOpenProjects()) return
        val global = targets.observe(StudioTarget.Global)
        if (global.presence != TargetPresence.ACTIVE) return
        val outgoing = closing.target.copy(presence = TargetPresence.UNAVAILABLE)
        val observation = StudioLastProjectObservation(outgoing, global)
        val result =
            ready.coordinator.projects.closeLast(
                operation = UUID.randomUUID(),
                admits = { !targets.hasOpenProjects() && focus.isAcceptedTarget(closing.target) },
                onAccepted = {
                    accent.continuePublishedAccent(closing.project)
                    focus.continueWithoutProject(closing.project, outgoing, global)
                },
            ) { latest ->
                val current = StudioTargets.current(latest, outgoing.target) ?: return@closeLast null
                if (latest.currents.global != closing.previousGlobal) return@closeLast null
                val owner = RuntimeOwner(outgoing.target, current.revision)
                StudioLastProjectClose(owner, observation, latest, accent.closingAccent(closing.project))
            }
        when (result) {
            is Submission.Recovery -> LOG.warn("Studio last project close is awaiting recovery")
            is Submission.StoreUnavailable -> LOG.warn("Studio project close store failed: ${result.issue}")
            else -> Unit
        }
    }

    private companion object {
        val LOG = logger<StudioPlatformProjectClose>()
    }
}
