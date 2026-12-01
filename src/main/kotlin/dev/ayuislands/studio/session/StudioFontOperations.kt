package dev.ayuislands.studio.session

import dev.ayuislands.studio.persistence.PortableReceipt

/** Applies the captured Font groups in order and restores them in reverse. */
internal class StudioFontOperations(
    private val groups: List<StudioOwnerOperation>,
) : StudioOwnerOperation {
    override val receipts: List<PortableReceipt> get() = groups.flatMap { it.receipts }

    override suspend fun apply(writes: StudioNativeWrite): Boolean = groups.all { it.apply(writes) }

    override suspend fun prepareRestore(blocked: List<PortableReceipt>) {
        groups.asReversed().forEach { it.prepareRestore(blocked) }
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
        for (group in groups.asReversed()) {
            if (group.restore(blocked) == RestoreContinuation.REQUIRED) return RestoreContinuation.REQUIRED
        }
        return RestoreContinuation.COMPLETE
    }

    override suspend fun accept() {
        groups.forEach { it.accept() }
    }
}
