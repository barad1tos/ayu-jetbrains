package dev.ayuislands.studio

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.AppExecutorUtil
import dev.ayuislands.StartupLicenseHandler
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.resolveActiveProject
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
import dev.ayuislands.studio.persistence.StoreIssue
import dev.ayuislands.studio.runtime.StudioRotationBindings
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.ui.StudioAccentSection
import dev.ayuislands.studio.ui.StudioCommunityLink
import dev.ayuislands.studio.ui.StudioNativeSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    suspend fun open(retry: Boolean = false): StudioApplicationState {
        scope.ensureActive()
        return platform.open(scope, retry)
    }

    fun startApplication() {
        scope.launch { open() }
    }

    fun licenseChanged() {
        scope.launch { refreshLicense() }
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
        val state = platform.studio.publishedState()
        val readOnly = (state as? StudioApplicationState.Unavailable)?.reason as? StudioBootstrapResult.ReadOnly
        val issue = readOnly?.state?.issue
        val retry = issue == StoreIssue.LOCKED || issue == StoreIssue.IO
        if (state == StudioApplicationState.Loading || retry) open(retry = retry)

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
