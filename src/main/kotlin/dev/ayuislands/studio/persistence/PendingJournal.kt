package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.StudioBytes
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget

internal const val INITIAL_MIGRATION_BASE = -1L
internal val initialMigrationRecovery = RecoveryPlan(StudioTarget.Global, StudioList(emptyList()))

internal data class PendingJournal(
    val token: PreparedToken,
    val base: StudioBytes?,
    val candidate: StudioDocument,
    val recovery: RecoveryPlan,
    val receipts: StudioList<PortableReceipt>,
) {
    val isInitialMigration: Boolean
        get() =
            token.baseRevision == INITIAL_MIGRATION_BASE && recovery == initialMigrationRecovery && receipts.isEmpty()
}

internal fun PendingJournal?.blocksPreparation(retry: PreparedToken?): Boolean =
    if (retry == null) this != null else this == null || token != retry || !isInitialMigration
