package dev.ayuislands.studio.ui

import com.intellij.ui.components.ActionLink
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.ChromeDecorationsProbe
import dev.ayuislands.accent.ChromeSupport
import dev.ayuislands.licensing.LicenseChecker
import dev.ayuislands.settings.SettingsOpenContext
import dev.ayuislands.settings.runCleanupSteps
import dev.ayuislands.studio.model.AcceptanceBlock
import dev.ayuislands.studio.model.ApplyRequest
import dev.ayuislands.studio.model.AuthorityStatus
import dev.ayuislands.studio.model.CatalogCommand
import dev.ayuislands.studio.model.CatalogStage
import dev.ayuislands.studio.model.DraftId
import dev.ayuislands.studio.model.DraftRecord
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
import dev.ayuislands.studio.session.StudioElementEditing
import dev.ayuislands.studio.session.StudioMappingsSnapshot
import dev.ayuislands.studio.session.StudioOverrideEdits
import dev.ayuislands.studio.session.StudioPluginsEditing
import dev.ayuislands.studio.session.StudioRotationEditing
import dev.ayuislands.studio.session.StudioSessionRecords
import dev.ayuislands.studio.session.StudioSyntaxEditing
import dev.ayuislands.studio.session.StudioThemeEdit
import dev.ayuislands.studio.session.StudioThemeEditing
import dev.ayuislands.studio.session.Submission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.util.UUID
import javax.swing.JPanel
import javax.swing.SwingUtilities

/** Disclosure completions are delivered in submission order on the EDT. */
internal data class StudioSettingsBindings(
    val retireDraft: suspend (String) -> DraftWriteResult,
    val rememberExpanded: (StudioDisclosure, Boolean, (StudioDisclosureSave) -> Unit) -> Unit,
    val overrides: StudioOverrideContext? = null,
    val chromeSupport: () -> ChromeSupport = ChromeDecorationsProbe::probe,
    val isAppearanceLicensed: () -> Boolean = LicenseChecker::isLicensedOrGrace,
    val accentElements: StudioElementContext = StudioElementContext(),
    val fonts: StudioFontContext = StudioFontContext.platform(),
    val syntaxContext: SettingsOpenContext = SettingsOpenContext.EMPTY,
    val profileNamePrompt: StudioProfileNamePrompt = ::askStudioProfileName,
)

/** Binds native Settings sections to one global draft and acceptance coordinator. */
internal class StudioSettingsHost(
    initial: StudioDocument,
    private val variant: AyuVariant,
    private val coordinator: StudioApplyCoordinator,
    private val bindings: StudioSettingsBindings,
    createAccentSection: (replaceDraft: (DraftRecord) -> Unit, revealSystemRule: () -> Unit) -> StudioAccentSection,
    version: String,
    openCommunityLink: (StudioCommunityLink) -> Unit,
) : AutoCloseable {
    private var document = initial
    private var session = newSession()
        set(value) {
            field = value
            registration.update(value)
        }
    private val registration = coordinator.liveSettings.track(session)
    private var currentDraft = session.work.selected
    private var preview = PreviewMode.CURRENT
    private var section = StudioSettingsSection.ACCENT
    private var authority = AuthorityStatus.READY
    private var pendingAcceptance: Submission.Retained? = null
    private var pendingRetirement: String? = null
    private var isBusy = false
    private val canEdit: Boolean
        get() = !isBusy && (authority == AuthorityStatus.READY || hasAcceptedCleanup)
    private val profileMenu =
        StudioProfileMenu(bindings.profileNamePrompt) { command ->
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
    private val profileSections = StudioProfileSections(::replaceDraft, ::stageDraft, ::disclosure)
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
            selectSection = {
                section = it
                when (it) {
                    StudioSettingsSection.FONT -> fonts.open()
                    StudioSettingsSection.SYNTAX -> {
                        syntax.open()
                        render()
                    }
                    else -> Unit
                }
            },
            openCommunityLink = openCommunityLink,
            profileActions = profileMenu,
        ).also { render(it) }

    val isModified: Boolean
        get() = hasDraftChanges || isBusy || authority == AuthorityStatus.RECOVERY

    private val hasDraftChanges: Boolean
        get() = StudioApplyCandidate.hasPending(session.work)

    private val hasAcceptedCleanup: Boolean
        get() = pendingAcceptance?.execution?.settlement is ApplySettlement.AcceptedCleanupPending

    override fun close() {
        runCleanupSteps(fonts::close, syntax::close, { overrides?.close() }, registration::close)
    }

    suspend fun apply(
        operation: UUID,
        targetGeneration: Long,
    ): Submission<ApplyExecution> =
        whileBusy {
            resumePending(operation)?.let { return@whileBusy it }
            if (!canApplyPremiumEdits()) return@whileBusy Submission.Blocked(AcceptanceBlock.ENTITLEMENT_REQUIRED)
            pendingRetirement?.let { abandonedId ->
                val retirement = finishRetirement(abandonedId)
                if (retirement is DraftWriteResult.Failed) return@whileBusy Submission.FlushFailed(retirement.code)
            }
            reconcileCancellation(operation) {
                val request = ApplyRequest(session, targetGeneration)
                val result =
                    submitWithProfileReview(
                        panel,
                        document,
                        request,
                        restage = { work ->
                            update(work)
                            session
                        },
                    ) { reviewed -> submitDraft(reviewed, operation) }
                when (result) {
                    is Submission.Admitted -> result.also { settle(operation, it.result) }
                    is Submission.Retained -> result.also { settle(it.operation, it.execution) }
                    is Submission.StoreUnavailable -> result.also { authority = AuthorityStatus.READ_ONLY }
                    is Submission.Recovery -> result.also { authority = AuthorityStatus.RECOVERY }
                    else -> result
                }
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

    private suspend fun resumePending(operation: UUID): Submission<ApplyExecution>? {
        val retained = pendingAcceptance ?: return null
        val execution = requireNotNull(resumeApply(retained.operation))
        return when {
            execution.settlement !is ApplySettlement.Finished || !hasDraftChanges -> Submission.Admitted(execution)
            operation == retained.operation -> Submission.Blocked(AcceptanceBlock.INVALID_REQUEST)
            else -> null
        }
    }

    private suspend fun resumeApply(operation: UUID): ApplyExecution? =
        reconcileCancellation(operation) { coordinator.retry(operation)?.also { settle(operation, it) } }

    private suspend fun <T> reconcileCancellation(
        operation: UUID,
        action: suspend () -> T,
    ): T =
        try {
            action()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                coordinator.outcome(operation)?.let { settle(operation, it) }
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
        check(SwingUtilities.isEventDispatchThread() && !isBusy) { "The Studio view is busy or not on EDT" }
        isBusy = true
        return try {
            render()
            action()
        } finally {
            isBusy = false
            render()
        }
    }

    private suspend fun settle(
        operation: UUID,
        execution: ApplyExecution,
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
        if (isFinished) coordinator.acknowledge(operation)
    }

    private fun refreshAccepted(accepted: StudioDocument) {
        if (accepted.header == document.header) return
        document = accepted
        accepted.sessions
            .singleOrNull {
                it.id == session.id && it.generation > session.generation
            }?.let {
                session = it
                currentDraft = it.work.selected
            }
        preview = PreviewMode.CURRENT
    }

    private fun newSession() =
        requireNotNull(
            StudioSessionRecords.current(document, StudioTarget.Global, UUID.randomUUID().toString(), newDraftId()),
        )

    private fun replaceDraft(draft: DraftRecord) {
        val work = session.work
        val drafts = work.drafts.map { if (it.id == draft.id) draft else it }
        update(work.copy(drafts = StudioList(drafts)))
    }

    private fun stageDraft(edit: (DraftRecord) -> DraftRecord) {
        val work = session.work
        val selected = work.drafts.single { it.id == work.selected }
        val next = edit(selected)
        if (next != selected) replaceDraft(next)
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

    private fun selectProfile(choice: StudioProfileChoice) {
        val work = session.work
        val selected =
            when (choice) {
                is StudioProfileChoice.Draft -> work.copy(selected = choice.id)
                is StudioProfileChoice.Profile -> {
                    val definition = availableProfiles(document, work).single { it.id == choice.id }
                    StudioDraftPolicy.select(work, definition, newDraftId(), document.currents.global)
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
        val accepted = document.currents.global
        val isEditable = canEdit
        resetAccent.isEnabled = isEditable
        val retainedAccent = StudioAccentContinuationPolicy.retainedColor(document, StudioTarget.Global, variant)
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
        profileSections.render(accentView, isLicensed)
        sharedSections.render(accentView, isLicensed)
        chromeTinting.render(selected, isEditable, isLicensed)
        rotation.render(themeSettings.quickSwitcherVisible, selected, draftPolicy, isEditable, isLicensed)
        elements.render(selected, bindings.accentElements.isIslandsUi(), isEditable, isLicensed)
        overrides?.render(
            StudioOverrideView(
                StudioMappingsSnapshot(document.shared.mappings, work.shared),
                globalAccent(accepted.appearance, acceptedPolicy, variant),
                globalAccent(selected.appearance, draftPolicy, variant),
                themeSettings.projectIconAccent,
                isEditable,
            ),
        )
        val profiles = StudioProfilePresentation(document, work, currentDraft).view(preview, isEditable, isBusy)
        val destination =
            selected.source?.let { source ->
                val choice = StudioProfileChoice.Profile(source.id)
                profiles.rows.single { it.choice == choice }
            }
        profileMenu.render(selected.id, destination, work.catalog, isEditable)
        target.render(
            StudioSettingsView(
                profiles,
                section,
                authority,
                previewAccent(accentView, PreviewMode.CURRENT),
                StudioList(emptyList()),
                acceptedCleanupPending = hasAcceptedCleanup,
            ),
        )
    }

    private fun newDraftId() = DraftId(UUID.randomUUID().toString())
}
