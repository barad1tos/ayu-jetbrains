package dev.ayuislands.studio.session

import dev.ayuislands.accent.combineUiFailures
import dev.ayuislands.indent.CurrentIrPalette
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.indent.IrPaletteAccess
import dev.ayuislands.indent.IrPart
import dev.ayuislands.indent.ResolvedIrState
import dev.ayuislands.indent.currentIndentRainbowPaletteAccess
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy.isTerminal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Owns one portable vendor palette operation under the Accent Apply journal. */
internal class StudioIndentRainbowOperation private constructor(
    private val access: IrPaletteAccess,
    private val dispatcher: CoroutineDispatcher,
    private val before: CurrentIrPalette,
    private val target: CurrentIrPalette,
    private val recovering: Boolean,
    captured: List<PortableReceipt>,
) : StudioOwnerOperation {
    private val attempted = mutableSetOf<IrPart>()

    override var receipts: List<PortableReceipt> = StudioList(captured)
        private set

    override suspend fun apply(writes: StudioNativeWrite): Boolean {
        for (index in receipts.indices) {
            val part = part(receipts[index])
            var started = false
            val qualified =
                writes.execute(dispatcher) {
                    if (!isCurrent() || read(part) != value(before.palette, part)) return@execute
                    started = true
                    attempted.add(part)
                    writeTarget(index, part)
                }
            if (!qualified || !started || receipts[index].status != RestoreStatus.OWNED) return false
        }
        var refreshed = false
        val qualified =
            writes.execute(dispatcher) {
                if (!observes(target.palette)) return@execute
                ResolvedIrState(access).refresh()
                refreshed = true
            }
        return qualified && refreshed
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(dispatcher) {
            if (receipts.all(::isTerminal)) return@withContext RestoreContinuation.COMPLETE
            if (!isCurrent()) return@withContext RestoreContinuation.REQUIRED
            val blockedFields =
                blocked
                    .filter { it.identity.resource == RESOURCE }
                    .mapTo(mutableSetOf()) { it.identity.field }
            val next = receipts.toMutableList()
            for (index in next.indices.reversed()) {
                val receipt = next[index]
                if (isTerminal(receipt)) continue
                if (!isCurrent()) return@withContext RestoreContinuation.REQUIRED
                if (receipt.identity.field in blockedFields) continue
                val part = part(receipt)
                next[index] = receipt.copy(status = restorePart(part, receipt.status))
            }
            if (attempted.isNotEmpty() || recovering) {
                if (!isCurrent()) return@withContext RestoreContinuation.REQUIRED
                ResolvedIrState(access).refresh()
            }
            if (!isCurrent()) return@withContext RestoreContinuation.REQUIRED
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
        return if (receipt.status == RestoreStatus.RESTORED && read(part) != value(before.palette, part)) {
            receipt.copy(status = RestoreStatus.FOREIGN)
        } else {
            receipt
        }
    }

    private fun writeTarget(
        index: Int,
        part: IrPart,
    ) {
        try {
            access.writePart(part, target)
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
        part: IrPart,
        status: RestoreStatus,
    ): RestoreStatus {
        val current = read(part)
        if (current == value(before.palette, part)) return RestoreStatus.RESTORED
        if (current != value(target.palette, part)) return RestoreStatus.FOREIGN
        if (part !in attempted && status != RestoreStatus.OWNED) {
            return if (recovering) RestoreStatus.PENDING else RestoreStatus.FOREIGN
        }
        access.writePart(part, before)
        return if (read(part) == value(before.palette, part)) RestoreStatus.RESTORED else RestoreStatus.FOREIGN
    }

    private fun observes(expected: IrPalette): Boolean = isCurrent() && access.readPalette().palette == expected

    private fun isCurrent(): Boolean = currentIndentRainbowPaletteAccess()?.identity === access.identity

    private fun read(part: IrPart): RawValue = value(access.readPalette().palette, part)

    private fun observeWrite(part: IrPart): RestoreStatus =
        when (read(part)) {
            value(target.palette, part) -> RestoreStatus.OWNED
            value(before.palette, part) -> RestoreStatus.PENDING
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

    companion object {
        private const val RESOURCE = "indent-rainbow-palette"

        fun captures(receipt: PortableReceipt): Boolean =
            receipt.owner == EffectOwner.ACCENT && receipt.identity.resource == RESOURCE

        fun capture(
            snapshot: IndentPaletteSnapshot,
            origin: StudioProcess,
            transaction: String,
            dispatcher: CoroutineDispatcher,
            desired: IrPalette,
        ): StudioIndentRainbowOperation {
            val (access, before) = snapshot
            requireNotNull(desired.palette) { "Indent Rainbow cannot write an absent palette through its public API" }
            val target = access.resolve(desired)
            val receipts =
                IrPart.entries.mapNotNull { part ->
                    val old = value(before.palette, part)
                    val planned = value(desired, part)
                    if (old == planned) return@mapNotNull null
                    PortableReceipt(
                        receiptId(transaction, part),
                        EffectOwner.ACCENT,
                        identity(transaction, part),
                        StudioNativeEvidence.envelope(origin, old),
                        StudioNativeEvidence.envelope(origin, planned),
                        RestoreStatus.PENDING,
                    )
                }
            return StudioIndentRainbowOperation(access, dispatcher, before, target, false, receipts)
        }

        fun reattach(
            receipts: List<PortableReceipt>,
            transaction: String,
            currentProcess: StudioProcess?,
            dispatcher: CoroutineDispatcher,
        ): StudioOwnerOperation {
            require(receipts.isNotEmpty() && receipts.map(::part).distinct().size == receipts.size)
            val origin = StudioNativeEvidence.readProcess(receipts.first().before)
            require(receipts.all { matches(it, transaction, origin) }) { "Invalid Indent Rainbow receipt identity" }
            val earlierProcess = StudioProcessPolicy.compare(origin, currentProcess) == StudioProcessRelation.DIFFERENT
            return RestartedPalette(StudioList(receipts), dispatcher) { retained ->
                if (!earlierProcess) return@RestartedPalette null
                val access = currentIndentRainbowPaletteAccess() ?: return@RestartedPalette null
                val current = access.readPalette().palette
                val before = access.resolve(reconstruct(current, retained, PortableReceipt::before))
                val target = access.resolve(reconstruct(current, retained, PortableReceipt::lastWritten))
                StudioIndentRainbowOperation(access, dispatcher, before, target, true, retained)
            }
        }

        private fun matches(
            receipt: PortableReceipt,
            transaction: String,
            origin: StudioProcess,
        ): Boolean =
            captures(receipt) &&
                receipt.identity == identity(transaction, part(receipt)) &&
                receipt.id == receiptId(transaction, part(receipt)) &&
                StudioNativeEvidence.readProcess(receipt.before) == origin &&
                StudioNativeEvidence.readProcess(receipt.lastWritten) == origin

        private fun reconstruct(
            current: IrPalette,
            receipts: List<PortableReceipt>,
            valueFrom: (PortableReceipt) -> NativeValue,
        ): IrPalette =
            receipts.fold(current) { palette, receipt ->
                val value = StudioNativeEvidence.readValue(valueFrom(receipt))
                when (part(receipt)) {
                    IrPart.TYPE -> palette.copy(type = (value as RawValue.Text).value)
                    IrPart.PALETTE -> {
                        val text = if (value == RawValue.Null) null else (value as RawValue.Text).value
                        palette.copy(palette = text)
                    }

                    IrPart.COUNT -> palette.copy(colorCount = (value as RawValue.Integer).value)
                }
            }

        private fun IrPaletteAccess.resolve(palette: IrPalette): CurrentIrPalette {
            val type = checkNotNull(typeValue(palette.type)) { "The recorded Indent Rainbow type is unavailable" }
            return CurrentIrPalette(palette, type)
        }

        private fun value(
            palette: IrPalette,
            part: IrPart,
        ): RawValue =
            when (part) {
                IrPart.TYPE -> RawValue.Text(palette.type)
                IrPart.PALETTE -> palette.palette?.let(RawValue::Text) ?: RawValue.Null
                IrPart.COUNT -> RawValue.Integer(palette.colorCount)
            }

        private fun part(receipt: PortableReceipt): IrPart = IrPart.valueOf(receipt.identity.field)

        private fun identity(
            transaction: String,
            part: IrPart,
        ): NativeFieldIdentity = NativeFieldIdentity(RESOURCE, part.name, "accent/$transaction")

        private fun receiptId(
            transaction: String,
            part: IrPart,
        ): String = "accent/$transaction/$RESOURCE/${part.name}"
    }

    private class RestartedPalette(
        initial: StudioList<PortableReceipt>,
        private val dispatcher: CoroutineDispatcher,
        private val resolve: (List<PortableReceipt>) -> StudioIndentRainbowOperation?,
    ) : StudioOwnerOperation {
        override var receipts = initial
            private set

        override suspend fun apply(writes: StudioNativeWrite): Boolean =
            error("Cannot apply during Indent Rainbow recovery")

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
}
