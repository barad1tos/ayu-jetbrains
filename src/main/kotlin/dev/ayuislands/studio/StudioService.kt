package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.StartupLicenseHandler
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.accent.toolbar.QuickSwitcherPopup
import dev.ayuislands.accent.toolbar.QuickSwitcherProfilesSection
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.LicenseRecheckScheduler
import dev.ayuislands.licensing.LicenseRecheckSlot
import dev.ayuislands.licensing.resolveEntitlement
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.studio.fields.licenseRecheckDelayMs
import dev.ayuislands.studio.fields.resolveEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioThemeEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioAccentSection
import dev.ayuislands.studio.ui.StudioCommunityLink
import dev.ayuislands.studio.ui.StudioNativeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.JComponent

@Service(Service.Level.APP)
internal class StudioService(
    scope: CoroutineScope,
) {
    val application by lazy { StudioApplicationLifetime(scope, StudioPlatformStorage(Dispatchers.IO)) }
}

/** Retains one native graph for the application service's lifetime. */
internal class StudioApplicationLifetime(
    private val scope: CoroutineScope,
    storage: StudioPlatformStorage,
    private val readLicense: () -> Boolean? = LicenseChecker::isLicensed,
) {
    val platform =
        createStudioPlatformApplication(
            storage = storage,
            observeEntitlement = ::observeEntitlement,
            rotationBindings =
                StudioRotationBindings(
                    scope = scope,
                    clock = { ClockSample(System.currentTimeMillis(), System.nanoTime()) },
                    scheduler = AppExecutorUtil.getAppScheduledExecutorService(),
                    reportFault = { LOG.warn("Ayu Islands could not advance accent rotation: $it") },
                ),
        )

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                platform.opened.first()
                scope.launch { refreshLicense() }
                awaitCancellation()
            } finally {
                platform.close()
            }
        }
    }

    suspend fun open(): StudioApplicationState {
        scope.ensureActive()
        val state = platform.open(scope)
        val reason = (state as? StudioApplicationState.Unavailable)?.reason
        return when ((reason as? StudioBootstrapResult.ReadOnly)?.state?.issue) {
            StoreIssue.LOCKED, StoreIssue.IO -> platform.open(scope, retry = true)
            else -> state
        }
    }

    fun startApplication() {
        scope.launch { open() }
    }

    fun licenseChanged() {
        scope.launch { refreshLicense() }
    }

    @RequiresEdt
    fun showQuickSwitcher(anchor: JComponent) {
        if (!anchor.isShowing) return
        val project = platform.quickSwitcherProject
        val context = quickSwitcherContext() ?: return
        val currentContext = { quickSwitcherContext(project) }
        scope.launch(Dispatchers.EDT) {
            if (currentContext() != context) return@launch
            val session = platform.openQuickSwitcher(project) ?: return@launch
            if (!anchor.isShowing || currentContext() != context) return@launch
            val popupScope = CoroutineScope(scope.coroutineContext + Dispatchers.EDT)
            val profiles =
                QuickSwitcherProfilesSection(session, popupScope, currentContext = currentContext) {
                    if (project?.isDisposed != true) {
                        ShowSettingsUtil.getInstance().showSettingsDialog(project, "Ayu Islands")
                    }
                }
            val licensed = observeEntitlement() == LicenseEntitlement.LICENSED
            QuickSwitcherPopup.showStudio(anchor, context, profiles, licensed)
        }
    }

    @RequiresEdt
    fun quickSwitcherAccent(): ResolvedAccent? {
        val context = quickSwitcherContext() ?: return null
        return platform.toolbarAccent(platform.quickSwitcherProject, context)
    }

    @RequiresEdt
    fun pinQuickSwitcherAccent(onPublished: (ResolvedAccent) -> Unit = {}): Deferred<Submission<ApplyExecution>>? =
        submitQuickSwitcherPin(StudioQuickSwitcherSession::pinProjectAccent, onPublished)

    @RequiresEdt
    fun toggleQuickSwitcherPin(onPublished: (ResolvedAccent) -> Unit = {}): Deferred<Submission<ApplyExecution>>? =
        submitQuickSwitcherPin(StudioQuickSwitcherSession::toggleProjectPin, onPublished)

    @RequiresEdt
    private fun submitQuickSwitcherPin(
        execute: suspend (StudioQuickSwitcherSession, AccentContext.Ayu, () -> Boolean) -> Submission<ApplyExecution>,
        onPublished: (ResolvedAccent) -> Unit,
    ): Deferred<Submission<ApplyExecution>>? {
        val project = platform.quickSwitcherProject ?: return null
        val theme = AyuVariant.currentThemeName()
        val context = quickSwitcherContext() as? AccentContext.Ayu ?: return null
        val qualifyCommand = {
            AyuVariant.currentThemeName() == theme && observeEntitlement() == LicenseEntitlement.LICENSED
        }
        if (!qualifyCommand()) return null

        return scope.async(Dispatchers.EDT) {
            val session =
                platform.openQuickSwitcher(project)
                    ?: return@async Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            if (!qualifyCommand() || platform.quickSwitcherProject !== project) {
                return@async Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
            }
            val result = execute(session, context, qualifyCommand)
            val settlement = (result as? Submission.Admitted)?.result?.settlement
            if (settlement is ApplySettlement.Accepted && quickSwitcherContext(project) == context) {
                platform.toolbarAccent(project, context)?.let(onPublished)
            }
            result
        }
    }

    @RequiresEdt
    private fun quickSwitcherContext(project: Project?): AccentContext? =
        if (platform.quickSwitcherProject === project) quickSwitcherContext() else null

    private fun quickSwitcherContext(): AccentContext? {
        val shared = platform.studio.confirmedDocument()?.shared ?: return null
        if (!StudioThemeEditing.project(shared.system, StudioList(emptyList())).quickSwitcherVisible) return null
        return AccentContext.detect {
            val plugins = StudioPluginsEditing.settings(shared.plugins)
            plugins.isEnabled(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS) &&
                plugins.isEnabled(StudioPluginsToggle.EXTERNAL_QUICK_SWITCHER)
        }
    }

    suspend fun startProject(project: Project): Submission<StudioDocument> {
        scope.ensureActive()
        if (project.isDefault || project.isDisposed) return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)

        return when (val authority = open()) {
            is StudioApplicationState.Ready -> platform.projectOpened(project)
            is StudioApplicationState.Unavailable -> Submission.Blocked(authority.acceptanceBlock)
            StudioApplicationState.Loading, StudioApplicationState.Closed ->
                Submission.Blocked(AcceptanceBlock.READ_ONLY)
        }
    }

    suspend fun finishProjectStartup(project: Project) {
        if (project.isDisposed || AyuVariant.detect() == null) return
        checkStartupEntitlement(project, StartupLicenseHandler.computeAdaptiveDelay())
        platform.showIfUpdated(project, scope)
    }

    private suspend fun checkStartupEntitlement(
        openingProject: Project,
        wizardDelayMs: Int,
    ) {
        if (AyuVariant.detect() == null || platform.studio.readyAuthority() == null) return
        val project = withContext(Dispatchers.EDT) { resolveActiveProject() } ?: openingProject
        if (project.isDisposed) return
        platform.projectActivated(syncAppearance = true)
        val observe = { platform.observeNativeEntitlement(project, readLicense) }
        val observation = observe()
        val runtime = platform.studio.confirmedDocument()?.runtime ?: return
        val entitlement = observation?.let { runtime.resolveEntitlement(it.rawLicense, it.observedAtMs).entitlement }
        val completed =
            entitlement != null &&
                platform.runStartupEntitlement(entitlement, project, wizardDelayMs, scope, observe)
        if (completed) {
            scheduleLicenseCheck(LicenseRecheckSlot.TRANSITION, completed = true, ::refreshLicense)
        } else {
            scheduleLicenseCheck(LicenseRecheckSlot.STARTUP, completed = false) {
                checkStartupEntitlement(project, wizardDelayMs)
            }
        }
    }

    private suspend fun refreshLicense() {
        if (platform.studio.readyAuthority() == null) return
        val project = withContext(Dispatchers.EDT) { resolveActiveProject() }
        val accepted =
            platform
                .refreshEntitlement {
                    platform.observeNativeEntitlement(project, readLicense)?.takeIf { it.rawLicense != null }
                }.isAccepted()
        scheduleLicenseCheck(LicenseRecheckSlot.TRANSITION, accepted, ::refreshLicense)
    }

    private suspend fun scheduleLicenseCheck(
        slot: LicenseRecheckSlot,
        completed: Boolean,
        check: suspend () -> Unit,
    ) {
        val delayMs = if (completed) licenseRecheckDelay() ?: return else LICENSE_RECHECK_MS
        withContext(Dispatchers.EDT) {
            LicenseRecheckScheduler.getInstance().schedule(slot, delayMs) {
                scope.launch { check() }
            }
        }
    }

    private fun licenseRecheckDelay(): Long? =
        platform.studio
            .confirmedDocument()
            ?.runtime
            ?.licenseRecheckDelayMs(System.currentTimeMillis())

    suspend fun openSettings(
        variant: AyuVariant,
        context: SettingsOpenContext,
        createAccentSection: ((DraftRecord) -> Unit, () -> Unit) -> StudioAccentSection,
        openCommunityLink: (StudioCommunityLink) -> Unit,
    ): StudioNativeSettings? {
        scope.ensureActive()
        if (platform.studio.publishedState() !is StudioApplicationState.Ready) open()

        suspend fun openCapturedSettings() =
            platform.openSettings(scope, variant, createAccentSection, openCommunityLink) { context }

        val settings = openCapturedSettings()
        val project = context.project
        if (settings != null || project == null) return settings
        return if (platform.projectOpened(project) is Submission.Admitted) openCapturedSettings() else null
    }

    private fun observeEntitlement(): LicenseEntitlement {
        val rawLicense = readLicense()
        val now = System.currentTimeMillis()
        val retained = platform.studio.confirmedDocument()?.runtime
        return (retained?.resolveEntitlement(rawLicense, now) ?: resolveEntitlement(rawLicense, 0, now)).entitlement
    }

    private companion object {
        const val LICENSE_RECHECK_MS = 5_000L
        val LOG = logger<StudioApplicationLifetime>()
    }
}
