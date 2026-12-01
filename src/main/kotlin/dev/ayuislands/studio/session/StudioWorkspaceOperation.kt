package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentCheckpoint
import dev.ayuislands.accent.combineUiFailures
import dev.ayuislands.accent.runCatchingPreservingCancellation
import dev.ayuislands.editor.EditorScrollbarManager
import dev.ayuislands.editor.EditorScrollbarSnapshot
import dev.ayuislands.editor.EditorScrollbarWrite
import dev.ayuislands.editor.ScrollbarSize
import dev.ayuislands.projectview.ProjectRootRendererOwner
import dev.ayuislands.projectview.ProjectScrollbarOwner
import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.projectview.RootPathLease
import dev.ayuislands.projectview.RootPathMetadata
import dev.ayuislands.projectview.RootPathReading
import dev.ayuislands.projectview.RootPathWrite
import dev.ayuislands.settings.WorkspaceToggle
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PreparedToken
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private val editorScrollbarFields = listOf(WorkspaceNativeField.EDITOR_SIZE, WorkspaceNativeField.EDITOR_BASELINE)
private val projectScrollbarFields =
    listOf(WorkspaceNativeField.PROJECT_SCROLLBAR_POLICY, WorkspaceNativeField.PROJECT_SCROLLBAR_BASELINE)
private val ephemeralFields =
    buildSet {
        editorScrollbarFields.mapTo(this) { it.name }
        projectScrollbarFields.mapTo(this) { it.name }
        add(WorkspaceNativeField.PROJECT_RENDERER.name)
    }
private val supportedToggles =
    setOf(
        WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR,
        WorkspaceToggle.EDITOR_HORIZONTAL_SCROLLBAR,
        WorkspaceToggle.PROJECT_HORIZONTAL_SCROLLBAR,
        WorkspaceToggle.PROJECT_ROOT_PATH,
    )

/** Journals selected native effects under one Workspace owner. */
internal class StudioWorkspaceOperation private constructor(
    private val checkpoints: List<WorkspaceCheckpoint>,
    private val tokens: StudioNativeTokens,
    private val nativeDispatcher: CoroutineDispatcher,
    captured: List<PortableReceipt>,
) : StudioOwnerOperation {
    override var receipts: StudioList<PortableReceipt> = StudioList(captured)
        private set

    internal data class Targets(
        val editors: List<EditorScrollbarManager>,
        val projects: List<ProjectViewScrollbarManager>,
    )

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        withContext(nativeDispatcher) {
            try {
                for (checkpoint in checkpoints) {
                    val applied = checkpoint.apply { write -> writes.execute(nativeDispatcher, write) }
                    if (!applied) return@withContext false
                }
                true
            } finally {
                observeReceipts()
            }
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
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
        withContext(nativeDispatcher) {
            checkpoints.forEach(WorkspaceCheckpoint::commit)
            checkpoints.forEach { it.native.releaseResources() }
        }

    private fun isBlocked(
        checkpoint: WorkspaceCheckpoint,
        newer: List<PortableReceipt>,
    ): Boolean =
        checkpoint.statuses(tokens).any { (resource, status) ->
            status == RestoreStatus.OWNED &&
                checkpoint.fields.any { StudioWorkspaceReceipts.isBlocked(resource, it.name, newer) }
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
    ) : WorkspaceCheckpoint {
        override val fields get() = editorScrollbarFields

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

        override fun evidence(context: ReceiptContext): List<PortableReceipt> =
            listOf(
                context.receipt(
                    ProjectViewScrollbarManager.SHOW_URL_KEY,
                    WorkspaceNativeField.ROOT_PATH,
                    value(observation(native.beforeNative), native.beforeMetadata),
                    value(planned(), native.plannedMetadata),
                ),
            )

        override fun statuses(tokens: StudioNativeTokens): List<Pair<String, RestoreStatus>> =
            listOf(ProjectViewScrollbarManager.SHOW_URL_KEY to status(native.phase))

        private fun planned(): RawValue =
            when (val write = native.plannedWrite) {
                null -> observation(native.beforeNative)
                is RootPathWrite.SetVisibility ->
                    StudioNativeEvidence.record("setVisibility" to RawValue.BooleanValue(write.shown))
                is RootPathWrite.RestoreRaw -> StudioNativeEvidence.record("setRaw" to RawValue.Text(write.raw))
                RootPathWrite.Reset -> StudioNativeEvidence.record("reset" to RawValue.BooleanValue(true))
            }

        private companion object {
            val FIELDS = listOf(WorkspaceNativeField.ROOT_PATH)

            fun observation(reading: RootPathReading): RawValue =
                StudioNativeEvidence.record(
                    "raw" to RawValue.Text(reading.raw),
                    "shown" to RawValue.BooleanValue(reading.baseline.shown),
                    "changed" to RawValue.BooleanValue(reading.baseline.changed),
                )

            fun value(
                registry: RawValue,
                metadata: RootPathMetadata,
            ): RawValue =
                StudioNativeEvidence.record(
                    "registry" to registry,
                    "leaseActive" to RawValue.BooleanValue(metadata.active),
                    "leaseShown" to RawValue.BooleanValue(metadata.shown),
                    "leaseChanged" to RawValue.BooleanValue(metadata.changed),
                )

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

    private class ReceiptContext(
        private val owner: String,
        private val process: StudioProcess,
    ) {
        val tokens = StudioNativeTokens(owner)

        fun receipt(
            resource: String,
            field: WorkspaceNativeField,
            before: RawValue,
            planned: RawValue,
        ): PortableReceipt =
            StudioWorkspaceReceipts.create(NativeFieldIdentity(resource, field.name, owner), process, before, planned)
    }

    companion object {
        suspend fun capture(
            targets: Targets,
            selection: StudioWorkspaceSelection,
            process: StudioProcess,
            transactionId: String,
            nativeDispatcher: CoroutineDispatcher,
        ): StudioOwnerOperation? {
            val vertical = selected(selection, WorkspaceToggle.EDITOR_VERTICAL_SCROLLBAR)
            val horizontal = selected(selection, WorkspaceToggle.EDITOR_HORIZONTAL_SCROLLBAR)
            val projectHorizontal = selected(selection, WorkspaceToggle.PROJECT_HORIZONTAL_SCROLLBAR)
            val hideRoot = selected(selection, WorkspaceToggle.PROJECT_ROOT_PATH)
            val hasEditorSelection = vertical != null || horizontal != null
            if (!hasEditorSelection && projectHorizontal == null && hideRoot == null) return null
            return withContext(nativeDispatcher) {
                val editors =
                    if (!hasEditorSelection) {
                        emptyList()
                    } else {
                        targets.editors
                            .map { it.capture(vertical, horizontal) }
                            .filter { it.records.isNotEmpty() }
                            .map(::EditorCheckpoint)
                    }
                val projects =
                    projectHorizontal
                        ?.let { hide ->
                            targets.projects
                                .mapNotNull { it.prepareScrollbar(hide) }
                                .map(::ProjectCheckpoint)
                        }.orEmpty()
                val roots = hideRoot?.let { captureRootDisplay(targets.projects, it) }.orEmpty()
                val checkpoints =
                    buildList {
                        addAll(editors)
                        addAll(projects)
                        addAll(roots)
                    }
                if (checkpoints.isEmpty()) return@withContext null
                val context = ReceiptContext(workspaceOwner(transactionId), process)
                val captured = checkpoints.flatMap { it.evidence(context) }
                StudioWorkspaceOperation(checkpoints, context.tokens, nativeDispatcher, captured)
            }
        }

        fun reattach(
            token: PreparedToken,
            receipts: StudioList<PortableReceipt>,
            currentProcess: StudioProcess?,
        ): StudioOwnerOperation? {
            if (receipts.isEmpty() || receipts.any { it.identity.field !in ephemeralFields }) return null
            val owner = workspaceOwner(token.transactionId)
            require(receipts.all { StudioWorkspaceReceipts.matchesIndexedIdentity(it, owner) }) {
                "Workspace receipt identity does not match the transaction"
            }
            val origin = StudioNativeEvidence.readProcess(receipts.first().before)
            require(
                receipts.all {
                    StudioNativeEvidence.readProcess(it.before) == origin &&
                        StudioNativeEvidence.readProcess(it.lastWritten) == origin
                },
            ) {
                "Workspace receipts disagree on their process"
            }
            val recovered = StudioWorkspaceReceipts.recoverLost(receipts, currentProcess)
            if (!recovered.all(StudioReceiptPolicy::isTerminal)) return null
            return object : StudioOwnerOperation {
                override val receipts = recovered

                override suspend fun apply(writes: StudioNativeWrite): Boolean =
                    error("Cannot apply during Workspace recovery")

                override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
                    RestoreContinuation.COMPLETE

                override suspend fun accept() = Unit
            }
        }

        private fun workspaceOwner(transactionId: String): String = "workspace/$transactionId/scrollbars"

        private fun captureRootDisplay(
            managers: List<ProjectViewScrollbarManager>,
            hidePath: Boolean,
        ): List<WorkspaceCheckpoint> =
            buildList {
                ProjectViewScrollbarManager.prepareRootPath(managers, hidePath)?.let { add(RootPathCheckpoint(it)) }
                managers.mapNotNullTo(this) { it.prepareRootRenderer(hidePath)?.let(::RootRendererCheckpoint) }
            }

        private fun selected(
            selection: StudioWorkspaceSelection,
            toggle: WorkspaceToggle,
        ): Boolean? = selection.settings.isHidden(toggle).takeIf { toggle in selection.toggles }
    }
}

/** Places native checkpoints behind Workspace Apply and qualifies recovery from their receipts. */
internal fun StudioApplyLeases.withWorkspaceEffects(
    nativeDispatcher: CoroutineDispatcher,
    observeTargets: (AcceptancePlan.Commit) -> StudioWorkspaceOperation.Targets,
    isLicensed: () -> Boolean,
    observeProcess: () -> Result<StudioProcess> = { observeStudioProcess() },
): StudioApplyLeases =
    bindNativeOwner(
        EffectOwner.WORKSPACE,
        acquireOwner = { plan, acquireDelegate ->
            val selection =
                StudioWorkspaceProjection.resolve(plan.document.shared.workspace, plan.route.workspace, isLicensed())
            val selectedToggles = selection.toggles
            check(selectedToggles.size == selection.addresses.size && supportedToggles.containsAll(selectedToggles)) {
                "Workspace Apply requires another native effect"
            }
            val process = observeProcess().getOrThrow()
            val delegate = acquireDelegate()
            object : StudioApplyLease by delegate {
                override suspend fun capture(owner: EffectOwner): StudioOwnerOperation? {
                    if (owner != EffectOwner.WORKSPACE) return delegate.capture(owner)
                    val targets = withContext(nativeDispatcher) { observeTargets(plan) }
                    return StudioWorkspaceOperation.capture(
                        targets,
                        selection,
                        process,
                        plan.document.header.transactionId,
                        nativeDispatcher,
                    )
                }
            }
        },
        reattach = { journal, receipts ->
            StudioWorkspaceOperation.reattach(journal.token, receipts, observeProcess().getOrNull())
        },
    )
