package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.persistence.PortableReceipt

/** Applies captured native groups in order and restores them in reverse. */
internal class StudioOwnerOperations(
    groups: List<StudioOwnerOperation>,
    private val restoreIndependently: Boolean = false,
) : StudioOwnerOperation {
    private val groups = StudioList(groups)

    override val receipts: List<PortableReceipt> get() = StudioList(groups.flatMap { it.receipts })

    override suspend fun applyPrerequisite(writes: StudioNativeWrite): Boolean =
        groups.all { it.applyPrerequisite(writes) }

    override suspend fun apply(writes: StudioNativeWrite): Boolean = groups.all { it.apply(writes) }

    override suspend fun prepareRestore(blocked: List<PortableReceipt>) {
        groups.asReversed().forEach { it.prepareRestore(blocked) }
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
        var pending = false
        var required = false
        for (group in groups.asReversed()) {
            val continuation = group.restore(blocked)
            if (!restoreIndependently && continuation != RestoreContinuation.COMPLETE) return continuation
            pending = pending || continuation == RestoreContinuation.PENDING
            required = required || continuation == RestoreContinuation.REQUIRED
        }
        return when {
            required -> RestoreContinuation.REQUIRED
            pending -> RestoreContinuation.PENDING
            else -> RestoreContinuation.COMPLETE
        }
    }

    override suspend fun accept() {
        groups.forEach { it.accept() }
    }
}
