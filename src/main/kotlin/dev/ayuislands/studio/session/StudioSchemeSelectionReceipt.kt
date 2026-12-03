package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus

/** Names survive IDE restart. Live rollback also holds the exact selected references. */
internal data class StudioSchemeSelectionReceipt(
    val process: StudioProcess,
    val before: String,
    val selected: String,
) {
    companion object {
        private const val RESOURCE = "ide/editor-scheme"
        private const val FIELD = "selection"

        fun owns(receipt: PortableReceipt): Boolean = receipt.identity.resource == RESOURCE

        fun capture(
            transaction: String,
            process: StudioProcess,
            before: String,
            selected: String,
        ): PortableReceipt =
            PortableReceipt(
                id(transaction),
                EffectOwner.SYSTEM,
                identity(transaction),
                StudioNativeEvidence.envelope(process, RawValue.Text(before)),
                StudioNativeEvidence.envelope(process, RawValue.Text(selected)),
                RestoreStatus.PENDING,
            )

        fun decode(
            transaction: String,
            receipt: PortableReceipt,
        ): StudioSchemeSelectionReceipt {
            require(receipt.identity == identity(transaction) && receipt.id == id(transaction))
            val process = StudioNativeEvidence.readProcess(receipt.before)
            require(StudioNativeEvidence.readProcess(receipt.lastWritten) == process)
            return StudioSchemeSelectionReceipt(process, name(receipt.before), name(receipt.lastWritten))
        }

        private fun name(value: NativeValue): String = (StudioNativeEvidence.readValue(value) as RawValue.Text).value

        private fun id(transaction: String): String = "$transaction/$RESOURCE/$FIELD"

        private fun identity(transaction: String) = NativeFieldIdentity(RESOURCE, FIELD, transaction)
    }
}
