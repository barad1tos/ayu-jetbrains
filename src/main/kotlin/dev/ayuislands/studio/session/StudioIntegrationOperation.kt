package dev.ayuislands.studio.session

import dev.ayuislands.accent.combineUiFailures
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy.isTerminal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** The vendor access retained for a single target, with no preference or journal writes. */
internal class StudioIntegrationTarget<Part, Snapshot>(
    val dispatcher: CoroutineDispatcher,
    val isCurrent: () -> Boolean,
    val read: () -> Snapshot,
    val write: (Part, Snapshot) -> Unit,
    val value: (Snapshot, Part) -> RawValue,
    val refresh: () -> Unit,
)

/** Owns the portable field writes of one optional integration under the Accent journal. */
private class StudioIntegrationOperation<Part : Enum<Part>, Snapshot>(
    private val resource: String,
    private val parts: List<Part>,
    private val native: StudioIntegrationTarget<Part, Snapshot>,
    private val before: Snapshot,
    private val target: Snapshot,
    private val recovering: Boolean,
    captured: List<PortableReceipt>,
) : StudioOwnerOperation {
    private val attempted = mutableSetOf<Part>()

    override var receipts: List<PortableReceipt> = StudioList(captured)
        private set

    override suspend fun apply(writes: StudioNativeWrite): Boolean {
        for (index in receipts.indices) {
            val part = part(receipts[index])
            var started = false
            val qualified =
                writes.execute(native.dispatcher) {
                    if (!native.isCurrent() || read(part) != native.value(before, part)) return@execute
                    started = true
                    attempted.add(part)
                    writeTarget(index, part)
                }
            if (!qualified || !started || receipts[index].status != RestoreStatus.OWNED) return false
        }
        var refreshed = false
        val qualified =
            writes.execute(native.dispatcher) {
                if (!observesTarget()) return@execute
                native.refresh()
                refreshed = true
            }
        return qualified && refreshed
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(native.dispatcher) {
            if (receipts.all(::isTerminal)) return@withContext RestoreContinuation.COMPLETE
            if (!native.isCurrent()) return@withContext RestoreContinuation.REQUIRED
            val blockedFields =
                blocked
                    .filter { it.identity.resource == resource }
                    .mapTo(mutableSetOf()) { it.identity.field }
            val next = receipts.toMutableList()
            for (index in next.indices.reversed()) {
                val receipt = next[index]
                if (isTerminal(receipt)) continue
                if (!native.isCurrent()) return@withContext RestoreContinuation.REQUIRED
                if (receipt.identity.field in blockedFields) continue
                val part = part(receipt)
                next[index] = receipt.copy(status = restorePart(part, receipt.status))
            }
            if (attempted.isNotEmpty() || recovering) {
                if (!native.isCurrent()) return@withContext RestoreContinuation.REQUIRED
                native.refresh()
            }
            if (!native.isCurrent()) return@withContext RestoreContinuation.REQUIRED
            receipts = StudioList(next.map(::confirmRestore))
            if (receipts.all(::isTerminal)) {
                RestoreContinuation.COMPLETE
            } else {
                RestoreContinuation.REQUIRED
            }
        }

    override suspend fun accept() = Unit

    private fun confirmRestore(receipt: PortableReceipt): PortableReceipt {
        val part = part(receipt)
        return if (receipt.status == RestoreStatus.RESTORED && read(part) != native.value(before, part)) {
            receipt.copy(status = RestoreStatus.FOREIGN)
        } else {
            receipt
        }
    }

    private fun writeTarget(
        index: Int,
        part: Part,
    ) {
        try {
            native.write(part, target)
        } catch (failure: RuntimeException) {
            try {
                updateReceipt(index, observeWrite(part))
            } catch (observation: RuntimeException) {
                throw combineUiFailures(failure, observation)
            }
            throw failure
        }
        updateReceipt(index, observeWrite(part))
    }

    private fun restorePart(
        part: Part,
        status: RestoreStatus,
    ): RestoreStatus {
        val current = read(part)
        if (current == native.value(before, part)) return RestoreStatus.RESTORED
        if (current != native.value(target, part)) return RestoreStatus.FOREIGN
        if (part !in attempted && status != RestoreStatus.OWNED) {
            return if (recovering) RestoreStatus.PENDING else RestoreStatus.FOREIGN
        }
        native.write(part, before)
        return if (read(part) == native.value(before, part)) RestoreStatus.RESTORED else RestoreStatus.FOREIGN
    }

    private fun observesTarget(): Boolean {
        if (!native.isCurrent()) return false
        val current = native.read()
        return parts.all { native.value(current, it) == native.value(target, it) }
    }

    private fun read(part: Part): RawValue = native.value(native.read(), part)

    private fun part(receipt: PortableReceipt): Part = parts.single { it.name == receipt.identity.field }

    private fun observeWrite(part: Part): RestoreStatus =
        when (read(part)) {
            native.value(target, part) -> RestoreStatus.OWNED
            native.value(before, part) -> RestoreStatus.PENDING
            else -> RestoreStatus.FOREIGN
        }

    private fun updateReceipt(
        index: Int,
        status: RestoreStatus,
    ) {
        val next = receipts.toMutableList()
        next[index] = next[index].copy(status = status)
        receipts = StudioList(next)
    }
}

/** Binds the portable field evidence to the resource, transaction and verified process. */
internal class StudioIntegrationReceipts<Part : Enum<Part>>(
    private val resource: String,
    parts: List<Part>,
) {
    private val parts = StudioList(parts)

    fun captures(receipt: PortableReceipt): Boolean =
        receipt.owner == EffectOwner.ACCENT && receipt.identity.resource == resource

    fun <Snapshot> capture(
        native: StudioIntegrationTarget<Part, Snapshot>,
        before: Snapshot,
        target: Snapshot,
        origin: StudioProcess,
        transaction: String,
    ): StudioOwnerOperation {
        val receipts =
            parts.mapNotNull { part ->
                val original = native.value(before, part)
                val planned = native.value(target, part)
                if (original == planned) return@mapNotNull null
                PortableReceipt(
                    receiptId(transaction, part.name),
                    EffectOwner.ACCENT,
                    identity(transaction, part.name),
                    StudioNativeEvidence.envelope(origin, original),
                    StudioNativeEvidence.envelope(origin, planned),
                    RestoreStatus.PENDING,
                )
            }
        return StudioIntegrationOperation(resource, parts, native, before, target, false, receipts)
    }

    fun reattach(
        receipts: List<PortableReceipt>,
        transaction: String,
        currentProcess: StudioProcess?,
        dispatcher: CoroutineDispatcher,
        resolve: (List<PortableReceipt>) -> StudioOwnerOperation?,
    ): StudioOwnerOperation {
        val fields = receipts.map { it.identity.field }
        require(fields.isNotEmpty() && fields.distinct().size == fields.size)
        val origin = StudioNativeEvidence.readProcess(receipts.first().before)
        require(receipts.all { matches(it, transaction, origin) }) { "Invalid $resource receipt identity" }
        val earlierProcess = StudioProcessPolicy.compare(origin, currentProcess) == StudioProcessRelation.DIFFERENT
        return RestartedIntegration(StudioList(receipts), dispatcher) { retained ->
            if (earlierProcess) resolve(retained) else null
        }
    }

    fun <Snapshot> recovering(
        native: StudioIntegrationTarget<Part, Snapshot>,
        before: Snapshot,
        target: Snapshot,
        receipts: List<PortableReceipt>,
    ): StudioOwnerOperation = StudioIntegrationOperation(resource, parts, native, before, target, true, receipts)

    private fun matches(
        receipt: PortableReceipt,
        transaction: String,
        origin: StudioProcess,
    ): Boolean {
        val field = receipt.identity.field
        return captures(receipt) &&
            parts.any { it.name == field } &&
            receipt.identity == identity(transaction, field) &&
            receipt.id == receiptId(transaction, field) &&
            StudioNativeEvidence.readProcess(receipt.before) == origin &&
            StudioNativeEvidence.readProcess(receipt.lastWritten) == origin
    }

    private fun identity(
        transaction: String,
        field: String,
    ): NativeFieldIdentity = NativeFieldIdentity(resource, field, "accent/$transaction")

    private fun receiptId(
        transaction: String,
        field: String,
    ): String = "accent/$transaction/$resource/$field"
}

private class RestartedIntegration(
    initial: StudioList<PortableReceipt>,
    private val dispatcher: CoroutineDispatcher,
    private val resolve: (List<PortableReceipt>) -> StudioOwnerOperation?,
) : StudioOwnerOperation {
    override var receipts = initial
        private set

    override suspend fun apply(writes: StudioNativeWrite): Boolean = error("Cannot apply during integration recovery")

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(dispatcher) {
            if (receipts.all(::isTerminal)) return@withContext RestoreContinuation.COMPLETE
            val operation = resolve(receipts) ?: return@withContext RestoreContinuation.PENDING
            try {
                operation.restore(blocked)
            } finally {
                receipts = StudioList(operation.receipts)
            }
        }

    override suspend fun accept() = Unit
}
