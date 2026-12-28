package dev.ayuislands.studio

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ProjectManagerListener
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.ayuislands.AyuLaf
import dev.ayuislands.AyuPlugin
import dev.ayuislands.StartupLicenseHandler
import dev.ayuislands.UpdateNotifier
import dev.ayuislands.accent.AccentContext
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.SystemAppearanceProvider
import dev.ayuislands.accent.elements.BracketFadeManager
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.accent.toolbar.VariantThemeNameResolver
import dev.ayuislands.font.FontCatalog
import dev.ayuislands.font.FontInstaller
import dev.ayuislands.font.FontPreset
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.licensing.notifyTrialExpiryWarning
import dev.ayuislands.onboarding.FreeOnboardingAppearance
import dev.ayuislands.onboarding.FreeOnboardingChoice
import dev.ayuislands.onboarding.OnboardingAppearance
import dev.ayuislands.onboarding.OnboardingFontActions
import dev.ayuislands.onboarding.OnboardingSchedulerService
import dev.ayuislands.onboarding.WizardAction
import dev.ayuislands.rotation.RotationAvailability
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.settings.SettingsOpenContextSource
import dev.ayuislands.settings.StartupVersionChange
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.fields.resolveEntitlement
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptanceObservation
import dev.ayuislands.studio.model.ApplyContext
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.EffectObservation
import dev.ayuislands.studio.model.RotationAvailabilityObservation
import dev.ayuislands.studio.model.StudioApplyCommand
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOnboardingChoice
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.StudioThemeChoice
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.TargetPresence
import dev.ayuislands.studio.persistence.StudioAppearanceStore
import dev.ayuislands.studio.persistence.StudioLegacyProjection
import dev.ayuislands.studio.persistence.StudioTargetLifetime
import dev.ayuislands.studio.persistence.openStudioFiles
import dev.ayuislands.studio.runtime.StudioPlatformFocus
import dev.ayuislands.studio.runtime.StudioPlatformTargets
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplyInputs
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioApplyLeases
import dev.ayuislands.studio.session.StudioEntitlementObservation
import dev.ayuislands.studio.session.StudioFontCommand
import dev.ayuislands.studio.session.StudioProjectOpen
import dev.ayuislands.studio.session.StudioQuickSwitcherSession
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.appearanceRefreshProblem
import dev.ayuislands.studio.session.canRetryAppearanceRefresh
import dev.ayuislands.studio.session.didPinProjectIcon
import dev.ayuislands.studio.session.hasInstalledFont
import dev.ayuislands.studio.session.observeSystemAppearance
import dev.ayuislands.studio.session.withSystemAppearance
import dev.ayuislands.studio.ui.StudioAccentSection
import dev.ayuislands.studio.ui.StudioCommunityLink
import dev.ayuislands.studio.ui.StudioNativeSettings
import dev.ayuislands.studio.ui.StudioOverrideContext
import dev.ayuislands.studio.ui.StudioSettingsHost
import dev.ayuislands.studio.ui.migrationRecoverySettings
import dev.ayuislands.studio.ui.settingsBindings
import dev.ayuislands.whatsnew.WhatsNewLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

private val LOG = logger<StudioPlatformApplication>()

internal fun createStudioPlatformApplication(
    storage: StudioPlatformStorage,
    observeEffects: suspend (ApplyRequest, StudioDocument) -> EffectObservation = { _, _ ->
        EffectObservation(capabilityRevision = 0)
    },
    observeEntitlement: () -> LicenseEntitlement,
    applyLeases: StudioApplyLeases? = null,
    rotationBindings: StudioRotationBindings? = null,
): StudioPlatformApplication {
    val ioDispatcher = storage.ioDispatcher
    val configDirectory = storage.directory
    val optionsDirectory = configDirectory.resolve("options")
    val userHome = System.getProperty("user.home")
    val targets = StudioPlatformTargets(ioDispatcher = ioDispatcher)
    val bracketScopeOwner = Any()
    val accent =
        StudioPlatformAccent(
            targets,
            ioDispatcher,
            publishBracketScope = { color -> BracketFadeManager.publishConfirmedScope(bracketScopeOwner, color) },
            observeEntitlement = observeEntitlement,
        )
    val focus = StudioPlatformFocus(targets, observeEntitlement)
    val observeAppearance = suspend { withContext(ioDispatcher) { SystemAppearanceProvider.resolve() } }
    val studio =
        StudioApplication(
            openStore = { StudioAppearanceStore(openStudioFiles(configDirectory.resolve("ayu-islands/studio"))) },
            bootstrap = { store -> StudioBootstrap(store, optionsDirectory, userHome) },
            ioDispatcher = ioDispatcher,
            observations =
                StudioObservations(
                    applyInputs = { request, document ->
                        val target = targets.observe(request.session.target)
                        val context =
                            ApplyContext(
                                AcceptanceObservation(AuthorityStatus.READY, target),
                                StudioList(emptyList()),
                            )
                        val effects =
                            observeEffects(request, document).withPlatformFont(request, document, context, ioDispatcher)
                        val observed =
                            withContext(Dispatchers.EDT) {
                                effects.withPlatformRotation(document, target, observeEntitlement)
                            }
                        ApplyInputs(context, observed)
                    },
                    focusedProject = targets::focusedTarget,
                ),
            applyLeases =
                (applyLeases ?: targets.createApplyLeases())
                    .withSystemAppearance(
                        nativeContext = { Dispatchers.EDT },
                        observeAppearance = observeAppearance,
                    ).withPlatformEditorEffects(
                        ioDispatcher,
                        observeEntitlement,
                        storage.editorSchemes,
                        accent,
                    ).withPlatformWorkspaceEffects(observeEntitlement)
                    .withPlatformGlowEffects(targets, accent, observeEntitlement),
            transactionId = { UUID.randomUUID().toString() },
            rotationBindings = rotationBindings?.withDefaultReadback(focus::readContext, focus::refreshRotationContext),
            closeNativeEffects = accent::close,
        )
    val projectClose = StudioPlatformProjectClose(targets, focus, studio::confirmedDocument, accent)
    return StudioPlatformApplication(studio, targets, focus, projectClose, accent, observeAppearance)
}

/** The IDE project and the native Apply owners observe the same project lifetime. */
internal class StudioPlatformApplication(
    val studio: StudioApplication,
    private val targets: StudioPlatformTargets,
    private val focus: StudioPlatformFocus,
    private val projectClose: StudioPlatformProjectClose,
    private val accent: StudioPlatformAccent,
    private val observeAppearance: suspend () -> SystemAppearanceProvider.Appearance?,
) {
    private val lifecycle = Mutex()
    private val appearanceSync = Mutex()
    private val openEvents = MutableSharedFlow<Unit>(replay = 1)
    val opened = openEvents.asSharedFlow()
    val refreshLanguageAccent: (Project) -> Unit = { project ->
        focus.refreshLanguageAccent(project, studio.confirmedDocument())
    }
    private var focusWatcher: Job? = null
    private var trialEndAwaitingSave = false
    private var systemAppearance: SystemAppearanceProvider.Appearance? = null

    suspend fun open(
        scope: CoroutineScope,
        retry: Boolean = false,
        welcomeScreen: Boolean = false,
    ): StudioApplicationState =
        lifecycle.withLock {
            withContext(Dispatchers.EDT) { projectClose.listen() }
            val recovering = retry && studio.publishedState() is StudioApplicationState.Unavailable
            val authority = if (retry) studio.retry() else studio.start()
            if (authority !is StudioApplicationState.Ready) return@withLock authority
            if (recovering) targets.openProjectTargets().forEach { projectOpened(it.project) }
            if (authority.fontInventory.seedDiscoveredFonts() !is Submission.Admitted) {
                LOG.warn("Could not confirm the discovered fonts in Ayu Islands Settings")
            }
            if (focusWatcher?.isActive != true) {
                focusWatcher?.join()
                focusWatcher =
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        coroutineScope {
                            launch(start = CoroutineStart.UNDISPATCHED) { projectClose.watch(authority) }
                            focus.watch(
                                activate = { applyFocus(StudioPlatformFocus.Activation.WINDOW_EVENT) },
                                refreshRotation = { studio.retry() },
                                reapplyAppearance = { applyFocus(StudioPlatformFocus.Activation.REAPPLY_APPEARANCE) },
                                syncAppearance = { projectActivated(syncAppearance = true) },
                            )
                        }
                    }
                openEvents.emit(Unit)
            }
            if (welcomeScreen && withContext(Dispatchers.EDT) { focus.recordWelcome() }) {
                applyFocus(StudioPlatformFocus.Activation.REAPPLY_APPEARANCE)
            }
            authority
        }

    suspend fun close() {
        withContext(NonCancellable) {
            lifecycle.withLock {
                focusWatcher?.cancelAndJoin()
                focusWatcher = null
                withContext(Dispatchers.EDT) { projectClose.stop() }
                studio.close()
            }
        }
    }

    /** Keeps Settings on its opening target and lets disclosure saves outlive the view. */
    suspend fun openSettings(
        applicationScope: CoroutineScope,
        variant: AyuVariant,
        createAccentSection: ((DraftRecord) -> Unit, () -> Unit) -> StudioAccentSection,
        openCommunityLink: (StudioCommunityLink) -> Unit,
        captureContext: () -> SettingsOpenContext =
            SettingsOpenContextSource(focusedProject = targets::activeProject)::capture,
    ): StudioNativeSettings? {
        val state = studio.publishedState()
        if (state is StudioApplicationState.Unavailable) {
            return migrationRecoverySettings(state.reason) { open(applicationScope, retry = true) }
        }
        val authority = state as? StudioApplicationState.Ready ?: return null
        val context = withContext(Dispatchers.EDT) { captureContext() }
        val target = targets.observeOpeningTarget(context.project) ?: return null
        val document = authority.document ?: return null
        if (StudioTargets.current(document, target.target) == null) return null

        return StudioNativeSettings(
            createHost = opening@{
                val latest = authority.document ?: return@opening null
                if (StudioTargets.current(latest, target.target) == null) return@opening null
                val modality = ModalityState.current().asContextElement()
                val settingsScope = CoroutineScope(applicationScope.coroutineContext + Dispatchers.EDT + modality)
                val bindings =
                    authority.settings
                        .settingsBindings(
                            settingsScope,
                            metadataContext = ModalityState.any().asContextElement(),
                            observeTarget = targets::observe,
                        ).copy(
                            overrides = StudioOverrideContext(context.project),
                            fonts = createStudioPlatformFontContext(context.project, authority, settingsScope),
                            syntaxContext = context,
                            watchAccepted = { refresh ->
                                settingsScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    authority.appearanceSettlements.onSubscription { emit(Unit) }.collect {
                                        authority.document?.let(refresh)
                                    }
                                }
                            },
                        )
                StudioSettingsHost(
                    initial = latest,
                    variant = variant,
                    capturedTarget = target,
                    coordinator = authority.coordinator,
                    bindings = bindings,
                    createAccentSection = createAccentSection,
                    version = AyuPlugin.findLoadedPlugin(AyuPlugin.ID)?.version ?: "unknown",
                    openCommunityLink = openCommunityLink,
                )
            },
        )
    }

    @get:RequiresEdt
    val quickSwitcherProject: Project?
        get() = targets.activeProject()

    fun acceptedAccentChain(
        project: Project?,
        context: AccentContext,
    ) = accent.acceptedAccentChain(project, context)

    /** Prepares the opening project's accepted accent for readback on the EDT. */
    suspend fun openQuickSwitcher(project: Project?): StudioQuickSwitcherSession? {
        val authority = studio.readyAuthority() ?: return null
        val target = targets.observeOpeningTarget(project) ?: return null
        if (target.presence != TargetPresence.ACTIVE) return null
        val document = authority.document ?: return null
        if (StudioTargets.current(document, target.target) == null) return null
        val opened = project?.let { StudioPlatformTargets.OpenProject(it, target.target as StudioTarget.Project) }
        return StudioQuickSwitcherSession.open(document, target, authority.coordinator) prepare@{ accepted ->
            val readback =
                try {
                    withContext(Dispatchers.EDT) { accent.chains(accepted, opened) }
                } catch (failure: RuntimeException) {
                    failure.rethrowIfCancelled()
                    LOG.warn("Could not prepare the confirmed Quick Switcher accent", failure)
                    return@prepare { null }
                }
            { context ->
                val sameRevision = authority.document?.header == accepted.header
                val sameProject = project == null || targets.matchesLifetime(project, target.generation)
                if (sameRevision && sameProject && targets.isFocused(project)) readback(context) else null
            }
        }
    }

    fun observeNativeEntitlement(
        project: Project?,
        readLicense: () -> Boolean?,
    ): StudioEntitlementObservation? {
        val context = focus.acceptedContext(project) ?: return null
        val rawLicense = readLicense()
        if (context != focus.acceptedContext(project)) return null
        return StudioEntitlementObservation(
            target = context.target,
            capabilityRevision = context.capabilityRevision,
            rawLicense = rawLicense,
            observedAtMs = System.currentTimeMillis(),
            limitations = StudioList(emptyList()),
        )
    }

    /** Complete the same startup steps after either an immediate or a deferred license observation. */
    suspend fun runStartupEntitlement(
        confirmedEntitlement: LicenseEntitlement,
        project: Project,
        delayMs: Int,
        applicationScope: CoroutineScope,
        observe: () -> StudioEntitlementObservation?,
    ): Boolean {
        if (confirmedEntitlement == LicenseEntitlement.UNKNOWN || project.isDisposed) return false
        val authority = studio.readyAuthority() ?: return false

        val wizard = studio.prepareStartupWizard(confirmedEntitlement) ?: return false
        if (project.isDisposed) return false

        fun StudioEntitlementObservation.entitlementFor(runtime: StudioRuntimeState): LicenseEntitlement =
            runtime.resolveEntitlement(rawLicense, observedAtMs).entitlement

        val licensed = confirmedEntitlement == LicenseEntitlement.LICENSED
        val applied =
            refreshEntitlement(initializeLicensedStartup = licensed) {
                if (project.isDisposed) return@refreshEntitlement null
                val runtime = authority.document?.runtime ?: return@refreshEntitlement null
                observe()?.takeIf { it.entitlementFor(runtime) == confirmedEntitlement }
            }
        if (!applied.isAccepted()) {
            LOG.warn("Could not confirm Ayu Islands startup entitlement (${applied.javaClass.simpleName})")
            return false
        }
        if (!licensed) {
            val acknowledged =
                showTrialEndNotice(project) { runtime ->
                    observe()?.entitlementFor(runtime) ?: LicenseEntitlement.UNKNOWN
                }
            if (!acknowledged) return false
        }
        scheduleOnboardingWizard(wizard, project, delayMs, applicationScope)
        showTrialExpiryWarning(confirmedEntitlement, project)
        return true
    }

    suspend fun scheduleStartupOnboarding(
        confirmedEntitlement: LicenseEntitlement,
        project: Project,
        delayMs: Int,
        applicationScope: CoroutineScope,
    ) {
        if (confirmedEntitlement == LicenseEntitlement.UNKNOWN || project.isDisposed) return
        val wizard = studio.prepareStartupWizard(confirmedEntitlement) ?: return
        scheduleOnboardingWizard(wizard, project, delayMs, applicationScope)
    }

    /** The acknowledgement belongs to the application once the project has opened the editor. */
    suspend fun scheduleOnboardingWizard(
        action: WizardAction,
        project: Project,
        delayMs: Int,
        applicationScope: CoroutineScope,
    ) {
        if (studio.readyAuthority() == null) return
        StartupLicenseHandler.handleWizardAction(action, project, delayMs) { wizard ->
            applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                if (!studio.recordWizardOpened(wizard)) {
                    LOG.warn(
                        "Could not confirm Ayu Islands onboarding history for $wizard",
                    )
                }
            }
        }
    }

    suspend fun scheduleWhatsNew(
        project: Project,
        currentVersion: String,
        applicationScope: CoroutineScope,
    ): Boolean {
        val document = studio.readyAuthority()?.document ?: return false
        val settings = StudioLegacyProjection.project(document, StudioTarget.Global)?.settings ?: return false
        return WhatsNewLauncher.openIfEligible(
            project,
            currentVersion,
            settings.lastWhatsNewShownVersion,
        ) { version -> saveWhatsNewHistory(version, applicationScope) }
    }

    suspend fun showIfUpdated(
        project: Project,
        applicationScope: CoroutineScope,
    ) {
        val version = AyuPlugin.findLoadedPlugin(AyuPlugin.ID)?.version ?: return
        // Recording a version without a window would skip the first interactive welcome.
        if (OnboardingSchedulerService.forInteractiveProject(project) == null) return
        val update = studio.submitWhenReady { it.settings.recordStartupVersion(version, UUID.randomUUID()) }
        if (update !is Submission.Admitted) {
            LOG.warn("Could not confirm the installed Ayu Islands version $version: $update")
            return
        }
        if (update.result != StartupVersionChange.UPDATED) return
        if (scheduleWhatsNew(project, version, applicationScope)) return
        withContext(Dispatchers.EDT) {
            if (!project.isDisposed) UpdateNotifier.showBalloon(project, version)
        }
    }

    suspend fun showTrialExpiryWarning(
        confirmedEntitlement: LicenseEntitlement,
        project: Project,
    ) {
        if (confirmedEntitlement != LicenseEntitlement.LICENSED || project.isDisposed) return
        val daysRemaining = LicenseChecker.getTrialDaysRemaining() ?: return
        currentCoroutineContext().ensureActive()
        // Once the markers are recorded, delivery belongs to the application.
        withContext(NonCancellable) {
            val prepared =
                studio.submitWhenReady { authority ->
                    authority.settings.prepareTrialExpiryWarning(daysRemaining, UUID.randomUUID())
                }
            if (prepared !is Submission.Admitted) {
                LOG.warn("Could not confirm the Ayu Islands trial expiry warning: $prepared")
                return@withContext
            }
            if (prepared.result) {
                withContext(Dispatchers.EDT) {
                    notifyTrialExpiryWarning(project.takeUnless { it.isDisposed }, daysRemaining)
                }
            }
        }
    }

    suspend fun showTrialEndNotice(
        project: Project,
        observeEntitlement: (StudioRuntimeState) -> LicenseEntitlement,
    ): Boolean {
        if (project.isDisposed) return false
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) {
            lifecycle.withLock {
                val document = studio.readyAuthority()?.document ?: return@withLock false
                val settings =
                    StudioLegacyProjection.project(document, StudioTarget.Global)?.settings ?: return@withLock false
                val eligible =
                    withContext(Dispatchers.EDT) notice@{
                        if (project.isDisposed ||
                            observeEntitlement(document.runtime) != LicenseEntitlement.UNLICENSED
                        ) {
                            return@notice false
                        }
                        if (!settings.trialExpiredNotified && !trialEndAwaitingSave) {
                            LicenseChecker.notifyTrialExpired(project)
                            trialEndAwaitingSave = true
                        }
                        true
                    }
                if (!eligible) return@withLock false
                if (settings.trialExpiredNotified) {
                    trialEndAwaitingSave = false
                    return@withLock true
                }

                val saved = studio.submitWhenReady { it.settings.markTrialEndShown(UUID.randomUUID()) }
                if (saved is Submission.Admitted) {
                    trialEndAwaitingSave = false
                    true
                } else {
                    LOG.warn("Could not confirm the Ayu Islands trial end notice: $saved")
                    false
                }
            }
        }
    }

    /** Reconciles live entitlement. Only licensed startup opts into initializing defaults. */
    suspend fun refreshEntitlement(
        initializeLicensedStartup: Boolean = false,
        observe: () -> StudioEntitlementObservation?,
    ): Submission<ApplyExecution> =
        lifecycle.withLock {
            // The license observer requires an accepted target, even on the Welcome screen.
            if (focus.hasPendingStartupAppearance()) {
                val startup = applyFocus(StudioPlatformFocus.Activation.FOCUSED_PROJECT)
                if (!startup.isAccepted()) return@withLock startup
            }
            withContext(NonCancellable) {
                val result =
                    studio.submitWhenReady { authority ->
                        authority.coordinator.submitEntitlement(
                            UUID.randomUUID(),
                            initializeLicensedStartup = initializeLicensedStartup,
                            observe = observe,
                        )
                    }
                val licensed = result.acceptedDocument()?.runtime?.confirmedEntitlement() == LicenseEntitlement.LICENSED
                val startupAlreadyLicensed = initializeLicensedStartup && result == Submission.NoChanges
                if (licensed || startupAlreadyLicensed) trialEndAwaitingSave = false
                result
            }
        }

    suspend fun openWhatsNew(
        project: Project,
        applicationScope: CoroutineScope,
    ): Boolean {
        if (studio.readyAuthority() == null) return false
        return WhatsNewLauncher.openManually(project) { version -> saveWhatsNewHistory(version, applicationScope) }
    }

    private fun saveWhatsNewHistory(
        version: String,
        applicationScope: CoroutineScope,
    ) {
        applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!studio.recordWhatsNewOpened(version)) {
                LOG.warn("Could not confirm Ayu Islands What's New history for $version")
            }
        }
    }

    fun onboardingFontActions(
        project: Project?,
        scope: CoroutineScope,
    ): OnboardingFontActions {
        val select: (FontPreset) -> Unit =
            { preset ->
                val entry = FontCatalog.requirePreset(preset)
                scope.launch(Dispatchers.EDT) {
                    val submission = selectOnboardingFont(project, preset)
                    val result = (submission as? Submission.Admitted)?.result
                    if (project?.isDisposed == true) return@launch
                    when (result?.settlement) {
                        is ApplySettlement.Accepted, is ApplySettlement.AcceptedCleanupPending -> Unit
                        else ->
                            FontInstaller.notify(
                                entry,
                                project,
                                FontInstaller.FailureKind.APPLY_FAILED,
                                NotificationType.WARNING,
                            )
                    }
                }
            }
        val install =
            scope.studioFontInstaller(
                record = { registration ->
                    studio.submitWhenReady { it.fontInventory.recordRegistration(registration) }
                },
                selectAvailableFont = select,
            )
        return OnboardingFontActions(
            isInstalled = { preset -> studio.confirmedDocument()?.hasInstalledFont(preset) == true },
            select = select,
            install = { entry, consent, complete -> install(entry, consent, project, complete) },
        )
    }

    private suspend fun selectOnboardingFont(
        project: Project?,
        preset: FontPreset,
    ): Submission<ApplyExecution> =
        studio.submitWhenReady { ready ->
            val target =
                targets.observeOpeningTarget(project)
                    ?: return@submitWhenReady Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            ready.coordinator.submitFont(StudioFontCommand.Select(preset, target), UUID.randomUUID())
        }

    fun onboardingAppearance(
        project: Project?,
        scope: CoroutineScope,
    ): OnboardingAppearance =
        OnboardingAppearance { glow, font, completed ->
            scope.applyOnboarding(project, completed, { reportPresetFailure(it, font, project) }) {
                submitOnboarding(project, StudioOnboardingChoice.Preset(glow, font))
            }
        }

    fun freeOnboardingAppearance(
        project: Project?,
        scope: CoroutineScope,
    ): FreeOnboardingAppearance =
        FreeOnboardingAppearance { choice, completed ->
            scope.applyOnboarding(project, completed, { reportFreeAppearanceFailure(project) }) {
                val selection =
                    studioChoice(choice)
                        ?: return@applyOnboarding Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
                submitOnboarding(project, selection)
            }
        }

    private suspend fun submitOnboarding(
        project: Project?,
        choice: StudioOnboardingChoice,
    ): Submission<ApplyExecution> =
        studio.submitWhenReady { ready ->
            val target =
                targets.observeOpeningTarget(project)
                    ?: return@submitWhenReady Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            val operation = UUID.randomUUID()
            try {
                ready.coordinator.submit(StudioApplyCommand.Onboarding(target, choice), operation)
            } finally {
                withContext(NonCancellable) { ready.coordinator.acknowledge(operation) }
            }
        }

    suspend fun projectActivated(syncAppearance: Boolean = false): Submission<ApplyExecution> =
        appearanceSync.withLock {
            withContext(Dispatchers.EDT) { projectClose.listen() }
            val observed =
                if (syncAppearance) studio.confirmedDocument()?.observeSystemAppearance(observeAppearance) else null
            val activation =
                if (observed?.needsChange == true && systemAppearance != observed.value) {
                    StudioPlatformFocus.Activation.SYSTEM_APPEARANCE
                } else {
                    StudioPlatformFocus.Activation.FOCUSED_PROJECT
                }
            val result = applyFocus(activation)
            if (observed != null &&
                result.isAccepted() &&
                withContext(Dispatchers.EDT) { AyuLaf.currentThemeName() == observed.theme }
            ) {
                systemAppearance = observed.value
            }
            result
        }

    private suspend fun applyFocus(activation: StudioPlatformFocus.Activation): Submission<ApplyExecution> {
        var awaitingProject = false
        val submission =
            studio.submitWhenReady { ready ->
                val reapply = focus.shouldReapply(activation)

                suspend fun activate() = focus.activate(ready, activation, reapply) { awaitingProject = true }

                val initial = activate()
                if (!reapply) return@submitWhenReady initial

                val refreshed = if (initial.canRetryAppearanceRefresh()) activate() else initial
                refreshed.appearanceRefreshProblem()?.let { problem ->
                    LOG.warn("Studio could not settle the native appearance refresh: $problem")
                }
                refreshed
            }
        // Retrying before registration would cancel the previous project's rotation timer.
        if (awaitingProject) return submission
        val settlement = (submission as? Submission.Admitted)?.result?.settlement
        if (submission == Submission.NoChanges || settlement == ApplySettlement.NotAccepted) studio.retry()
        return submission
    }

    suspend fun projectOpened(project: Project): Submission<StudioDocument> {
        val opened =
            targets.openProjectTargets().singleOrNull { it.project === project }
                ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
        val iconColor = studio.confirmedDocument()?.let { accent.projectIconAccent(it, opened.target.key) }
        val subscription = Disposer.newDisposable("Studio project open")
        return try {
            val admission =
                withContext(Dispatchers.EDT) {
                    val observation = targets.observeOpenProject(opened) ?: return@withContext null
                    val openLifetime = StudioTargetLifetime(observation)
                    ApplicationManager.getApplication().messageBus.connect(subscription).subscribe(
                        ProjectManager.TOPIC,
                        object : ProjectManagerListener {
                            override fun projectClosing(closingProject: Project) {
                                if (closingProject === project) openLifetime.update(null)
                            }
                        },
                    )
                    StudioProjectOpen(observation, project.name, iconAccent = iconColor) to openLifetime
                } ?: return Submission.Blocked(AcceptanceBlock.TARGET_UNAVAILABLE)
            with(admission) {
                val request = first
                val lifetime = second
                val operation = UUID.randomUUID()
                val initial = studio.openProject(request, operation, lifetime, accent::isIconAccentLicensed)
                val submission =
                    if (initial is Submission.Recovery) {
                        studio.openProject(request, operation, lifetime, accent::isIconAccentLicensed)
                    } else {
                        initial
                    }
                if (submission is Submission.Admitted && withContext(Dispatchers.EDT) { targets.isFocused(project) }) {
                    val pinnedIcon = didPinProjectIcon(submission.result, request, operation)
                    focus.requestActivation(project, reapplyAppearance = pinnedIcon)
                }
                submission
            }
        } finally {
            Disposer.dispose(subscription)
        }
    }
}

private suspend fun StudioApplication.prepareStartupWizard(confirmed: LicenseEntitlement): WizardAction? {
    val prepared =
        submitWhenReady {
            with(it) {
                settings.prepareStartupOnboarding(
                    isReturningUser = returningUserAtStartup,
                    isLicensedOrGrace = confirmed == LicenseEntitlement.LICENSED,
                    operation = UUID.randomUUID(),
                )
            }
        }
    if (prepared is Submission.Admitted) return prepared.result
    LOG.warn("Could not confirm Ayu Islands startup onboarding: $prepared")
    return null
}

internal fun Submission<ApplyExecution>.isAccepted(): Boolean =
    this == Submission.NoChanges || acceptedDocument() != null

private fun Submission<ApplyExecution>.acceptedDocument(): StudioDocument? =
    when (val settlement = (this as? Submission.Admitted)?.result?.settlement) {
        is ApplySettlement.Accepted -> settlement.document
        is ApplySettlement.AcceptedCleanupPending -> settlement.document
        else -> null
    }

@RequiresEdt
private fun studioChoice(choice: FreeOnboardingChoice): StudioOnboardingChoice? =
    when (choice) {
        is FreeOnboardingChoice.Theme -> {
            val name = VariantThemeNameResolver.resolveThemeName(choice.variant, islandsUi = true)
            StudioOnboardingChoice.Theme(StudioThemeChoice(source = null, selected = name))
        }
        is FreeOnboardingChoice.Accent -> AyuVariant.detect()?.let { StudioOnboardingChoice.Accent(it, choice.color) }
    }

@RequiresEdt
private fun CoroutineScope.applyOnboarding(
    project: Project?,
    completed: (Boolean) -> Unit,
    reportFailure: (Submission<ApplyExecution>?) -> Unit,
    apply: suspend () -> Submission<ApplyExecution>,
) {
    launch(Dispatchers.EDT, start = CoroutineStart.UNDISPATCHED) {
        var accepted = false
        try {
            currentCoroutineContext().ensureActive()
            val result = apply()
            accepted = result.isAccepted()
            if (!accepted && project?.isDisposed != true) reportFailure(result)
        } catch (failure: RuntimeException) {
            failure.rethrowIfCancelled()
            LOG.warn("Could not apply the onboarding appearance", failure)
            if (project?.isDisposed != true) reportFailure(null)
        } finally {
            completed(accepted)
        }
    }
}

private fun reportFreeAppearanceFailure(project: Project?) {
    Notifications.Bus.notify(
        Notification(
            "Ayu Islands",
            "Couldn't apply the onboarding choice",
            "Check the current theme in Ayu Islands Settings, then try again.",
            NotificationType.WARNING,
        ),
        project,
    )
}

private fun reportPresetFailure(
    result: Submission<ApplyExecution>?,
    font: FontPreset,
    project: Project?,
) {
    val message =
        when ((result as? Submission.Blocked)?.reason) {
            AcceptanceBlock.FONT_INSTALL -> "Install ${font.fontFamily} from its font card, then try the preset again."
            AcceptanceBlock.FONT_REINSTALL -> "Reinstall ${font.fontFamily} in Ayu Islands Settings, then retry."
            AcceptanceBlock.FONT_RESTART -> "Restart the IDE to make ${font.fontFamily} available, then retry."
            else -> "Review the current appearance in Ayu Islands Settings, then try the preset again."
        }
    Notifications.Bus.notify(
        Notification("Ayu Islands", "Couldn't apply the onboarding preset", message, NotificationType.WARNING),
        project,
    )
}

@RequiresEdt
internal fun EffectObservation.withPlatformRotation(
    document: StudioDocument,
    target: TargetObservation,
    observeEntitlement: () -> LicenseEntitlement,
): EffectObservation =
    copy(rotationAvailability = observePlatformRotation(document, target, observeEntitlement) ?: rotationAvailability)

@RequiresEdt
internal fun observePlatformRotation(
    document: StudioDocument,
    target: TargetObservation,
    observeEntitlement: () -> LicenseEntitlement,
): RotationAvailabilityObservation? {
    if (target.presence != TargetPresence.ACTIVE) return null
    val current = StudioTargets.current(document, target.target) ?: return null
    val followsSystem = StudioAccentPolicy.followsSystem(current.appearance, document.shared.systemAccentPolicy)
    val availability =
        RotationAvailability(
            entitlement = observeEntitlement(),
            effectiveFollowSystem = followsSystem,
            variant = AyuVariant.detect(),
            targetValid = true,
            recoveryPending = document.runtime.rotation?.recoveryFault != null,
        )
    return RotationAvailabilityObservation(availability, document.runtime.confirmedEntitlement())
}
