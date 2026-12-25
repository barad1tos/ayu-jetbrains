package dev.ayuislands.studio.ui

import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.ActionLink
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ChromeDecorationsProbe
import dev.ayuislands.accent.ChromeSupport
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.settings.runCleanupSteps
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.AcceptedAppearance
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogStage
import dev.ayuislands.studio.model.DraftDiscardReadback
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.DraftRestoreReadback
import dev.ayuislands.studio.model.DraftWriteResult
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.PreviewMode
import dev.ayuislands.studio.model.SessionWork
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioOverrideEdit
import dev.ayuislands.studio.model.StudioProfileChoice
import dev.ayuislands.studio.model.StudioSettingsSection
import dev.ayuislands.studio.model.StudioSettingsView
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.SystemAccentPolicy
import dev.ayuislands.studio.model.TargetObservation
import dev.ayuislands.studio.model.selectedSettingsSection
import dev.ayuislands.studio.persistence.StudioSettingsPersistence
import dev.ayuislands.studio.session.ApplyExecution
import dev.ayuislands.studio.session.ApplySettlement
import dev.ayuislands.studio.session.StudioAccentContinuationPolicy
import dev.ayuislands.studio.session.StudioAccentPolicy
import dev.ayuislands.studio.session.StudioApplyCandidate
import dev.ayuislands.studio.session.StudioApplyCoordinator
import dev.ayuislands.studio.session.StudioCatalogPolicy
import dev.ayuislands.studio.session.StudioChromeTintEditing
import dev.ayuislands.studio.session.StudioDisclosure
import dev.ayuislands.studio.session.StudioDisclosureSave
import dev.ayuislands.studio.session.StudioDraftPolicy
import dev.ayuislands.studio.session.StudioDraftRecovery
import dev.ayuislands.studio.session.StudioElementEditing
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioOverrideEdits
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioRotationEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioSyntaxEditing
import dev.ayuislands.studio.session.StudioTargets
import dev.ayuislands.studio.session.StudioThemeEdit
import dev.ayuislands.studio.session.StudioThemeEditing
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.util.UUID
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** UI metadata submissions are delivered in order on the EDT. */
internal data class StudioSettingsBindings(
    val retireDraft: suspend (String) -> DraftWriteResult,
    val rememberExpanded: (StudioDisclosure, Boolean, (StudioDisclosureSave) -> Unit) -> Unit,
    val recordSettingsVisit: StudioVisitWriter,
    val overrides: StudioOverrideContext? = null,
    val chromeSupport: () -> ChromeSupport = ChromeDecorationsProbe::probe,
    val isAppearanceLicensed: () -> Boolean = LicenseChecker::isLicensedOrGrace,
    val accentElements: StudioElementContext = StudioElementContext(),
    val fonts: StudioFontContext = StudioFontContext.availabilityOnly(),
    val syntaxContext: SettingsOpenContext = SettingsOpenContext.EMPTY,
    val profileNamePrompt: StudioProfileNamePrompt = ::askStudioProfileName,
    val draftRecovery: StudioDraftRecoveryBinding? = null,
    val hiddenDraftPrompt: HiddenDraftPrompt = ::askHiddenDraft,
    val conflictPrompt: PersistedConflictPrompt = ::askPersistedConflicts,
    val watchAccepted: ((StudioDocument) -> Unit) -> Job? = { null },
)

/** UI metadata saves outlive an individual Settings window on the application EDT scope. */
internal fun StudioSettingsPersistence.settingsBindings(
    scope: CoroutineScope,
    metadataContext: CoroutineContext = EmptyCoroutineContext,
    observeTarget: suspend (StudioTarget) -> TargetObservation,
): StudioSettingsBindings =
    StudioSettingsBindings(
        retireDraft = ::retireDraft,
        rememberExpanded = { disclosure, expanded, completed ->
            scope.recordMetadata(metadataContext, completed) {
                setExpanded(disclosure, expanded, UUID.randomUUID())
            }
        },
        recordSettingsVisit = { section, seen, completed ->
            scope.recordMetadata(metadataContext, completed) {
                recordSettingsVisit(section, seen, UUID.randomUUID())
            }
        },
        draftRecovery = StudioDraftRecoveryBinding(scope, observeTarget, ::restoreDraft, ::discardDraft),
    )

private fun <T> CoroutineScope.recordMetadata(
    metadataContext: CoroutineContext,
    completed: (T) -> Unit,
    record: suspend () -> T,
) {
    launch(start = CoroutineStart.UNDISPATCHED) {
        // Apply can take the same queue while its modal progress blocks Settings callbacks.
        val submitted = async(metadataContext, start = CoroutineStart.UNDISPATCHED) { record() }
        completed(submitted.await())
    }
}

/** Binds native Settings sections to the target captured when the view opens. */
internal class StudioSettingsHost(
    initial: StudioDocument,
    private val variant: AyuVariant,
    private val capturedTarget: TargetObservation,
    private val coordinator: StudioApplyCoordinator,
    private val bindings: StudioSettingsBindings,
    createAccentSection: (replaceDraft: (DraftRecord) -> Unit, revealSystemRule: () -> Unit) -> StudioAccentSection,
    version: String,
    openCommunityLink: (StudioCommunityLink) -> Unit,
) : AutoCloseable {
    private var document = initial
    private val acceptedAppearance: AcceptedAppearance
        get() = checkNotNull(StudioTargets.current(document, capturedTarget.target))

    private var session = newSession()
        set(value) {
            field = value
            registration.update(value)
        }
    private val registration = coordinator.liveSettings.track(session)
    private var currentDraft = session.work.selected
    private var restoredDrafts = emptySet<DraftId>()
    private var preview = PreviewMode.CURRENT
    private var section = initial.auxiliary.ui.selectedSettingsSection()
    private val badges = StudioBadgeVisits(initial, bindings.recordSettingsVisit, { !isClosed }) { render() }
    private var authority = AuthorityStatus.READY
    private var pendingAcceptance: Submission.Retained? = null
    private var pendingRetirement: String? = null
    private var isBusy = false
    private var isClosed = false
    private val canEdit: Boolean
        get() = !isClosed && !isBusy && (authority == AuthorityStatus.READY || hasAcceptedCleanup)
    private val canManageSavedDrafts: Boolean
        get() = canEdit && !isModified && pendingRetirement == null
    private val recovery: StudioDraftRecoveryControls? =
        bindings.draftRecovery?.let { binding ->
            StudioDraftRecoveryControls(
                binding,
                capturedTarget,
                retire = { request ->
                    if (!canManageSavedDrafts) {
                        false
                    } else {
                        whileBusy {
                            val result = binding.discard(request, coordinator.liveSettings.attachedIds())
                            refreshDraftOffers(result.document)
                            if (result is DraftDiscardReadback.Failed) {
                                val stillOffered =
                                    StudioDraftRecovery
                                        .offers(document, coordinator.liveSettings.attachedIds())
                                        .any { (id, generation) ->
                                            id == request.source && generation == request.generation
                                        }
                                val message =
                                    if (stillOffered) {
                                        "Could not discard the saved draft. Try again."
                                    } else {
                                        "This version of the saved draft is no longer available."
                                    }
                                Messages.showErrorDialog(panel, message, "Discard Saved Draft")
                                false
                            } else {
                                true
                            }
                        }
                    }
                },
            ) { request ->
                if (!canManageSavedDrafts) {
                    false
                } else {
                    whileBusy {
                        val attached = coordinator.liveSettings.attachedIds()
                        when (val result = binding.restore(request, attached)) {
                            is DraftRestoreReadback.Restored -> {
                                document = result.document
                                val baseline = newSession().work.drafts.single()
                                currentDraft = baseline.id
                                val record = result.record
                                val recovered = record.work
                                restoredDrafts = recovered.drafts.map { it.id }.toSet()
                                session =
                                    record.copy(
                                        generation = record.generation + 1,
                                        work = recovered.copy(drafts = StudioList(recovered.drafts + baseline)),
                                    )
                                preview = PreviewMode.DRAFT
                                true
                            }
                            is DraftRestoreReadback.Failed -> {
                                refreshDraftOffers(result.document)
                                val stillOffered =
                                    StudioDraftRecovery
                                        .offers(document, coordinator.liveSettings.attachedIds())
                                        .any { it.id == request.source }
                                val message =
                                    if (stillOffered) {
                                        "Could not restore the saved draft. Try again."
                                    } else {
                                        "This saved draft is no longer available."
                                    }
                                Messages.showErrorDialog(panel, message, "Restore Saved Draft")
                                false
                            }
                        }
                    }
                }
            }
        }
    private val profileMenu =
        StudioProfileMenu(bindings.profileNamePrompt, recovery?.menus.orEmpty()) { command ->
            if (!canEdit) {
                false
            } else {
                when (val result = StudioCatalogPolicy.stage(document, session.work, command)) {
                    is CatalogStage.Staged -> {
                        val selected = session.work.drafts.single { it.id == session.work.selected }
                        val work =
                            if (command is CatalogCommand.Delete && selected.source?.id == command.id) {
                                result.work.copy(selected = currentDraft)
                            } else {
                                result.work
                            }
                        if (work != session.work) update(work)
                        true
                    }
                    is CatalogStage.Rejected -> false
                }
            }
        }
    private val accent = createAccentSection(::replaceDraft, ::focusAccentRule)
    private val theme =
        StudioThemeControls(
            accent.systemAppearanceAvailable,
            disclosure(StudioDisclosure.SYSTEM),
            ::editTheme,
            ::editAccentRule,
        )
    private val overrides =
        bindings.overrides?.let { context ->
            StudioOverrideControls(
                context,
                disclosure(StudioDisclosure.OVERRIDES),
                ::editOverride,
                setProjectIconAccent = { editTheme(StudioThemeEdit.ProjectIconAccent(it)) },
                onExpanded = { if (section == StudioSettingsSection.ACCENT) visitSettings() },
            )
        }
    private val chromeTinting =
        StudioChromeTintControls(bindings.chromeSupport, disclosure(StudioDisclosure.CHROME_TINTING), ::replaceDraft)
    private val rotation =
        StudioRotationControls(
            disclosure(StudioDisclosure.ACCENT_ROTATION),
            setWidgetVisible = { editTheme(StudioThemeEdit.QuickSwitcherWidget(it)) },
            onDraftChanged = ::replaceDraft,
        )
    private val blockedElements = bindings.accentElements.blockedElements()
    private val elements =
        StudioElementControls(
            disclosure(StudioDisclosure.ACCENT_ELEMENTS),
            blockedElements,
            ::replaceDraft,
            accent::highlightElement,
        )
    private val resetAccent = ActionLink("Reset accent to default…") { accent.reset() }
    private val profileSections =
        StudioProfileSections(::replaceDraft, ::stageDraft, ::disclosure) { id ->
            if (section == StudioSettingsSection.GLOW) badges.seen(id)
        }
    private val sharedSections = StudioSharedSections(variant, { document.shared }, { session.work }, ::update)
    private val fonts = StudioFontComposition(bindings.fonts, ::stageDraft, sharedSections::stageSystem) { render() }
    private val syntax =
        StudioSyntaxComposition(
            variant,
            bindings.syntaxContext,
            ::stageDraft,
            sharedSections::syntaxColors,
        ) { render() }
    private val accentContent =
        StudioSectionContent(
            StudioSettingsSection.ACCENT,
            JPanel(BorderLayout(0, StudioUiTokens.spacing().groupGap)).apply {
                add(accent.content.component, BorderLayout.NORTH)
                add(theme.component, BorderLayout.CENTER)
                add(
                    JPanel(BorderLayout(0, StudioUiTokens.spacing().groupGap)).apply {
                        overrides?.let { add(it.component, BorderLayout.NORTH) }
                        add(chromeTinting.component, BorderLayout.CENTER)
                        add(
                            JPanel(BorderLayout(0, StudioUiTokens.spacing().groupGap)).apply {
                                add(rotation.component, BorderLayout.NORTH)
                                add(elements.component, BorderLayout.CENTER)
                                add(
                                    JPanel(BorderLayout()).apply { add(resetAccent, BorderLayout.LINE_START) },
                                    BorderLayout.SOUTH,
                                )
                            },
                            BorderLayout.SOUTH,
                        )
                    },
                    BorderLayout.SOUTH,
                )
            },
            accent.content.preview,
            accent.content.comparisonHost,
        )

    val panel =
        StudioSettingsPanel(
            buildList {
                add(accentContent)
                add(fonts.content)
                add(syntax.content)
                addAll(profileSections.content)
                addAll(sharedSections.content)
            },
            version = version,
            selectProfile = ::selectProfile,
            selectPreview = { mode ->
                preview = mode
                render()
            },
            selectSection = ::visitSettings,
            openCommunityLink = openCommunityLink,
            profileActions = profileMenu,
            variant = variant,
        ).also { render(it) }

    init {
        visitSettings()
    }

    private val acceptedWatcher =
        bindings.watchAccepted { latest ->
            val badgesChanged = badges.refresh(latest)
            if (canManageSavedDrafts && latest.header.revision > document.header.revision) {
                val mode = preview
                refreshDraftOffers(latest)
                preview = mode
                render()
            } else if (badgesChanged) {
                render()
            }
        }

    val isModified: Boolean
        get() = hasDraftChanges || isBusy || authority == AuthorityStatus.RECOVERY

    private val hasDraftChanges: Boolean
        get() = StudioApplyCandidate.hasPending(session.work)

    private val hasAcceptedCleanup: Boolean
        get() = pendingAcceptance?.execution?.settlement is ApplySettlement.AcceptedCleanupPending

    override fun close() {
        isClosed = true
        acceptedWatcher?.cancel()
        runCleanupSteps(fonts::close, syntax::close, { overrides?.close() }, { recovery?.close() }, registration::close)
    }

    suspend fun apply(
        operation: UUID,
        onSettlement: (UUID, ApplyExecution) -> Unit = { _, _ -> },
    ): Submission<ApplyExecution> =
        whileBusy {
            resumePending(operation, onSettlement)?.let { return@whileBusy it }
            if (!canApplyPremiumEdits()) return@whileBusy Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED)
            pendingRetirement?.let { abandonedId ->
                val retirement = finishRetirement(abandonedId)
                if (retirement is DraftWriteResult.Failed) return@whileBusy Submission.FlushFailed(retirement.code)
            }
            reconcileCancellation(operation, onSettlement) {
                val request = ApplyRequest(session, capturedTarget.generation)
                val result =
                    submitWithReview(
                        StudioReviewDialogs(
                            panel,
                            bindings.hiddenDraftPrompt,
                            bindings.profileNamePrompt,
                            bindings.conflictPrompt,
                        ),
                        document,
                        request,
                        restage = { work ->
                            update(work)
                            session
                        },
                    ) { reviewed -> submitDraft(reviewed, operation) }
                when (result) {
                    is Submission.Admitted -> settle(operation, result.result, onSettlement)
                    is Submission.Retained -> settle(result.operation, result.execution, onSettlement)
                    is Submission.StoreUnavailable -> authority = AuthorityStatus.READ_ONLY
                    is Submission.Recovery -> authority = AuthorityStatus.RECOVERY
                    else -> Unit
                }
                result
            }
        }

    private suspend fun submitDraft(
        request: ApplyRequest,
        operation: UUID,
    ): Submission<ApplyExecution> =
        if (canApplyPremiumEdits()) {
            coordinator.submit(request, operation)
        } else {
            Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED)
        }

    private suspend fun resumePending(
        operation: UUID,
        onSettlement: (UUID, ApplyExecution) -> Unit,
    ): Submission<ApplyExecution>? {
        val retained = pendingAcceptance ?: return null
        val existingOperation = retained.operation
        val execution =
            reconcileCancellation(existingOperation, onSettlement) {
                requireNotNull(coordinator.retry(existingOperation)).also {
                    settle(existingOperation, it, onSettlement)
                }
            }
        return when {
            execution.settlement !is ApplySettlement.Finished || !hasDraftChanges -> Submission.Admitted(execution)
            operation == existingOperation -> Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
            else -> null
        }
    }

    private suspend fun <T> reconcileCancellation(
        operation: UUID,
        onSettlement: (UUID, ApplyExecution) -> Unit,
        action: suspend () -> T,
    ): T =
        try {
            action()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                coordinator.outcome(operation)?.let { settle(operation, it, onSettlement) }
            }
            throw cancelled
        }

    suspend fun cancel(): DraftWriteResult =
        whileBusy {
            currentCoroutineContext().ensureActive()
            val result =
                withContext(NonCancellable) {
                    val abandoned = pendingRetirement ?: session.id.takeIf { hasDraftChanges }
                    val retirement =
                        if (abandoned == null) {
                            DraftWriteResult.Saved(document.header.revision)
                        } else {
                            finishRetirement(abandoned)
                        }
                    // A failed acknowledgement still detaches this draft from the view.
                    session = newSession()
                    currentDraft = session.work.selected
                    restoredDrafts = emptySet()
                    preview = PreviewMode.CURRENT
                    retirement
                }
            currentCoroutineContext().ensureActive()
            result
        }

    private suspend fun finishRetirement(sessionId: String): DraftWriteResult =
        bindings.retireDraft(sessionId).also { result ->
            pendingRetirement = if (result is DraftWriteResult.Failed) sessionId else null
        }

    private suspend fun <T> whileBusy(action: suspend () -> T): T {
        check(SwingUtilities.isEventDispatchThread() && !isBusy && !isClosed) { "The Studio view is unavailable" }
        isBusy = true
        return try {
            render()
            action()
        } finally {
            isBusy = false
            if (!isClosed) render()
        }
    }

    private fun refreshDraftOffers(latest: StudioDocument?) {
        if (latest == null || latest.header == document.header) return
        val appearanceChanged =
            latest.currents != document.currents ||
                latest.catalog != document.catalog ||
                latest.shared != document.shared
        document = latest
        if (!appearanceChanged) return
        session = newSession()
        currentDraft = session.work.selected
        restoredDrafts = emptySet()
        preview = PreviewMode.CURRENT
    }

    private suspend fun settle(
        operation: UUID,
        execution: ApplyExecution,
        onSettlement: (UUID, ApplyExecution) -> Unit,
    ) {
        val outcome = execution.settlement
        when (outcome) {
            is ApplySettlement.Accepted -> refreshAccepted(outcome.document)
            is ApplySettlement.AcceptedCleanupPending -> refreshAccepted(outcome.document)
            else -> Unit
        }
        val isFinished = outcome is ApplySettlement.Finished
        pendingAcceptance = if (isFinished) null else Submission.Retained(operation, execution)
        authority = if (isFinished) AuthorityStatus.READY else AuthorityStatus.RECOVERY
        onSettlement(operation, execution)
        if (isFinished) coordinator.acknowledge(operation)
    }

    private fun refreshAccepted(accepted: StudioDocument) {
        if (accepted.header == document.header) return
        document = accepted
        accepted.sessions
            .singleOrNull { (id, generation) ->
                id == session.id && generation > session.generation
            }?.let {
                session = it
                currentDraft = it.work.selected
            }
        preview = PreviewMode.CURRENT
    }

    private fun newSession() =
        requireNotNull(
            StudioSessionRecords.current(document, capturedTarget.target, UUID.randomUUID().toString(), newDraftId()),
        )

    private fun replaceDraft(draft: DraftRecord) {
        val work = session.work
        val drafts = work.drafts.map { if (it.id == draft.id) draft else it }
        update(work.copy(drafts = StudioList(drafts)))
    }

    private fun stageDraft(edit: (DraftRecord) -> DraftRecord) {
        val (drafts, selected) = session.work
        val draft = drafts.single { it.id == selected }
        val next = edit(draft)
        if (next != draft) replaceDraft(next)
    }

    private fun editTheme(edit: StudioThemeEdit) {
        val work = session.work
        val pending = StudioThemeEditing.edit(document.shared.system, work.shared, edit)
        if (pending != work.shared) update(work.copy(shared = pending))
    }

    private fun editAccentRule(selected: SystemAccentPolicy) {
        val work = session.work
        val pending = StudioAccentPolicy.editPolicy(document.shared.systemAccentPolicy, work.shared, selected)
        if (pending != work.shared) update(work.copy(shared = pending))
    }

    private fun focusAccentRule() {
        theme.focusAccentRule()
    }

    private fun editOverride(edit: StudioOverrideEdit) {
        val work = session.work
        val pending = StudioOverrideEdits.edit(document.shared.mappings, work.shared, edit)
        if (pending != work.shared) update(work.copy(shared = pending))
    }

    private fun canApplyPremiumEdits(): Boolean {
        val sharedEdits = session.work.shared.filterIsInstance<SharedIntent.Field>()
        val hasPremiumProfileEdits =
            session.work.drafts.any { draft ->
                StudioChromeTintEditing.hasEdits(draft) ||
                    StudioRotationEditing.hasEdits(draft) ||
                    StudioElementEditing.hasEdits(draft) ||
                    draft.hasGlowOrVcsEdits() ||
                    StudioSyntaxEditing.hasPremiumEdits(draft)
            }
        val workspaceFields = document.shared.workspace.records
        val hasPremiumSharedEdits =
            sharedEdits.any { edit ->
                val key = edit.before.key
                StudioPluginsEditing.requiresPro(key) || workspaceFields.any { it.key == key }
            }
        if ((hasPremiumProfileEdits || hasPremiumSharedEdits) && !bindings.isAppearanceLicensed()) {
            return false
        }
        return bindings.overrides?.isLicensed?.invoke() != false ||
            sharedEdits.none {
                it.before.key.source == LegacyStore.MAPPINGS || StudioThemeEditing.enablesProjectIcon(it)
            }
    }

    private fun disclosure(section: StudioDisclosure): StudioDisclosureBinding =
        StudioDisclosureBinding(section, section.expanded(document.auxiliary.ui), bindings.rememberExpanded)

    private fun visitSettings(visited: StudioSettingsSection? = null) {
        if (isClosed) return
        if (visited != null) section = visited
        when (section) {
            StudioSettingsSection.FONT -> fonts.open()
            StudioSettingsSection.SYNTAX -> {
                syntax.open()
                render()
            }
            else -> Unit
        }
        val exposedGlowBadges =
            if (section == StudioSettingsSection.GLOW) profileSections.visibleGlowBadges() else emptySet()
        badges.visit(
            section,
            rememberTab = visited != null,
            overridesExpanded = overrides?.isExpanded == true,
            exposedGlowBadges = exposedGlowBadges,
        )
    }

    private fun selectProfile(choice: StudioProfileChoice) {
        val work = session.work
        val selected =
            when (choice) {
                is StudioProfileChoice.Draft -> work.copy(selected = choice.id)
                is StudioProfileChoice.Profile -> {
                    val definition = availableProfiles(document, work).single { it.id == choice.id }
                    StudioDraftPolicy.select(work, definition, newDraftId(), acceptedAppearance)
                }
            }
        update(selected)
    }

    private fun update(work: SessionWork) {
        session = session.copy(generation = session.generation + 1, work = work)
        preview = PreviewMode.DRAFT
        render()
    }

    private fun render(target: StudioSettingsPanel = panel) {
        val work = session.work
        val selected = work.drafts.single { it.id == work.selected }
        val accepted = acceptedAppearance
        val isEditable = canEdit
        resetAccent.isEnabled = isEditable
        val retainedAccent = StudioAccentContinuationPolicy.retainedColor(document, capturedTarget.target, variant)
        val acceptedPolicy = document.shared.systemAccentPolicy
        val draftPolicy = StudioAccentPolicy.draftPolicy(acceptedPolicy, work.shared)
        val accentView =
            StudioAccentView(
                variant,
                selected,
                accepted.appearance,
                draftPolicy,
                isEditable,
                retainedAccent,
                acceptedPolicy,
                blockedElements.keys,
            )
        accent.render(accentView)
        val themeSettings = StudioThemeEditing.project(document.shared.system, work.shared)
        theme.render(themeSettings, draftPolicy, isEditable)
        val isLicensed = bindings.isAppearanceLicensed()
        fonts.render(accentView, sharedSections.system())
        syntax.render(accentView, isLicensed, section == StudioSettingsSection.SYNTAX)
        profileSections.render(accentView, isLicensed, badges.opening)
        sharedSections.render(accentView, isLicensed, badges.opening)
        chromeTinting.render(selected, isEditable, isLicensed)
        rotation.render(themeSettings.quickSwitcherVisible, selected, draftPolicy, isEditable, isLicensed)
        elements.render(selected, bindings.accentElements.isIslandsUi(), isEditable, isLicensed)
        overrides?.render(
            StudioOverrideView(
                StudioMappingsSnapshot(document.shared.mappings, work.shared),
                globalAccent(document.currents.global.appearance, acceptedPolicy, variant),
                globalAccent(selected.appearance, draftPolicy, variant),
                themeSettings.projectIconAccent,
                isEditable,
            ),
            "accent-from-project-icon" in badges.opening,
        )
        val profilePresentation =
            with(accepted) {
                StudioProfilePresentation(document, work, currentDraft, restoredDrafts, source?.id)
            }
        val profiles = profilePresentation.view(preview, isEditable, isBusy)
        val destination =
            selected.source?.let { source ->
                val choice = StudioProfileChoice.Profile(source.id)
                profiles.rows.single { it.choice == choice }
            }
        profileMenu.render(selected.id, destination, work.catalog, isEditable)
        recovery?.render(
            document,
            coordinator.liveSettings.attachedIds(),
            canManageSavedDrafts,
        )
        target.render(
            StudioSettingsView(
                profiles,
                section,
                authority,
                previewAccent(accentView, PreviewMode.CURRENT),
                badges.pending,
                acceptedCleanupPending = hasAcceptedCleanup,
            ),
        )
    }
}

private fun newDraftId() = DraftId(UUID.randomUUID().toString())
