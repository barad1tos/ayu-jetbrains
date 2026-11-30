package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.options.SchemeState
import dev.ayuislands.font.FONT_OWNERSHIP_ID_KEY
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.canonicalFontSchemeId
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

/** Writes one new scheme ID, then uses it to qualify the ordinary Font field writes. */
internal class StudioFontSchemeEnrollment private constructor(
    private val capturedScheme: AbstractColorsScheme?,
    private var receipt: PortableReceipt,
    private val fields: StudioOwnerOperation?,
    private val nativeDispatcher: CoroutineDispatcher,
    private val observeSchemes: () -> FontSchemeCensus,
    private var attempted: Boolean = false,
) : StudioOwnerOperation {
    constructor(
        scheme: AbstractColorsScheme,
        schemeId: UUID,
        operation: UUID,
        fields: StudioFontFieldOperation?,
        nativeDispatcher: CoroutineDispatcher,
        observeSchemes: () -> FontSchemeCensus,
    ) : this(
        scheme,
        prepareReceipt(schemeId, operation),
        fields,
        nativeDispatcher,
        observeSchemes,
    )

    private val id = receipt.identity.resource

    override val receipts: List<PortableReceipt>
        get() = listOf(receipt) + fields?.receipts.orEmpty()

    override suspend fun applyPrerequisite(writes: StudioNativeWrite): Boolean =
        writes.execute(nativeDispatcher, ::claimIdentity)

    override suspend fun apply(writes: StudioNativeWrite): Boolean = fields?.apply(writes) ?: true

    override suspend fun prepareRestore(blocked: List<PortableReceipt>) {
        fields?.prepareRestore(blocked)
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
        val scheme = checkNotNull(capturedScheme) { "Cannot enroll a Font scheme during recovery" }
        val census = observeSchemes()
        check(census.observed(scheme) && id !in census && readIdentity(scheme) == null) {
            "The Font scheme no longer qualifies for enrollment"
        }
        check(prepareSchemeSave(scheme)) { "The Font scheme cannot persist an ownership ID" }
        attempted = true
        scheme.metaProperties.setProperty(FONT_OWNERSHIP_ID_KEY, id)
        check(observeSchemes().uniqueScheme(id) === scheme) { "The Font scheme identity did not settle" }
        receipt = receipt.copy(status = RestoreStatus.OWNED)
    }

    private fun releaseIdentity(blocked: List<PortableReceipt>): RestoreStatus {
        if (!attempted) return RestoreStatus.RESTORED
        val census = observeSchemes()
        val scheme = capturedScheme ?: census.uniqueScheme(id) as? AbstractColorsScheme
        if (scheme == null) return if (id in census) RestoreStatus.UNAVAILABLE else RestoreStatus.RESTORED
        if (!census.observed(scheme) || StudioFontFieldReceipts.isBlocked(receipt, blocked)) {
            return RestoreStatus.UNAVAILABLE
        }
        val current = readIdentity(scheme) ?: return RestoreStatus.RESTORED
        if (current != id) return RestoreStatus.FOREIGN
        if (census.uniqueScheme(id) !== scheme || !prepareSchemeSave(scheme)) return RestoreStatus.UNAVAILABLE
        scheme.metaProperties.remove(FONT_OWNERSHIP_ID_KEY)
        check(readIdentity(scheme) == null) { "Could not release the Font scheme identity" }
        return RestoreStatus.RESTORED
    }

    private fun readIdentity(scheme: AbstractColorsScheme): Any? = scheme.metaProperties[FONT_OWNERSHIP_ID_KEY]

    private fun prepareSchemeSave(scheme: AbstractColorsScheme): Boolean {
        scheme.setSaveNeeded(true)
        return scheme.schemeState == SchemeState.POSSIBLY_CHANGED
    }

    companion object {
        const val RECEIPT_FIELD = "font/scheme/ownership"

        fun reattach(
            receipt: PortableReceipt,
            fields: StudioOwnerOperation,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus,
        ): StudioFontSchemeEnrollment =
            StudioFontSchemeEnrollment(null, receipt, fields, nativeDispatcher, observeSchemes, attempted = true)

        fun readOrigin(
            receipt: PortableReceipt,
            operation: UUID,
        ): StudioProcess {
            val identity = receipt.identity
            val id = identity.resource
            require(receipt.owner == EffectOwner.FONT && identity.ownerToken == operation.toString())
            require(identity.field == RECEIPT_FIELD && canonicalFontSchemeId(id) == id)
            require(receipt.id == "$operation/$id/$RECEIPT_FIELD" && receipt.before == NativeValue.Absent)
            require(receipt.status != RestoreStatus.KEPT_AFTER_RESTART)
            require(StudioNativeEvidence.readValue(receipt.lastWritten) == RawValue.Text(id))
            return StudioNativeEvidence.readProcess(receipt.lastWritten)
        }

        private fun prepareReceipt(
            schemeId: UUID,
            operation: UUID,
        ): PortableReceipt {
            val id = schemeId.toString()
            return PortableReceipt(
                id = "$operation/$id/$RECEIPT_FIELD",
                owner = EffectOwner.FONT,
                identity = NativeFieldIdentity(id, RECEIPT_FIELD, operation.toString()),
                before = NativeValue.Absent,
                lastWritten = StudioNativeEvidence.envelope(observeStudioProcess().getOrThrow(), RawValue.Text(id)),
                status = RestoreStatus.PENDING,
            )
        }
    }
}
