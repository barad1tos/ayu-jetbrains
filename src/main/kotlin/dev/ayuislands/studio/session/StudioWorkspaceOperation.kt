package dev.ayuislands.studio.session

import com.intellij.ide.util.PropertiesComponent
import dev.ayuislands.accent.AccentCheckpoint
import dev.ayuislands.accent.combineUiFailures
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.commitpanel.CommitPanelAutoFitManager
import dev.ayuislands.commitpanel.CommitPathPresentation
import dev.ayuislands.commitpanel.CommitPathRendererOwner
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.editor.EditorScrollbarSnapshot
import dev.ayuislands.editor.EditorScrollbarWrite
import dev.ayuislands.editor.ScrollbarSize
import dev.ayuislands.gitpanel.GitPanelAutoFitManager
import dev.ayuislands.gitpanel.GitSplitterWidth
import dev.ayuislands.licensing.LicenseEntitlement
import dev.ayuislands.projectview.ProjectRootRendererOwner
import dev.ayuislands.projectview.ProjectScrollbarOwner
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.projectview.RootPathLease
import dev.ayuislands.projectview.RootPathMetadata
import dev.ayuislands.projectview.RootPathRecoveryPlan
import dev.ayuislands.settings.WorkspacePathField
import dev.ayuislands.settings.WorkspaceSettings
import dev.ayuislands.settings.WorkspaceSurface
import dev.ayuislands.settings.WorkspaceToggle
import dev.ayuislands.studio.fields.confirmedEntitlement
import dev.ayuislands.studio.model.AcceptanceTrigger
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.toolwindow.DockedWidthOwner
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

private val editorScrollbarFields = listOf(WorkspaceNativeField.EDITOR_SIZE, WorkspaceNativeField.EDITOR_BASELINE)
private val projectScrollbarFields =
    listOf(WorkspaceNativeField.PROJECT_SCROLLBAR_POLICY, WorkspaceNativeField.PROJECT_SCROLLBAR_BASELINE)
private val supportedToggleFields =
    setOf(
        WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR,
        WorkspaceToggle.EDITOR_HORIZONTAL_SCROLLBAR,
        WorkspaceToggle.PROJECT_HORIZONTAL_SCROLLBAR,
        WorkspaceToggle.PROJECT_ROOT_PATH,
    ).map(WorkspaceToggle::field).toSet()

/** Journals selected native effects under one Workspace owner. */
internal class StudioWorkspaceOperation private constructor(
    private val checkpoints: List<WorkspaceCheckpoint>,
    private val tokens: StudioNativeTokens,
    private val nativeContext: CoroutineContext,
    captured: List<PortableReceipt>,
) : StudioOwnerOperation {
    override var receipts: StudioList<PortableReceipt> = StudioList(captured)
        private set

    internal data class Targets(
        val editors: List<EditorScrollbarManager>,
        val projects: List<ProjectViewScrollbarManager>,
        val commits: List<CommitPanelAutoFitManager> = emptyList(),
        val git: List<GitPanelAutoFitManager> = emptyList(),
    )

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        withContext(nativeContext) {
            try {
                for (checkpoint in checkpoints) {
                    val applied = checkpoint.apply { write -> writes.execute(nativeContext, write) }
                    if (!applied) return@withContext false
                }
                true
            } finally {
                observeReceipts()
            }
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeContext) {
            try {
                var failure: Throwable? = null
                for (checkpoint in checkpoints.asReversed()) {
                    val problem =
                        runCatchingPreservingCancellation {
                            check(!checkpoint.native.hasPending || !isBlocked(checkpoint, blocked)) {
                                "Workspace restoration is blocked by a newer write"
                            }
                            checkpoint.native.restore()
                        }.exceptionOrNull()
                    if (problem != null) failure = combineUiFailures(failure, problem)
                }
                failure?.let { throw it }
                RestoreContinuation.COMPLETE
            } finally {
                observeReceipts()
            }
        }

    override suspend fun accept() =
        withContext(nativeContext) {
            checkpoints.forEach(WorkspaceCheckpoint::commit)
            checkpoints.forEach { it.native.releaseResources() }
        }

    suspend fun settledRuntime(runtime: StudioRuntimeState): StudioRuntimeState =
        withContext(nativeContext) {
            val rootPath = checkpoints.filterIsInstance<RootPathCheckpoint>().singleOrNull()
            rootPath?.native?.confirmedMetadata()?.let(runtime::withRootPathMetadata) ?: runtime
        }

    private fun isBlocked(
        checkpoint: WorkspaceCheckpoint,
        newer: List<PortableReceipt>,
    ): Boolean =
        checkpoint.statuses(tokens).any { receipt ->
            with(receipt) {
                second == RestoreStatus.OWNED &&
                    checkpoint.fields.any { StudioWorkspaceReceipts.isBlocked(first, it.name, newer) }
            }
        }

    private fun observeReceipts() {
        val states = checkpoints.flatMap { it.statuses(tokens) }.toMap()
        receipts = StudioList(receipts.map { it.copy(status = states.getValue(it.identity.resource)) })
    }

    private sealed interface WorkspaceCheckpoint {
        val native: AccentCheckpoint
        val fields: List<WorkspaceNativeField>

        suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean

        fun commit() = native.commit()

        fun evidence(context: ReceiptContext): List<PortableReceipt>

        fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>>
    }

    private class EditorCheckpoint(
        override val native: EditorScrollbarManager.Checkpoint,
        private val manager: EditorScrollbarManager,
        private val selection: StudioWorkspaceSelection,
        private val confirmedLicense: Boolean?,
    ) : WorkspaceCheckpoint {
        override val fields get() = editorScrollbarFields

        override fun commit() {
            native.commit()
            manager.acceptSelectedVisibility(selection, selection.requested, confirmedLicense)
        }

        override suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean =
            when (native.applyQualified { write(it) }) {
                EditorScrollbarManager.ApplyResult.APPLIED -> true
                EditorScrollbarManager.ApplyResult.REFUSED -> false
                EditorScrollbarManager.ApplyResult.STALE -> error("Prepared editor scrollbars changed before Apply")
            }

        override fun evidence(context: ReceiptContext): List<PortableReceipt> =
            native.records.flatMap { entry ->
                val resource = context.tokens.token(entry.bar)
                fields.map { field ->
                    context.receipt(
                        resource,
                        field,
                        value(field, entry.before, context.tokens),
                        value(field, entry.planned, context.tokens),
                    )
                }
            }

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> =
            native.records.map { tokens.token(it.bar) to status(it.state) }

        private companion object {
            fun value(
                field: WorkspaceNativeField,
                snapshot: EditorScrollbarSnapshot,
                tokens: StudioNativeTokens,
            ): RawValue =
                when (field) {
                    WorkspaceNativeField.EDITOR_SIZE -> size(snapshot.preferredSize)
                    WorkspaceNativeField.EDITOR_BASELINE ->
                        StudioNativeEvidence.record(
                            "reference" to StudioNativeEvidence.reference(snapshot.baseline?.let(tokens::token)),
                            "dimensions" to size(snapshot.baselineSize),
                        )
                    else -> error("Not an editor scrollbar field: $field")
                }

            fun size(size: ScrollbarSize?): RawValue =
                size?.let {
                    StudioNativeEvidence.record(
                        "width" to RawValue.Integer(it.width),
                        "height" to RawValue.Integer(it.height),
                    )
                } ?: RawValue.Null

            fun status(state: EditorScrollbarWrite): RestoreStatus =
                when (state) {
                    EditorScrollbarWrite.PREPARED -> RestoreStatus.PENDING
                    EditorScrollbarWrite.OWNED -> RestoreStatus.OWNED
                    EditorScrollbarWrite.RELINQUISHED -> RestoreStatus.FOREIGN
                    EditorScrollbarWrite.RESTORED -> RestoreStatus.RESTORED
                }
        }
    }

    private class ProjectCheckpoint(
        override val native: ProjectScrollbarOwner.Checkpoint,
    ) : WorkspaceCheckpoint {
        override val fields get() = projectScrollbarFields

        override suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean =
            write { check(native.apply()) { "Prepared Project View scrollbar changed before Apply" } }

        override fun commit() = native.commitStudio()

        override fun evidence(context: ReceiptContext): List<PortableReceipt> {
            val resource = context.tokens.token(native.pane)
            return listOf(
                context.receipt(
                    resource,
                    WorkspaceNativeField.PROJECT_SCROLLBAR_POLICY,
                    RawValue.Integer(native.before.policy),
                    RawValue.Integer(native.planned.policy),
                ),
                context.receipt(
                    resource,
                    WorkspaceNativeField.PROJECT_SCROLLBAR_BASELINE,
                    baseline(native.before),
                    baseline(native.planned),
                ),
            )
        }

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> =
            listOf(tokens.token(native.pane) to status(native.phase))

        private companion object {
            fun baseline(policy: ProjectScrollbarOwner.Policy): RawValue =
                policy.baseline?.let(RawValue::Integer) ?: RawValue.Null

            fun status(phase: ProjectScrollbarOwner.Phase): RestoreStatus =
                when (phase) {
                    ProjectScrollbarOwner.Phase.PREPARED -> RestoreStatus.PENDING
                    ProjectScrollbarOwner.Phase.OWNED, ProjectScrollbarOwner.Phase.ACCEPTED -> RestoreStatus.OWNED
                    ProjectScrollbarOwner.Phase.FOREIGN -> RestoreStatus.FOREIGN
                    ProjectScrollbarOwner.Phase.RESTORED -> RestoreStatus.RESTORED
                }
        }
    }

    private class RootPathCheckpoint(
        override val native: RootPathLease.Checkpoint,
    ) : WorkspaceCheckpoint {
        override val fields get() = FIELDS

        override suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean =
            write { check(native.apply()) { "Prepared root path Registry changed before Apply" } }

        override fun evidence(context: ReceiptContext): List<PortableReceipt> = listOf(context.rootPath(native))

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> =
            listOf(ProjectViewScrollbarManager.SHOW_URL_KEY to status(native.phase))

        private companion object {
            val FIELDS = listOf(WorkspaceNativeField.ROOT_PATH)

            fun status(phase: RootPathLease.Phase): RestoreStatus =
                when (phase) {
                    RootPathLease.Phase.PREPARED -> RestoreStatus.PENDING
                    RootPathLease.Phase.OWNED, RootPathLease.Phase.ACCEPTED -> RestoreStatus.OWNED
                    RootPathLease.Phase.FOREIGN -> RestoreStatus.FOREIGN
                    RootPathLease.Phase.RESTORED -> RestoreStatus.RESTORED
                }
        }
    }

    private class RootRendererCheckpoint(
        override val native: ProjectRootRendererOwner.Checkpoint,
    ) : WorkspaceCheckpoint {
        override val fields get() = FIELDS

        override suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean =
            write { check(native.apply()) { "Prepared Project View root renderer changed before Apply" } }

        override fun evidence(context: ReceiptContext): List<PortableReceipt> =
            listOf(
                context.receipt(
                    context.tokens.token(native.tree),
                    WorkspaceNativeField.PROJECT_RENDERER,
                    StudioNativeEvidence.reference(context.tokens.token(native.before)),
                    StudioNativeEvidence.reference(context.tokens.token(native.planned)),
                ),
            )

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> =
            listOf(tokens.token(native.tree) to status(native.phase))

        private companion object {
            val FIELDS = listOf(WorkspaceNativeField.PROJECT_RENDERER)

            fun status(phase: ProjectRootRendererOwner.Phase): RestoreStatus =
                when (phase) {
                    ProjectRootRendererOwner.Phase.PREPARED -> RestoreStatus.PENDING
                    ProjectRootRendererOwner.Phase.OWNED, ProjectRootRendererOwner.Phase.ACCEPTED -> RestoreStatus.OWNED
                    ProjectRootRendererOwner.Phase.FOREIGN -> RestoreStatus.FOREIGN
                    ProjectRootRendererOwner.Phase.RESTORED -> RestoreStatus.RESTORED
                }
        }
    }

    private class CommitRendererCheckpoint(
        override val native: CommitPathRendererOwner.Checkpoint,
    ) : WorkspaceCheckpoint {
        override val fields = listOf(WorkspaceNativeField.COMMIT_RENDERER)

        override suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean =
            write { check(native.apply()) { "Prepared Commit renderer changed before Apply" } }

        override fun evidence(context: ReceiptContext): List<PortableReceipt> =
            listOf(
                context.receipt(
                    context.tokens.token(native.tree),
                    WorkspaceNativeField.COMMIT_RENDERER,
                    StudioNativeEvidence.reference(context.tokens.token(native.before)),
                    StudioNativeEvidence.reference(context.tokens.token(native.planned)),
                ),
            )

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> {
            val status =
                when (native.phase) {
                    CommitPathRendererOwner.Phase.PREPARED -> RestoreStatus.PENDING
                    CommitPathRendererOwner.Phase.OWNED, CommitPathRendererOwner.Phase.ACCEPTED -> RestoreStatus.OWNED
                    CommitPathRendererOwner.Phase.FOREIGN -> RestoreStatus.FOREIGN
                    CommitPathRendererOwner.Phase.RESTORED -> RestoreStatus.RESTORED
                }
            return listOf(tokens.token(native.tree) to status)
        }
    }

    private class DockedWidthCheckpoint(
        override val native: DockedWidthOwner.Checkpoint,
    ) : WorkspaceCheckpoint {
        private val field =
            if (native.first) WorkspaceNativeField.WIDTH_FIRST_SIZE else WorkspaceNativeField.WIDTH_LAST_SIZE

        override val fields = listOf(field)

        override suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean =
            write { check(native.apply()) { "Prepared docked width changed before Apply" } }

        override fun evidence(context: ReceiptContext): List<PortableReceipt> =
            listOf(
                context.receipt(
                    context.tokens.token(native.component),
                    field,
                    RawValue.Integer(native.before),
                    RawValue.Integer(native.planned),
                ),
            )

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> {
            val status =
                when (native.phase) {
                    DockedWidthOwner.Phase.PREPARED -> RestoreStatus.PENDING
                    DockedWidthOwner.Phase.OWNED, DockedWidthOwner.Phase.ACCEPTED -> RestoreStatus.OWNED
                    DockedWidthOwner.Phase.FOREIGN -> RestoreStatus.FOREIGN
                    DockedWidthOwner.Phase.RESTORED -> RestoreStatus.RESTORED
                }
            return listOf(tokens.token(native.component) to status)
        }
    }

    private class GitWidthCheckpoint(
        override val native: GitSplitterWidth.Checkpoint<*>,
    ) : WorkspaceCheckpoint {
        private val field =
            when (native) {
                is GitSplitterWidth.Geometry -> WorkspaceNativeField.GIT_PROPORTION
                is GitSplitterWidth.Property -> WorkspaceNativeField.GIT_PROPERTY
            }
        override val fields = listOf(field)

        override suspend fun apply(write: suspend (() -> Unit) -> Boolean): Boolean =
            write { check(native.apply()) { "Prepared Git splitter changed before Apply" } }

        override fun evidence(context: ReceiptContext): List<PortableReceipt> {
            val resource = resource(context.tokens)
            val receipt =
                when (native) {
                    is GitSplitterWidth.Geometry ->
                        context.receipt(
                            resource,
                            field,
                            RawValue.FloatBits(native.before.toBits()),
                            RawValue.FloatBits(native.planned.toBits()),
                        )

                    is GitSplitterWidth.Property ->
                        context.receipt(resource, field, rawProperty(native.before), rawProperty(native.planned))
                }
            return listOf(receipt)
        }

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> {
            val status =
                when (native.phase) {
                    GitSplitterWidth.Phase.PREPARED -> RestoreStatus.PENDING
                    GitSplitterWidth.Phase.OWNED, GitSplitterWidth.Phase.ACCEPTED -> RestoreStatus.OWNED
                    GitSplitterWidth.Phase.FOREIGN -> RestoreStatus.FOREIGN
                    GitSplitterWidth.Phase.RESTORED -> RestoreStatus.RESTORED
                }
            return listOf(resource(tokens) to status)
        }

        private fun resource(tokens: StudioNativeTokens): String =
            when (native) {
                is GitSplitterWidth.Geometry -> tokens.token(native.splitter)
                is GitSplitterWidth.Property -> native.key.propertyName
            }

        private fun rawProperty(value: String?): RawValue = value?.let(RawValue::Text) ?: RawValue.Null
    }

    internal class ReceiptContext(
        transactionId: String,
        private val process: StudioProcess,
        val rootPathMetadata: RootPathMetadata,
    ) {
        private val owner = StudioWorkspaceReceipts.ownerToken(transactionId)
        val tokens = StudioNativeTokens(owner)

        fun receipt(
            resource: String,
            field: WorkspaceNativeField,
            before: RawValue,
            planned: RawValue,
        ): PortableReceipt =
            StudioWorkspaceReceipts.create(NativeFieldIdentity(resource, field.name, owner), process, before, planned)

        fun rootPath(checkpoint: RootPathLease.Checkpoint): PortableReceipt =
            StudioRootPathReceipt.encode(
                owner,
                StudioRootPathState(
                    process,
                    checkpoint.beforeNative,
                    checkpoint.beforeMetadata,
                    checkpoint.plannedWrite,
                    checkpoint.plannedMetadata,
                ),
            )
    }

    companion object {
        suspend fun capture(
            targets: Targets,
            selection: StudioWorkspaceSelection,
            context: ReceiptContext,
            nativeContext: CoroutineContext,
            confirmedLicense: Boolean?,
        ): StudioWorkspaceOperation? {
            val vertical = selected(selection, WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR)
            val horizontal = selected(selection, WorkspaceToggle.EDITOR_HORIZONTAL_SCROLLBAR)
            val projectHorizontal = selected(selection, WorkspaceToggle.PROJECT_HORIZONTAL_SCROLLBAR)
            val hideRoot = selected(selection, WorkspaceToggle.PROJECT_ROOT_PATH)
            return withContext(nativeContext) {
                val editors =
                    if (!selection.updatesEditorVisibility) {
                        emptyList()
                    } else {
                        targets.editors.mapNotNull { manager ->
                            val checkpoint = manager.capture(vertical, horizontal)
                            checkpoint.takeIf { it.records.isNotEmpty() }?.let {
                                EditorCheckpoint(it, manager, selection, confirmedLicense)
                            }
                        }
                    }
                val projects =
                    projectHorizontal
                        ?.let { hide ->
                            targets.projects
                                .mapNotNull { it.prepareScrollbar(hide) }
                                .map(::ProjectCheckpoint)
                        }.orEmpty()
                val roots =
                    hideRoot
                        ?.let {
                            captureRootDisplay(
                                targets.projects,
                                it,
                                confirmedLicense,
                                context.rootPathMetadata,
                            )
                        }.orEmpty()
                val renderers =
                    if (selection.isCommitRendererSelected) captureCommitRenderers(targets, selection) else emptyMap()
                val checkpoints =
                    buildList {
                        addAll(editors)
                        addAll(projects)
                        addAll(roots)
                        addAll(renderers.values.map(::CommitRendererCheckpoint))
                        addAll(captureWidths(targets, selection, renderers, confirmedLicense))
                    }
                if (checkpoints.isEmpty()) return@withContext null
                val captured = checkpoints.flatMap { it.evidence(context) }
                StudioWorkspaceOperation(checkpoints, context.tokens, nativeContext, captured)
            }
        }

        private fun captureCommitRenderers(
            targets: Targets,
            selection: StudioWorkspaceSelection,
        ): Map<CommitPanelAutoFitManager, CommitPathRendererOwner.Checkpoint> {
            val paths = selection.settings.paths
            val presentation =
                CommitPathPresentation.from(selection.settings.commit.mode, paths.mode, paths.minimum, paths.maximum)
            return targets.commits
                .mapNotNull { manager -> manager.preparePathRenderer(presentation)?.let { manager to it } }
                .toMap()
        }

        private fun captureWidths(
            targets: Targets,
            selection: StudioWorkspaceSelection,
            renderers: Map<CommitPanelAutoFitManager, CommitPathRendererOwner.Checkpoint>,
            confirmedLicense: Boolean?,
        ): List<WorkspaceCheckpoint> =
            buildList {
                if (WorkspaceSurface.PROJECT in selection.widths) {
                    targets.projects.mapNotNullTo(this) { manager ->
                        manager
                            .prepareDockedWidth(selection.settings.project, confirmedLicense)
                            ?.let(::DockedWidthCheckpoint)
                    }
                }
                if (WorkspaceSurface.COMMIT in selection.widths) {
                    targets.commits.mapNotNullTo(this) { manager ->
                        manager
                            .prepareDockedWidth(selection.settings.commit, renderers[manager], confirmedLicense)
                            ?.let(::DockedWidthCheckpoint)
                    }
                }
                if (WorkspaceSurface.GIT in selection.widths) {
                    val geometry =
                        targets.git
                            .flatMap { it.prepareWidths(selection.settings.git, confirmedLicense) }
                            .distinctBy { it.splitter }
                    geometry.mapTo(this, ::GitWidthCheckpoint)
                    if (geometry.any { it.key != null }) {
                        GitSplitterWidth
                            .properties(geometry, PropertiesComponent.getInstance())
                            .mapTo(this, ::GitWidthCheckpoint)
                    }
                }
            }

        private fun captureRootDisplay(
            managers: List<ProjectViewScrollbarManager>,
            hidePath: Boolean,
            confirmedLicense: Boolean?,
            acceptedMetadata: RootPathMetadata,
        ): List<WorkspaceCheckpoint> =
            buildList {
                ProjectViewScrollbarManager.prepareRootPath(managers, hidePath, acceptedMetadata)?.let {
                    add(RootPathCheckpoint(it))
                }
                managers.mapNotNullTo(this) { manager ->
                    manager.prepareRootRenderer(hidePath, confirmedLicense)?.let(::RootRendererCheckpoint)
                }
            }

        private fun selected(
            selection: StudioWorkspaceSelection,
            toggle: WorkspaceToggle,
        ): Boolean? = selection.settings.isHidden(toggle).takeIf { toggle in selection.toggles }
    }
}

/** Places native checkpoints behind Workspace Apply and qualifies recovery from their receipts. */
internal fun StudioApplyLeases.withWorkspaceEffects(
    nativeContext: CoroutineContext,
    observeTargets: (StudioWorkspaceSelection) -> StudioWorkspaceOperation.Targets,
    observeEntitlement: () -> LicenseEntitlement,
    observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() },
    restoreRootPath: (RootPathRecoveryPlan) -> Boolean = ProjectViewScrollbarManager::restoreRootPath,
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.WORKSPACE,
        acquireOwner = { plan, acquireDelegate ->
            val confirmed =
                if (plan.trigger == AcceptanceTrigger.ENTITLEMENT_CHANGE) {
                    plan.document.runtime.confirmedEntitlement()
                } else {
                    null
                }
            val entitlement = confirmed ?: withContext(nativeContext) { observeEntitlement() }
            val licensed = entitlement == LicenseEntitlement.LICENSED
            val confirmedLicense = confirmed?.let { it == LicenseEntitlement.LICENSED }
            val selection =
                StudioWorkspaceProjection.resolve(
                    plan.document.shared.workspace,
                    plan.route.workspace,
                    licensed,
                )
            check(selection.addresses.all { isSupportedField(it.field.name) }) {
                "Workspace Apply requires another native effect"
            }
            val process = observeProcess().getOrThrow()
            val delegate = acquireDelegate()
            object : StudioApplyLease by delegate {
                private var captured: StudioWorkspaceOperation? = null

                override suspend fun qualifies(): Boolean =
                    entitlement != LicenseEntitlement.UNKNOWN &&
                        delegate.qualifies() &&
                        (confirmed != null || withContext(nativeContext) { observeEntitlement() == entitlement })

                override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
                    if (owner != EffectOwner.WORKSPACE) return delegate.capture(owner)
                    val targets = withContext(nativeContext) { observeTargets(selection) }
                    val context =
                        StudioWorkspaceOperation.ReceiptContext(
                            plan.document.header.transactionId,
                            process,
                            plan.document.runtime.rootPathMetadata(),
                        )
                    return StudioWorkspaceOperation
                        .capture(
                            targets,
                            selection,
                            context,
                            nativeContext,
                            confirmedLicense,
                        ).also { captured = it }
                }

                override suspend fun settledRuntime(candidate: StudioDocument): StudioRuntimeState {
                    val runtime = delegate.settledRuntime(candidate)
                    return captured?.settledRuntime(runtime) ?: runtime
                }

                override suspend fun release(accepted: StudioDocument?) {
                    delegate.release(accepted)
                    val visibilitySelected =
                        WorkspaceToggle.PROJECT_ROOT_PATH in selection.toggles ||
                            WorkspaceToggle.PROJECT_HORIZONTAL_SCROLLBAR in selection.toggles
                    if (accepted == null) return
                    if (selection.widths.isEmpty() && !visibilitySelected && !selection.updatesEditorVisibility) return
                    val settings =
                        if (confirmed != null) {
                            selection.settings
                        } else {
                            StudioWorkspaceEditing.settings(accepted.shared.workspace)
                        }
                    withContext(nativeContext) {
                        val targets = observeTargets(selection)
                        targets.acceptWidths(selection.widths, settings, confirmedLicense)
                        if (visibilitySelected) {
                            targets.projects.forEach { it.acceptVisibility(settings, confirmedLicense) }
                        }
                        if (selection.updatesEditorVisibility) {
                            targets.editors.forEach {
                                it.acceptSelectedVisibility(selection, settings, confirmedLicense)
                            }
                        }
                    }
                }
            }
        },
        reattach = { journal, receipts ->
            val baseline = journal.rootPathBaseline(receipts)
            StudioWorkspaceRecovery.reattach(
                journal.token,
                receipts,
                observeProcess().getOrNull(),
                nativeContext,
            ) { recovery ->
                val candidate = journal.candidate.runtime.rootPathMetadata()
                recovery.beforeMetadata == baseline &&
                    (candidate == baseline || candidate == recovery.plannedMetadata) &&
                    restoreRootPath(recovery)
            }
        },
    )

private fun EditorScrollbarManager.acceptSelectedVisibility(
    selection: StudioWorkspaceSelection,
    settings: WorkspaceSettings,
    confirmedLicense: Boolean?,
) = acceptVisibility(
    settings.hideEditorVertical.takeIf { WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR in selection.toggles },
    settings.hideEditorHorizontal.takeIf { WorkspaceToggle.EDITOR_HORIZONTAL_SCROLLBAR in selection.toggles },
    confirmedLicense,
)

private fun StudioWorkspaceOperation.Targets.acceptWidths(
    surfaces: Set<WorkspaceSurface>,
    settings: WorkspaceSettings,
    confirmedLicense: Boolean?,
) {
    for (surface in surfaces) {
        val width = settings.width(surface)
        when (surface) {
            WorkspaceSurface.PROJECT -> projects.forEach { it.acceptWidth(width, confirmedLicense) }
            WorkspaceSurface.COMMIT -> commits.forEach { it.acceptWidth(width, confirmedLicense) }
            WorkspaceSurface.GIT -> git.forEach { it.acceptWidth(width, confirmedLicense) }
        }
    }
}

private fun isSupportedField(name: String): Boolean =
    name in supportedToggleFields ||
        WorkspacePathField.entries.any { it.field == name } ||
        WorkspaceSurface.entries.any { it.includesWidthField(name) }
