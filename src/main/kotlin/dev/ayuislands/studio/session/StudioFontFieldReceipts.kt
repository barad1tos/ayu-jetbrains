package dev.ayuislands.studio.session

import dev.ayuislands.font.FontFieldChange
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontSurface
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import java.util.UUID

internal data class StudioFontFieldEvidence(
    val schemeId: UUID,
    val surface: FontSurface,
    val change: FontFieldChange,
    val status: RestoreStatus,
)

/** Encodes a selected group under its existing stable scheme identity and Apply operation. */
internal object StudioFontFieldReceipts {
    private const val SCOPE_PART_COUNT = 3

    fun prepare(
        schemeId: UUID,
        surface: FontSurface,
        operation: UUID,
        change: FontFieldChange,
    ): PortableReceipt {
        requireChange(change)
        val scope = "font/${surface.name}/${change.field.name}"
        val identity = NativeFieldIdentity(schemeId.toString(), scope, operation.toString())
        return PortableReceipt(
            id = receiptId(identity),
            owner = EffectOwner.FONT,
            identity = identity,
            before = StudioFontValueCodec.encode(change.before),
            lastWritten = StudioFontValueCodec.encode(change.target),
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
        val change =
            FontFieldChange(
                field,
                StudioFontValueCodec.decode(receipt.before),
                StudioFontValueCodec.decode(receipt.lastWritten),
            )
        requireChange(change)
        return StudioFontFieldEvidence(schemeId, surface, change, receipt.status)
    }

    private fun requireChange(change: FontFieldChange) {
        require(!change.field.matches(change.before, change.target)) { "Font field receipt has no change" }
    }

    private fun receiptId(identity: NativeFieldIdentity): String =
        "${identity.ownerToken}/${identity.resource}/${identity.field}"
}
