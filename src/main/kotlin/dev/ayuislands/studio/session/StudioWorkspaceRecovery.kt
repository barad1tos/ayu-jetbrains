package dev.ayuislands.studio.session

import com.intellij.ide.util.PropertiesComponent
import dev.ayuislands.gitpanel.GitSplitterWidth
import dev.ayuislands.projectview.RootPathRecoveryPlan
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PreparedToken
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy.isTerminal
import dev.ayuislands.studio.session.StudioNativeEvidence.readProcess
import dev.ayuislands.studio.session.StudioNativeEvidence.readValue
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** Restores durable Workspace evidence after the IDE process that wrote it is gone. */
internal class StudioWorkspaceRecovery private constructor(
    initial: StudioList<PortableReceipt>,
    private val root: RootRestore?,
    private val git: List<GitRestore>,
    private val nativeContext: CoroutineContext,
    private val restoreRootPath: (RootPathRecoveryPlan) -> Boolean,
) : StudioOwnerOperation {
    override var receipts = initial
        private set

    override suspend fun apply(writes: StudioNativeWrite): Boolean = error("Cannot apply during Workspace recovery")

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
        for (property in git.asReversed()) {
            if (canRestore(property.receipt, blocked)) {
                val status = withContext(nativeContext) { restoreGit(property) }
                record(property.receipt.id, status)
            }
        }
        if (root != null && canRestore(root.receipt, blocked)) {
            if (withContext(nativeContext) { restoreRootPath(root.plan) }) {
                record(root.receipt.id, RestoreStatus.RESTORED)
            }
        }
        return RestoreContinuation.COMPLETE
    }

    override suspend fun accept() = Unit

    private fun canRestore(
        receipt: PortableReceipt,
        blocked: List<PortableReceipt>,
    ): Boolean =
        receipts.none { it.id == receipt.id && isTerminal(it) } &&
            !StudioWorkspaceReceipts.isBlocked(receipt.identity.resource, receipt.identity.field, blocked)

    private fun record(
        id: String,
        status: RestoreStatus,
    ) {
        receipts = StudioList(receipts.map { if (it.id == id) it.copy(status = status) else it })
    }

    private fun restoreGit(property: GitRestore): RestoreStatus {
        val platform = PropertiesComponent.getInstance()
        val key = property.key
        return when (platform.getValue(key.propertyName)) {
            property.before -> RestoreStatus.RESTORED

            property.planned -> {
                GitSplitterWidth.writeProperty(platform, key, property.before)
                if (platform.getValue(key.propertyName) == property.before) {
                    RestoreStatus.RESTORED
                } else {
                    RestoreStatus.UNAVAILABLE
                }
            }

            else -> RestoreStatus.FOREIGN
        }
    }

    private data class RootRestore(
        val receipt: PortableReceipt,
        val plan: RootPathRecoveryPlan,
    )

    private data class GitRestore(
        val receipt: PortableReceipt,
        val key: GitSplitterWidth.Key,
        val before: String?,
        val planned: String,
    )

    companion object {
        private val processLocalFields =
            setOf(
                WorkspaceNativeField.EDITOR_SIZE.name,
                WorkspaceNativeField.EDITOR_BASELINE.name,
                WorkspaceNativeField.PROJECT_SCROLLBAR_POLICY.name,
                WorkspaceNativeField.PROJECT_SCROLLBAR_BASELINE.name,
                WorkspaceNativeField.PROJECT_RENDERER.name,
                WorkspaceNativeField.COMMIT_RENDERER.name,
                WorkspaceNativeField.WIDTH_FIRST_SIZE.name,
                WorkspaceNativeField.WIDTH_LAST_SIZE.name,
                WorkspaceNativeField.GIT_PROPORTION.name,
            )

        fun reattach(
            token: PreparedToken,
            receipts: StudioList<PortableReceipt>,
            currentProcess: StudioProcess?,
            nativeContext: CoroutineContext,
            restoreRootPath: (RootPathRecoveryPlan) -> Boolean,
        ): StudioOwnerOperation? {
            val byField = receipts.groupByTo(mutableMapOf()) { it.identity.field }
            val roots = byField.remove(WorkspaceNativeField.ROOT_PATH.name).orEmpty()
            val properties = byField.remove(WorkspaceNativeField.GIT_PROPERTY.name).orEmpty()
            if (receipts.isEmpty() || roots.size > 1 || !processLocalFields.containsAll(byField.keys)) return null
            val local = byField.values.flatten()

            val owner = StudioWorkspaceReceipts.ownerToken(token.transactionId)
            require(local.all { StudioWorkspaceReceipts.matchesIndexedIdentity(it, owner) }) {
                "Workspace receipt identity does not match the transaction"
            }
            val origin = readProcess(receipts.first().before)
            require(receipts.all { readProcess(it.before) == origin && readProcess(it.lastWritten) == origin }) {
                "Workspace receipts disagree on their process"
            }

            val root = roots.singleOrNull()?.let { rootRestore(it, owner) }
            val git = properties.map { gitRestore(it, owner) ?: return null }
            val recovered = StudioWorkspaceReceipts.recoverLost(receipts, currentProcess)
            val earlierProcess = StudioProcessPolicy.compare(origin, currentProcess) == StudioProcessRelation.DIFFERENT
            val canRecoverDurable = earlierProcess && (root != null || git.isNotEmpty())
            if (!canRecoverDurable && !recovered.all(::isTerminal)) return null
            return StudioWorkspaceRecovery(recovered, root, git, nativeContext, restoreRootPath)
        }

        private fun gitRestore(
            receipt: PortableReceipt,
            owner: String,
        ): GitRestore? {
            val key = GitSplitterWidth.Key.observed(receipt.identity.resource) ?: return null
            val expected = NativeFieldIdentity(key.propertyName, WorkspaceNativeField.GIT_PROPERTY.name, owner)
            require(StudioWorkspaceReceipts.matchesIdentity(receipt, expected)) {
                "Git property receipt identity does not match the transaction"
            }
            val before =
                when (val raw = readValue(receipt.before)) {
                    RawValue.Null -> null
                    is RawValue.Text -> raw.value
                    else -> return null
                }
            val planned = (readValue(receipt.lastWritten) as? RawValue.Text)?.value ?: return null
            val share = planned.toFloatOrNull() ?: return null
            if (share !in 0.0f..1.0f || planned != share.toString()) return null
            return GitRestore(receipt, key, before, planned)
        }

        private fun rootRestore(
            receipt: PortableReceipt,
            owner: String,
        ): RootRestore {
            val evidence = StudioRootPathReceipt.decode(receipt, owner)
            val plan =
                RootPathRecoveryPlan(
                    evidence.before,
                    evidence.beforeMetadata,
                    evidence.plannedWrite,
                    evidence.plannedMetadata,
                    writeWasObserved = receipt.status == RestoreStatus.OWNED,
                )
            return RootRestore(receipt, plan)
        }
    }
}
