package dev.ayuislands.studio.session

import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.theme.EditorSchemeOverrides.Recovery
import java.util.UUID

/** The editor scheme and its cells share one native identity and transaction. */
internal object StudioAccentSchemeReceipts {
    private const val RESOURCE = "accent-editor/"
    private const val IDENTITY = "scheme-identity"

    data class Field(
        val receipt: PortableReceipt,
        val record: Recovery.Record,
    )

    data class Group(
        val schemeId: String,
        val identity: PortableReceipt,
        val fields: StudioList<Field>,
    ) {
        val enrolledByApply: Boolean get() = identity.before == NativeValue.Absent
    }

    fun includes(receipt: PortableReceipt): Boolean = receipt.identity.resource.startsWith(RESOURCE)

    fun capture(
        transactionId: String,
        schemeId: String,
        enroll: Boolean,
        records: List<Recovery.Record>,
    ): Group {
        val id = NativeValue.Present(RawValue.Text(schemeId))
        val identity = createReceipt(transactionId, schemeId, IDENTITY, if (enroll) NativeValue.Absent else id, id)
        val fields =
            records.map { record ->
                val before = encode(record.before)
                val written = encode(record.written)
                Field(createReceipt(transactionId, schemeId, record.metadataKey, before, written), record)
            }
        return Group(schemeId, identity, StudioList(fields))
    }

    fun decode(
        transactionId: String,
        receipts: List<PortableReceipt>,
    ): Group {
        val identity = receipts.single { it.identity.field == IDENTITY }
        val schemeId = identity.identity.resource.removePrefix(RESOURCE)
        require(UUID.fromString(schemeId).toString() == schemeId) { "Invalid Accent scheme ID" }
        require(identity.before == NativeValue.Absent || identity.before == identity.lastWritten)
        require(identity.lastWritten == NativeValue.Present(RawValue.Text(schemeId)))
        require(receipts.size > 1 && receipts.map { it.id }.distinct().size == receipts.size)
        val fields =
            receipts.mapNotNull { receipt ->
                val field = receipt.identity.field
                val expected = createReceipt(transactionId, schemeId, field, receipt.before, receipt.lastWritten)
                require(expected == receipt.copy(status = RestoreStatus.PENDING)) { "Invalid Accent editor receipt" }
                if (field == IDENTITY) return@mapNotNull null
                val record = Recovery.Record(field, decode(receipt.before), decode(receipt.lastWritten))
                Field(receipt, record)
            }
        return Group(schemeId, identity, StudioList(fields))
    }

    private fun createReceipt(
        transactionId: String,
        schemeId: String,
        field: String,
        before: NativeValue,
        written: NativeValue,
    ): PortableReceipt {
        val resource = "$RESOURCE$schemeId"
        val owner = "accent/$transactionId"
        return PortableReceipt(
            "$owner/$resource/$field",
            EffectOwner.ACCENT,
            NativeFieldIdentity(resource, field, owner),
            before,
            written,
            RestoreStatus.PENDING,
        )
    }

    private fun encode(cell: Recovery.Cell): NativeValue =
        NativeValue.Present(
            StudioNativeEvidence.record(
                "value" to RawValue.Text(cell.directValue),
                "metadata" to (cell.metadata?.let { RawValue.Text(it) } ?: RawValue.Null),
            ),
        )

    private fun decode(value: NativeValue): Recovery.Cell {
        val fields = StudioNativeEvidence.fields(requireNotNull(value as? NativeValue.Present).value)
        require(fields.keys == setOf("value", "metadata")) { "Invalid native editor cell" }
        val direct = requireNotNull(fields["value"] as? RawValue.Text)
        val metadata = fields["metadata"]
        return Recovery.Cell(
            direct.value,
            if (metadata == RawValue.Null) null else requireNotNull(metadata as? RawValue.Text).value,
        )
    }
}
