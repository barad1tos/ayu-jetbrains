package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.options.SchemeState
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

/** Writes one new scheme ID, then uses it to qualify the ordinary Font field writes. */
internal class StudioFontSchemeEnrollment(
    private val scheme: AbstractColorsScheme,
    schemeId: UUID,
    operation: UUID,
    private val fields: StudioFontFieldOperation?,
    private val nativeDispatcher: CoroutineDispatcher,
    private val observeSchemes: () -> FontSchemeCensus,
) : StudioOwnerOperation {
    private val id = schemeId.toString()
    private val identity = NativeFieldIdentity(id, "font/scheme/ownership", operation.toString())
    private var receipt =
        PortableReceipt(
            id = "$operation/$id/${identity.field}",
            owner = EffectOwner.FONT,
            identity = identity,
            before = NativeValue.Absent,
            lastWritten = StudioNativeEvidence.envelope(observeStudioProcess().getOrThrow(), RawValue.Text(id)),
            status = RestoreStatus.PENDING,
        )
    private var attempted = false

    override val receipts: List<PortableReceipt>
        get() = listOf(receipt) + fields?.receipts.orEmpty()

    override suspend fun apply(writes: StudioNativeWrite): Boolean {
        if (!writes.execute(nativeDispatcher, ::claimIdentity)) return false
        return fields?.apply(writes) ?: true
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
        val native = fields
        if (native != null && native.receipts.any { !StudioReceiptPolicy.isTerminal(it) }) {
            native.restore(blocked)
            // The journal acknowledges these groups before the next step removes their lookup key.
            return if (native.receipts.all(StudioReceiptPolicy::isTerminal)) {
                RestoreContinuation.REQUIRED
            } else {
                RestoreContinuation.COMPLETE
            }
        }
        if (!StudioReceiptPolicy.isTerminal(receipt)) {
            val status = withContext(nativeDispatcher) { releaseIdentity(blocked) }
            receipt = receipt.copy(status = status)
        }
        return RestoreContinuation.COMPLETE
    }

    override suspend fun accept() {
        fields?.accept()
    }

    private fun claimIdentity() {
        val census = observeSchemes()
        check(census.observed(scheme) && id !in census && readIdentity() == null) {
            "The Font scheme no longer qualifies for enrollment"
        }
        check(prepareSchemeSave()) { "The Font scheme cannot persist an ownership ID" }
        attempted = true
        scheme.metaProperties.setProperty(FONT_OWNERSHIP_ID_KEY, id)
        check(observeSchemes().uniqueScheme(id) === scheme) { "The Font scheme identity did not settle" }
        receipt = receipt.copy(status = RestoreStatus.OWNED)
    }

    private fun releaseIdentity(blocked: List<PortableReceipt>): RestoreStatus {
        if (!attempted) return RestoreStatus.RESTORED
        val census = observeSchemes()
        if (!census.observed(scheme) || StudioFontFieldReceipts.isBlocked(receipt, blocked)) {
            return RestoreStatus.UNAVAILABLE
        }
        val current = readIdentity() ?: return RestoreStatus.RESTORED
        if (current != id) return RestoreStatus.FOREIGN
        if (census.uniqueScheme(id) !== scheme || !prepareSchemeSave()) return RestoreStatus.UNAVAILABLE
        scheme.metaProperties.remove(FONT_OWNERSHIP_ID_KEY)
        check(readIdentity() == null) { "Could not release the Font scheme identity" }
        return RestoreStatus.RESTORED
    }

    private fun readIdentity(): Any? = scheme.metaProperties[FONT_OWNERSHIP_ID_KEY]

    private fun prepareSchemeSave(): Boolean {
        scheme.setSaveNeeded(true)
        return scheme.schemeState == SchemeState.POSSIBLY_CHANGED
    }
}
