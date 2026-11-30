package dev.ayuislands.studio.session

import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontFieldChange
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontSurface
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import java.util.UUID

internal data class StudioFontFieldEvidence(
    val schemeId: UUID,
    val surface: FontSurface,
    val change: FontFieldChange,
    val status: RestoreStatus,
    val origin: StudioProcess?,
)

/** Encodes a selected group under its existing stable scheme identity and Apply operation. */
internal object StudioFontFieldReceipts {
    private const val SCOPE_PART_COUNT = 3

    fun prepare(
        schemeId: UUID,
        surface: FontSurface,
        operation: UUID,
        change: FontFieldChange,
        origin: StudioProcess? = null,
    ): PortableReceipt {
        requireChange(change)
        val scope = "font/${surface.name}/${change.field.name}"
        val identity = NativeFieldIdentity(schemeId.toString(), scope, operation.toString())
        return PortableReceipt(
            id = receiptId(identity),
            owner = EffectOwner.FONT,
            identity = identity,
            before = encodeSnapshot(change.before, origin),
            lastWritten = encodeSnapshot(change.target, origin),
            status = RestoreStatus.PENDING,
        )
    }

    fun decode(
        receipt: PortableReceipt,
        operation: UUID,
    ): StudioFontFieldEvidence {
        val identity = receipt.identity
        require(receipt.owner == EffectOwner.FONT && identity.ownerToken == operation.toString())
        require(receipt.status != RestoreStatus.KEPT_AFTER_RESTART)
        val schemeId = UUID.fromString(identity.resource)
        require(schemeId.toString() == identity.resource) { "Invalid Font scheme identity" }
        val scope = identity.field.split('/')
        require(scope.size == SCOPE_PART_COUNT && scope[0] == "font") { "Invalid Font field scope" }
        val surface = FontSurface.valueOf(scope[1])
        val field = FontPreferenceField.valueOf(scope[2])
        require(receipt.id == receiptId(identity))
        val before = decodeSnapshot(receipt.before)
        val target = decodeSnapshot(receipt.lastWritten)
        require(before.origin == target.origin) { "Font receipt process provenance differs" }
        val change = FontFieldChange(field, before.value, target.value)
        requireChange(change)
        return StudioFontFieldEvidence(schemeId, surface, change, receipt.status, before.origin)
    }

    fun prepareRestore(
        original: PortableReceipt,
        current: FontData,
        origin: StudioProcess,
    ): PortableReceipt =
        original.copy(
            id = restoreId(original),
            before = encodeSnapshot(current, origin),
            lastWritten = original.before,
            status = RestoreStatus.PENDING,
        )

    fun decodeRestore(
        receipt: PortableReceipt,
        original: PortableReceipt,
        operation: UUID,
    ): FontFieldChange {
        require(receipt.id == restoreId(original) && receipt.identity == original.identity)
        require(receipt.lastWritten == original.before) { "Font restoration baseline differs" }
        return decode(receipt.copy(id = original.id), operation).change
    }

    fun restoreId(original: PortableReceipt): String = "${original.id}/restore"

    fun isBlocked(
        receipt: PortableReceipt,
        newer: List<PortableReceipt>,
    ): Boolean =
        newer.any {
            !StudioReceiptPolicy.isTerminal(it) &&
                it.identity.resource == receipt.identity.resource &&
                it.identity.field == receipt.identity.field
        }

    private data class Snapshot(
        val value: FontData,
        val origin: StudioProcess?,
    )

    private fun encodeSnapshot(
        data: FontData,
        origin: StudioProcess?,
    ): NativeValue {
        val snapshot = StudioFontValueCodec.encode(data)
        return if (origin == null) snapshot else StudioNativeEvidence.envelope(origin, snapshot.value)
    }

    private fun decodeSnapshot(snapshot: NativeValue): Snapshot {
        val raw = requireNotNull(snapshot as? NativeValue.Present).value
        if ("process" !in StudioNativeEvidence.fields(raw)) return Snapshot(StudioFontValueCodec.decode(snapshot), null)
        val origin = StudioNativeEvidence.readProcess(snapshot)
        val value = NativeValue.Present(StudioNativeEvidence.readValue(snapshot))
        return Snapshot(StudioFontValueCodec.decode(value), origin)
    }

    private fun requireChange(change: FontFieldChange) {
        require(!change.field.matches(change.before, change.target)) { "Font field receipt has no change" }
    }

    private fun receiptId(identity: NativeFieldIdentity): String =
        "${identity.ownerToken}/${identity.resource}/${identity.field}"
}
