package dev.ayuislands.studio.session

import dev.ayuislands.indent.CurrentIrPalette
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.indent.IrPaletteAccess
import dev.ayuislands.indent.IrPart
import dev.ayuislands.indent.ResolvedIrState
import dev.ayuislands.indent.currentIndentRainbowPaletteAccess
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import kotlinx.coroutines.CoroutineDispatcher

/** Adapts the native palette and its ordered fields to the Accent integration journal. */
internal object StudioIndentRainbowOperation {
    private val journal = StudioIntegrationReceipts("indent-rainbow-palette", IrPart.entries)

    fun captures(receipt: PortableReceipt): Boolean = journal.captures(receipt)

    fun capture(
        snapshot: IndentPaletteSnapshot,
        origin: StudioProcess,
        transaction: String,
        dispatcher: CoroutineDispatcher,
        desired: IrPalette,
    ): StudioOwnerOperation {
        val (access, before) = snapshot
        requireNotNull(desired.palette) { "Indent Rainbow cannot write an absent palette through its public API" }
        val target = access.resolve(desired)
        return journal.capture(nativeTarget(access, dispatcher), before, target, origin, transaction)
    }

    fun reattach(
        receipts: List<PortableReceipt>,
        transaction: String,
        currentProcess: StudioProcess?,
        dispatcher: CoroutineDispatcher,
    ): StudioOwnerOperation =
        journal.reattach(receipts, transaction, currentProcess, dispatcher) resolve@{ retained ->
            val access = currentIndentRainbowPaletteAccess() ?: return@resolve null
            val current = access.readPalette().palette
            val before = access.resolve(reconstruct(current, retained, PortableReceipt::before))
            val target = access.resolve(reconstruct(current, retained, PortableReceipt::lastWritten))
            journal.recovering(nativeTarget(access, dispatcher), before, target, retained)
        }

    private fun nativeTarget(
        access: IrPaletteAccess,
        dispatcher: CoroutineDispatcher,
    ): StudioIntegrationTarget<IrPart, CurrentIrPalette> =
        StudioIntegrationTarget(
            dispatcher = dispatcher,
            isCurrent = { currentIndentRainbowPaletteAccess()?.identity === access.identity },
            read = access::readPalette,
            write = access::writePart,
            value = { snapshot, part -> value(snapshot.palette, part) },
            refresh = { ResolvedIrState(access).refresh() },
        )

    private fun reconstruct(
        current: IrPalette,
        receipts: List<PortableReceipt>,
        valueFrom: (PortableReceipt) -> NativeValue,
    ): IrPalette =
        receipts.fold(current) { palette, receipt ->
            val value = StudioNativeEvidence.readValue(valueFrom(receipt))
            when (IrPart.valueOf(receipt.identity.field)) {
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
}
