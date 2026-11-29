package dev.ayuislands.studio.persistence

/** Settle a caller-qualified journal that has no outstanding native effects. */
internal fun StudioAppearanceStore.settleEffectFree(state: StoreLoad.Recovering): StoreLoad {
    val journal = state.journal
    val document = state.document ?: return state
    if (journal.receipts.isNotEmpty()) return state
    val cleanup =
        when (resolveOutcome(journal.token)) {
            CommitResolution.Committed -> {
                if (document != journal.candidate) return state
                finishAccepted(journal.token)
            }

            CommitResolution.NotCommitted -> finishRollback(journal.token)
            CommitResolution.Unknown -> return state
        }
    return if (cleanup == JournalResult.Acknowledged) StoreLoad.Ready(document) else state
}
