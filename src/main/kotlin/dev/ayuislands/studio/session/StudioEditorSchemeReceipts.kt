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

internal enum class StudioEditorSchemeDomain(
    val owner: EffectOwner,
    val ownerPrefix: String,
    val metadataKey: String,
) {
    ACCENT(EffectOwner.ACCENT, "accent", "dev.ayuislands.studio.accentSchemeId"),
    VCS(EffectOwner.VCS, "vcs", "dev.ayuislands.studio.vcsSchemeId"),
    SYNTAX(EffectOwner.SYNTAX, "syntax", "dev.ayuislands.studio.syntaxSchemeId"),
    ;

    val resourcePrefix: String get() = "$ownerPrefix-editor/"
}

/** The editor scheme and its cells share one native identity and transaction. */
internal object StudioEditorSchemeReceipts {
    private const val IDENTITY = "scheme-identity"

    data class Field(
        val receipt: PortableReceipt,
        val record: Recovery.Record,
    )

    data class Group(
        val domain: StudioEditorSchemeDomain,
        val schemeId: String,
        val identity: PortableReceipt,
        val fields: StudioList<Field>,
    ) {
        val enrolledByApply: Boolean get() = identity.before == NativeValue.Absent
    }

    fun includes(
        domain: StudioEditorSchemeDomain,
        receipt: PortableReceipt,
    ): Boolean = receipt.owner == domain.owner && receipt.identity.resource.startsWith(domain.resourcePrefix)

    fun capture(
        domain: StudioEditorSchemeDomain,
        transactionId: String,
        schemeId: String,
        enroll: Boolean,
        records: List<Recovery.Record>,
    ): Group {
        val id = NativeValue.Present(RawValue.Text(schemeId))
        val previousId = if (enroll) NativeValue.Absent else id
        val schemeIdentity = createSchemeIdentity(domain, transactionId, schemeId)
        val identity = createReceipt(domain.owner, schemeIdentity, previousId, id)
        val fields =
            records.map { record ->
                val before = encode(record.before)
                val written = encode(record.written)
                val entryIdentity = schemeIdentity.copy(field = record.metadataKey)
                Field(createReceipt(domain.owner, entryIdentity, before, written), record)
            }
        return Group(domain, schemeId, identity, StudioList(fields))
    }

    fun decode(
        domain: StudioEditorSchemeDomain,
        transactionId: String,
        receipts: List<PortableReceipt>,
    ): Group {
        val identity = receipts.single { it.identity.field == IDENTITY }
        val schemeId = identity.identity.resource.removePrefix(domain.resourcePrefix)
        require(UUID.fromString(schemeId).toString() == schemeId) { "Invalid editor scheme ID" }
        require(identity.before == NativeValue.Absent || identity.before == identity.lastWritten)
        require(identity.lastWritten == NativeValue.Present(RawValue.Text(schemeId)))
        require(receipts.size > 1 && receipts.map { it.id }.distinct().size == receipts.size)
        val schemeIdentity = createSchemeIdentity(domain, transactionId, schemeId)
        val fields =
            receipts.mapNotNull { receipt ->
                val field = receipt.identity.field
                val entryIdentity = schemeIdentity.copy(field = field)
                val expected = createReceipt(domain.owner, entryIdentity, receipt.before, receipt.lastWritten)
                require(expected == receipt.copy(status = RestoreStatus.PENDING)) {
                    "Invalid ${domain.owner} editor receipt"
                }
                if (field == IDENTITY) return@mapNotNull null
                val record = Recovery.Record(field, decode(receipt.before), decode(receipt.lastWritten))
                Field(receipt, record)
            }
        return Group(domain, schemeId, identity, StudioList(fields))
    }

    private fun createSchemeIdentity(
        domain: StudioEditorSchemeDomain,
        transactionId: String,
        schemeId: String,
    ): NativeFieldIdentity =
        NativeFieldIdentity(
            resource = "${domain.resourcePrefix}$schemeId",
            field = IDENTITY,
            ownerToken = "${domain.ownerPrefix}/$transactionId",
        )

    private fun createReceipt(
        owner: EffectOwner,
        identity: NativeFieldIdentity,
        before: NativeValue,
        written: NativeValue,
    ): PortableReceipt =
        PortableReceipt(
            "${identity.ownerToken}/${identity.resource}/${identity.field}",
            owner,
            identity,
            before,
            written,
            RestoreStatus.PENDING,
        )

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
