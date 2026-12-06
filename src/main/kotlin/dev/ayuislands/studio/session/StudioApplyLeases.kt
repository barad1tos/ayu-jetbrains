package dev.ayuislands.studio.session

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.studio.model.AcceptancePlan
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.persistence.CommitResolution
import dev.ayuislands.studio.persistence.PendingJournal
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RecoveryPurpose

private typealias ReattachOwner = suspend (PendingJournal, StudioList<PortableReceipt>) -> StudioOwnerOperation?
private typealias PublishAccepted = suspend (StudioDocument, StudioTarget, RecoveryPurpose?) -> Unit
private typealias ResolveRotationVariant = suspend (AcceptancePlan.Commit, AyuVariant?) -> AyuVariant?

/** Acquires native owners for the selected route and reattaches them from one journal. */
internal class StudioApplyLeases private constructor(
    val acquire: suspend (AcceptancePlan.Commit) -> StudioApplyLease,
    private val recoverBase: suspend (PendingJournal, CommitResolution) -> StudioRecoveryLease?,
    private val nativeOwners: Map<EffectOwner, NativeOwner>,
    val rotationVariant: ResolveRotationVariant,
) {
    private data class NativeOwner(
        val reattach: ReattachOwner,
        val publishAccepted: PublishAccepted?,
    )

    constructor(
        acquire: suspend (AcceptancePlan.Commit) -> StudioApplyLease,
        recover: suspend (PendingJournal, CommitResolution) -> StudioRecoveryLease?,
    ) : this(acquire, recover, emptyMap(), { _, current -> current })

    fun withRotationVariant(resolve: ResolveRotationVariant): StudioApplyLeases =
        StudioApplyLeases(acquire, recoverBase, nativeOwners, resolve)

    fun bindNativeOwner(
        owner: EffectOwner,
        acquireOwner: suspend (AcceptancePlan.Commit, suspend () -> StudioApplyLease) -> StudioApplyLease,
        reattach: ReattachOwner,
        publishAccepted: PublishAccepted? = null,
        publishOnApply: Boolean = true,
    ): StudioApplyLeases {
        check(owner !in nativeOwners) { "Apply owner already bound: $owner" }
        return StudioApplyLeases(
            acquire = { plan ->
                if (owner in plan.route.owners) {
                    val lease = acquireOwner(plan) { acquire(plan) }
                    if (publishAccepted == null || !publishOnApply) {
                        lease
                    } else {
                        publishOnAcceptance(lease, plan.target, publishAccepted)
                    }
                } else {
                    acquire(plan)
                }
            },
            recoverBase = recoverBase,
            nativeOwners = nativeOwners + (owner to NativeOwner(reattach, publishAccepted)),
            rotationVariant = rotationVariant,
        )
    }

    suspend fun restoreAccepted(
        document: StudioDocument,
        target: StudioTarget,
        purpose: RecoveryPurpose? = null,
    ) {
        nativeOwners.values.forEach { it.publishAccepted?.invoke(document, target, purpose) }
    }

    private fun publishOnAcceptance(
        lease: StudioApplyLease,
        target: StudioTarget,
        publishAccepted: PublishAccepted,
    ): StudioApplyLease =
        object : StudioApplyLease by lease {
            override suspend fun release(accepted: StudioDocument?) {
                lease.release(accepted)
                if (accepted != null) publishAccepted(accepted, target, null)
            }
        }

    suspend fun recover(
        journal: PendingJournal,
        decision: CommitResolution,
    ): StudioRecoveryLease? {
        val delegate = recoverBase(journal, decision)
        val owners = journal.recovery.owners
        if (owners.none(nativeOwners::containsKey)) return delegate
        if (delegate == null && owners.any { it !in nativeOwners }) return null

        return object : StudioRecoveryLease {
            override suspend fun recover(
                owner: EffectOwner,
                receipts: StudioList<PortableReceipt>,
            ): StudioOwnerOperation? {
                val reattach = nativeOwners[owner]?.reattach
                return if (reattach == null) delegate?.recover(owner, receipts) else reattach(journal, receipts)
            }

            override suspend fun release(accepted: StudioDocument?) {
                delegate?.release(accepted)
                if (accepted != null) {
                    val recovery = journal.recovery
                    for (owner in owners) {
                        nativeOwners[owner]?.publishAccepted?.invoke(accepted, recovery.target, recovery.purpose)
                    }
                }
            }
        }
    }
}
