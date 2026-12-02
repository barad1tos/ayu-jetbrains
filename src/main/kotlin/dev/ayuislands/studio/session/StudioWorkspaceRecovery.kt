package dev.ayuislands.studio.session

import dev.ayuislands.projectview.RootPathRecoveryPlan
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PreparedToken
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy.isTerminal
import dev.ayuislands.studio.session.StudioNativeEvidence.readProcess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Restores durable Workspace evidence after the IDE process that wrote it is gone. */
internal class StudioWorkspaceRecovery private constructor(
    initial: StudioList<PortableReceipt>,
    private val root: RootRestore?,
    private val nativeDispatcher: CoroutineDispatcher,
    private val restoreRootPath: (RootPathRecoveryPlan) -> Boolean,
) : StudioOwnerOperation {
    override var receipts = initial
        private set

    override suspend fun apply(writes: StudioNativeWrite): Boolean = error("Cannot apply during Workspace recovery")

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
        val target = root ?: return RestoreContinuation.COMPLETE
        val id = target.receipt.id
        if (receipts.any { it.id == id && isTerminal(it) }) return RestoreContinuation.COMPLETE
        val identity = target.receipt.identity
        val blockedByNewerWrite = StudioWorkspaceReceipts.isBlocked(identity.resource, identity.field, blocked)
        if (blockedByNewerWrite) return RestoreContinuation.COMPLETE
        if (withContext(nativeDispatcher) { restoreRootPath(target.plan) }) {
            receipts = StudioList(receipts.map { if (it.id == id) it.copy(status = RestoreStatus.RESTORED) else it })
        }
        return RestoreContinuation.COMPLETE
    }

    override suspend fun accept() = Unit

    private data class RootRestore(
        val receipt: PortableReceipt,
        val plan: RootPathRecoveryPlan,
    )

    companion object {
        private val processLocalFields =
            setOf(
                WorkspaceNativeField.EDITOR_SIZE.name,
                WorkspaceNativeField.EDITOR_BASELINE.name,
                WorkspaceNativeField.PROJECT_SCROLLBAR_POLICY.name,
                WorkspaceNativeField.PROJECT_SCROLLBAR_BASELINE.name,
                WorkspaceNativeField.PROJECT_RENDERER.name,
                WorkspaceNativeField.WIDTH_FIRST_SIZE.name,
                WorkspaceNativeField.WIDTH_LAST_SIZE.name,
            )

        fun reattach(
            token: PreparedToken,
            receipts: StudioList<PortableReceipt>,
            currentProcess: StudioProcess?,
            nativeDispatcher: CoroutineDispatcher,
            restoreRootPath: (RootPathRecoveryPlan) -> Boolean,
        ): StudioOwnerOperation? {
            val (roots, local) = receipts.partition { it.identity.field == WorkspaceNativeField.ROOT_PATH.name }
            val unsupported = local.any { it.identity.field !in processLocalFields }
            if (receipts.isEmpty() || roots.size > 1 || unsupported) return null

            val owner = StudioWorkspaceReceipts.ownerToken(token.transactionId)
            require(local.all { StudioWorkspaceReceipts.matchesIndexedIdentity(it, owner) }) {
                "Workspace receipt identity does not match the transaction"
            }
            val origin = readProcess(receipts.first().before)
            require(receipts.all { readProcess(it.before) == origin && readProcess(it.lastWritten) == origin }) {
                "Workspace receipts disagree on their process"
            }

            val root = roots.singleOrNull()?.let { rootRestore(it, owner) }
            val recovered = StudioWorkspaceReceipts.recoverLost(receipts, currentProcess)
            val earlierProcess = StudioProcessPolicy.compare(origin, currentProcess) == StudioProcessRelation.DIFFERENT
            if (!recovered.all(::isTerminal) && (root == null || !earlierProcess)) return null
            return StudioWorkspaceRecovery(recovered, root, nativeDispatcher, restoreRootPath)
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
                )
            return RootRestore(receipt, plan)
        }
    }
}
