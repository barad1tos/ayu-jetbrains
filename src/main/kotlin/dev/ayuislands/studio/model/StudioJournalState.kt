package dev.ayuislands.studio.model

internal enum class DraftWriteIssue { STALE, RETIRED, CONFLICT, INVALID, MISSING, TARGET_UNAVAILABLE }

internal sealed interface DraftWritePlan {
    data class Write(
        val candidate: StudioDocument,
    ) : DraftWritePlan

    data class Unchanged(
        val revision: Long,
    ) : DraftWritePlan

    data class Rejected(
        val issue: DraftWriteIssue,
    ) : DraftWritePlan
}

internal data class DraftRestore(
    val source: String,
    val session: String,
    val transaction: String,
    val target: TargetObservation,
)

internal sealed interface DraftRestoreReadback {
    data class Restored(
        val document: StudioDocument,
        val record: StudioSessionRecord,
    ) : DraftRestoreReadback

    data class Failed(
        val code: String,
        val document: StudioDocument?,
    ) : DraftRestoreReadback
}

internal data class DraftDiscard(
    val source: String,
    val generation: Long,
    val transaction: String,
)

internal sealed interface DraftDiscardReadback {
    val document: StudioDocument?

    data class Discarded(
        override val document: StudioDocument,
    ) : DraftDiscardReadback

    data class Failed(
        override val document: StudioDocument?,
    ) : DraftDiscardReadback
}

internal sealed interface DraftWriteResult {
    data class Saved(
        val revision: Long,
    ) : DraftWriteResult

    data class Failed(
        val code: String,
    ) : DraftWriteResult
}

internal data class JournalAcknowledgement(
    val stamp: CallbackStamp,
    val result: DraftWriteResult,
)
