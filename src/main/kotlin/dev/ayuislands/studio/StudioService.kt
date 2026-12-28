package dev.ayuislands.studio

import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.StartupLicenseHandler
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ResolvedAccent
import dev.ayuislands.accent.resolveActiveProject
import dev.ayuislands.accent.toolbar.PopupCommand
import dev.ayuislands.accent.toolbar.QuickSwitcherPopup
import dev.ayuislands.accent.toolbar.QuickSwitcherProfilesSection
import dev.ayuislands.accent.toolbar.toolbarWarning
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.LicenseRecheckScheduler
import dev.ayuislands.licensing.LicenseRecheckSlot
import dev.ayuislands.licensing.resolveEntitlement
import dev.ayuislands.onboarding.FreeOnboardingEditor
import dev.ayuislands.onboarding.OnboardingEditor
import dev.ayuislands.onboarding.OnboardingOrchestrator
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.rotation.ClockSample
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.studio.fields.licenseRecheckDelayMs
import dev.ayuislands.studio.fields.resolveEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.AccentMappingsView
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.persistence.StudioLegacyView
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioThemeEditing
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioAccentSection
import dev.ayuislands.studio.ui.StudioCommunityLink
import dev.ayuislands.studio.ui.StudioNativeSettings
import dev.ayuislands.studio.ui.notifySettings
import kotlinx.coroutines.CancellationException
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
    val application by lazy { StudioApplicationLifetime(scope, StudioPlatformStorage()) }
}

internal fun logAccentPinFailure(failure: Throwable?) {
    if (failure != null && failure !is CancellationException) {
        logger<StudioService>().warn("Quick Switcher pin change failed (${failure.javaClass.simpleName})")
    }
}

/** Retains one native graph for the application service's lifetime. */
internal class StudioApplicationLifetime(
    private val scope: CoroutineScope,
    storage: StudioPlatformStorage,
    private val readLicense: () -> Boolean? = LicenseChecker::isLicensed,
) {
    // Modal Apply and Cancel wait for the same writer. Its appearance callbacks must be
    // able to finish on the EDT while Settings is open. Keep other service work non-modal.
    private val appearanceScope = CoroutineScope(scope.coroutineContext + ModalityState.any().asContextElement())

    val platform =
        createStudioPlatformApplication(
            storage = storage,
            observeEntitlement = ::observeEntitlement,
            rotationBindings =
                StudioRotationBindings(
                    scope = appearanceScope,
                    clock = { ClockSample(System.currentTimeMillis(), System.nanoTime()) },
                    scheduler = AppExecutorUtil.getAppScheduledExecutorService(),
                    reportFault = { LOG.warn("Ayu Islands could not advance accent rotation: $it") },
                ),
        )

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                platform.opened.first()
                licenseChanged()
                awaitCancellation()
            } finally {
                platform.close()
            }
        }
    }

    suspend fun open(welcomeScreen: Boolean = false): StudioApplicationState {
        scope.ensureActive()
        val state = platform.open(appearanceScope, welcomeScreen = welcomeScreen)
        val reason = (state as? StudioApplicationState.Unavailable)?.reason
        return when ((reason as? StudioBootstrapResult.ReadOnly)?.state?.issue) {
            StoreIssue.LOCKED, StoreIssue.IO ->
                platform.open(appearanceScope, retry = true, welcomeScreen = welcomeScreen)
            else -> state
        }
    }

    fun startApplication() {
        scope.launch { open(welcomeScreen = true) }
    }

    fun licenseChanged() {
        appearanceScope.launch { refreshLicense() }
    }

    fun acceptedLegacyView(target: StudioTarget = StudioTarget.Global): StudioLegacyView? =
        platform.studio.confirmedDocument()?.let { StudioLegacyProjection.project(it, target) }

    fun acceptedMappings(): AccentMappingsView? =
        platform.studio.confirmedDocument()?.let(StudioLegacyProjection::mappings)

    fun openPremiumOnboarding(
        project: Project,
        file: VirtualFile,
    ): OnboardingEditor =
        OnboardingEditor(
            project,
            file,
            platform.onboardingFontActions(project, scope),
            platform.onboardingAppearance(project, scope),
        ) { observeEntitlement() == LicenseEntitlement.LICENSED }

    fun openFreeOnboarding(
        project: Project,
        file: VirtualFile,
    ): FreeOnboardingEditor = FreeOnboardingEditor(project, file, platform.freeOnboardingAppearance(project, scope))

    fun openWhatsNew(
        project: Project,
        onUnavailable: () -> Unit,
    ) {
        scope.launch(Dispatchers.EDT) {
            if (!project.isDisposed && !platform.openWhatsNew(project, scope)) onUnavailable()
        }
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
            QuickSwitcherPopup.showStudio(anchor, context, profiles, observeEntitlement())
        }
    }

    @RequiresEdt
    fun quickSwitcherAccent(): ResolvedAccent? {
        val context = quickSwitcherContext() ?: return null
        return platform.acceptedAccentChain(platform.quickSwitcherProject, context)?.resolvedAccent
    }

    @RequiresEdt
    fun pinQuickSwitcherAccent(onPublished: (ResolvedAccent) -> Unit = {}): Deferred<Submission<ApplyExecution>>? =
        submitQuickSwitcherPin(StudioQuickSwitcherSession::pinProjectAccent, onPublished)

    @RequiresEdt
    fun toggleQuickSwitcherPin(onPublished: (ResolvedAccent) -> Unit = {}): Deferred<Submission<ApplyExecution>>? =
        submitQuickSwitcherPin(StudioQuickSwitcherSession::toggleProjectPin, onPublished)

    @RequiresEdt
    fun changeQuickSwitcherAccent(change: (AccentContext, AccentHex?) -> AccentHex?) {
        val project = platform.quickSwitcherProject
        val context = quickSwitcherContext() ?: return
        val theme = AyuVariant.currentThemeName()
        if (observeEntitlement() != LicenseEntitlement.LICENSED) return

        scope.launch(Dispatchers.EDT) {
            submitToolbarCommand(PopupCommand.COLOR, project, context, theme) { session, qualify ->
                val previous = AccentHex.of(session.confirmedAccent(context)?.winner?.hex)
                val next =
                    change(context, previous)
                        ?: return@submitToolbarCommand Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
                session.chooseAccent(context, next, qualify)
            }
        }
    }

    @RequiresEdt
    private fun submitQuickSwitcherPin(
        execute: suspend (StudioQuickSwitcherSession, AccentContext.Ayu, () -> Boolean) -> Submission<ApplyExecution>,
        onPublished: (ResolvedAccent) -> Unit,
    ): Deferred<Submission<ApplyExecution>>? {
        val project = platform.quickSwitcherProject ?: return null
        val theme = AyuVariant.currentThemeName()
        val context = quickSwitcherContext() as? AccentContext.Ayu ?: return null
        if (observeEntitlement() != LicenseEntitlement.LICENSED) return null

        return scope.async(Dispatchers.EDT) {
            val result =
                submitToolbarCommand(PopupCommand.PIN, project, context, theme) { session, qualify ->
                    execute(session, context, qualify)
                }
            if (result is Submission.Admitted && result.isAccepted() && quickSwitcherContext(project) == context) {
                platform.acceptedAccentChain(project, context)?.resolvedAccent?.let(onPublished)
            }
            result
        }
    }

    private suspend fun submitToolbarCommand(
        command: PopupCommand,
        project: Project?,
        context: AccentContext,
        theme: String,
        execute: suspend (StudioQuickSwitcherSession, () -> Boolean) -> Submission<ApplyExecution>,
    ): Submission<ApplyExecution> {
        val session = platform.openQuickSwitcher(project)
        val result =
            when {
                session == null -> Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
                platform.quickSwitcherProject !== project -> Submission.Blocked(AcceptanceBlock.TARGET_REPLACED)
                quickSwitcherContext() != context || AyuVariant.currentThemeName() != theme ->
                    Submission.Blocked(AcceptanceBlock.STALE_SESSION)
                observeEntitlement() != LicenseEntitlement.LICENSED ->
                    Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED)
                else ->
                    execute(session) {
                        AyuVariant.currentThemeName() == theme && observeEntitlement() == LicenseEntitlement.LICENSED
                    }
            }
        toolbarWarning(command, result)?.let { notifySettings(it, NotificationType.WARNING) }
        return result
    }

    @RequiresEdt
    private fun quickSwitcherContext(project: Project?): AccentContext? =
        if (platform.quickSwitcherProject === project) quickSwitcherContext() else null

    fun quickSwitcherContext(): AccentContext? {
        val document = platform.studio.confirmedDocument() ?: return null
        val theme = StudioThemeEditing.project(document.shared.system, StudioList(emptyList()))
        if (!theme.quickSwitcherVisible) return null
        return AccentContext.detect {
            val plugins = StudioPluginsEditing.settings(document.shared.plugins)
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
        if (project.isDisposed) return
        if (!AyuVariant.isAyuActive()) {
            val ready = platform.studio.readyAuthority() ?: return
            val settings = acceptedLegacyView()?.settings ?: return
            val welcome =
                OnboardingOrchestrator.resolveWelcome(
                    freeOnboardingShown = settings.freeOnboardingShown,
                    isReturningUser = ready.returningUserAtStartup,
                ) ?: return
            if (project.isDisposed) return
            platform.scheduleOnboardingWizard(welcome, project, StartupLicenseHandler.computeAdaptiveDelay(), scope)
            return
        }
        withContext(Dispatchers.EDT) {
            if (!project.isDisposed) {
                EditorScrollbarManager.getInstance(project)
                ProjectViewScrollbarManager.getInstance(project)
            }
        }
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
        val entitlement = observation?.run { runtime.resolveEntitlement(rawLicense, observedAtMs).entitlement }
        val completed =
            entitlement != null &&
                platform.runStartupEntitlement(entitlement, project, wizardDelayMs, scope, observe)
        if (completed) {
            scheduleLicenseCheck(LicenseRecheckSlot.TRANSITION, completed = true, ::licenseChanged)
        } else {
            scheduleLicenseCheck(LicenseRecheckSlot.STARTUP, completed = false) {
                scope.launch { checkStartupEntitlement(project, wizardDelayMs) }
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
        scheduleLicenseCheck(LicenseRecheckSlot.TRANSITION, accepted, ::licenseChanged)
    }

    private suspend fun scheduleLicenseCheck(
        slot: LicenseRecheckSlot,
        completed: Boolean,
        check: () -> Unit,
    ) {
        val delayMs =
            if (completed) {
                val runtime = platform.studio.confirmedDocument()?.runtime ?: return
                runtime.licenseRecheckDelayMs(System.currentTimeMillis()) ?: return
            } else {
                LICENSE_RECHECK_MS
            }
        withContext(Dispatchers.EDT) {
            LicenseRecheckScheduler.getInstance().schedule(slot, delayMs, check)
        }
    }

    suspend fun openSettings(
        variant: AyuVariant,
        context: SettingsOpenContext,
        createAccentSection: ((DraftRecord) -> Unit, () -> Unit) -> StudioAccentSection,
        openCommunityLink: (StudioCommunityLink) -> Unit,
    ): StudioNativeSettings? {
        scope.ensureActive()
        if (platform.studio.publishedState() !is StudioApplicationState.Ready) open()

        suspend fun openCapturedSettings() =
            platform.openSettings(appearanceScope, variant, createAccentSection, openCommunityLink) { context }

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
