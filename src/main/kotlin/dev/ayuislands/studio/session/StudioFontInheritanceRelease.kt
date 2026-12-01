package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import dev.ayuislands.font.canonicalFontSchemeId
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

/** Reinstates application-font inheritance when a managed editor preset is disabled. */
internal class StudioFontInheritanceRelease private constructor(
    private val captured: EditorColorsScheme?,
    val origin: StudioProcess,
    private var receipt: PortableReceipt,
    private var rollback: PortableReceipt?,
    private val nativeDispatcher: CoroutineDispatcher,
    private val observeSchemes: () -> FontSchemeCensus,
) : StudioOwnerOperation {
    private val before = FontSnapshot.Explicit(StudioFontValueCodec.decode(receipt.before))
    private var attempted = captured == null
    private var prepared: PreparedRestore? = null

    override val receipts: List<PortableReceipt> get() = listOfNotNull(receipt, rollback)

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        writes.execute(nativeDispatcher) {
            val scheme = checkNotNull(captured)
            check(resolveScheme() === scheme && EDITOR.captureExact(scheme) == before) {
                "The managed editor font changed before release"
            }
            attempted = true
            EDITOR.write(scheme, FontSnapshot.Inherited)
            check(EDITOR.captureExact(scheme) == FontSnapshot.Inherited) { "Editor font inheritance did not settle" }
            receipt = receipt.copy(status = RestoreStatus.OWNED)
        }

    override suspend fun prepareRestore(blocked: List<PortableReceipt>) =
        withContext(nativeDispatcher) {
            prepared = null
            if (StudioReceiptPolicy.isTerminal(receipt) || StudioFontFieldReceipts.isBlocked(receipt, blocked)) {
                return@withContext
            }
            if (!attempted) {
                settle(RestoreStatus.RESTORED)
                return@withContext
            }
            val scheme = resolveScheme() ?: return@withContext
            when (val current = EDITOR.captureExact(scheme)) {
                before -> settle(RestoreStatus.RESTORED)

                FontSnapshot.Inherited -> {
                    val inherited = FontData.captureExact(EDITOR.preferences(scheme))
                    rollback = prepareRollback(inherited)
                    prepared = PreparedRestore(scheme, current, inherited)
                }

                is FontSnapshot.Explicit -> {
                    if (isInterruptedRollback(current)) {
                        prepared = PreparedRestore(scheme, current, null)
                    } else {
                        settle(RestoreStatus.FOREIGN)
                    }
                }
            }
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            val target = prepared ?: return@withContext RestoreContinuation.COMPLETE
            prepared = null
            val scheme = target.scheme
            if (resolveScheme() !== scheme) return@withContext RestoreContinuation.COMPLETE
            if (EDITOR.captureExact(scheme) != target.expected || !matchesInheritedFont(target)) {
                return@withContext RestoreContinuation.REQUIRED
            }
            EDITOR.write(scheme, before)
            check(EDITOR.captureExact(scheme) == before) { "Could not restore the previous explicit editor font" }
            settle(RestoreStatus.RESTORED)
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    private fun matchesInheritedFont(target: PreparedRestore): Boolean =
        target.inherited == null || FontData.captureExact(EDITOR.preferences(target.scheme)) == target.inherited

    private fun prepareRollback(inherited: FontData): PortableReceipt =
        receipt.copy(
            id = StudioFontFieldReceipts.restoreId(receipt),
            before = StudioFontValueCodec.encode(inherited),
            lastWritten = receipt.before,
            status = RestoreStatus.PENDING,
        )

    private fun isInterruptedRollback(current: FontSnapshot.Explicit): Boolean {
        val restoration = rollback ?: return false
        val inherited = StudioFontValueCodec.decode(restoration.before)
        return isPartialFontModeCopy(current.preferences, inherited, before.preferences)
    }

    private fun settle(status: RestoreStatus) {
        receipt = receipt.copy(status = status)
        rollback = rollback?.copy(status = status)
    }

    private fun resolveScheme(): EditorColorsScheme? =
        observeSchemes().uniqueScheme(receipt.identity.resource)?.takeIf { captured == null || it === captured }

    private data class PreparedRestore(
        val scheme: EditorColorsScheme,
        val expected: FontSnapshot,
        val inherited: FontData?,
    )

    companion object {
        const val RECEIPT_FIELD = "font/EDITOR/inheritance-release"
        private val EDITOR = FontSurface.EDITOR

        fun capture(
            target: StudioFontSchemeTarget,
            transaction: UUID,
            before: FontSnapshot.Explicit,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus,
        ): StudioFontInheritanceRelease {
            val id = target.id.toString()
            val origin = observeStudioProcess().getOrThrow()
            val receipt =
                PortableReceipt(
                    id = "$transaction/$id/$RECEIPT_FIELD",
                    owner = EffectOwner.FONT,
                    identity = NativeFieldIdentity(id, RECEIPT_FIELD, transaction.toString()),
                    before = StudioFontValueCodec.encode(before.preferences),
                    lastWritten = StudioNativeEvidence.envelope(origin, RawValue.Null),
                    status = RestoreStatus.PENDING,
                )
            return StudioFontInheritanceRelease(target.scheme, origin, receipt, null, nativeDispatcher, observeSchemes)
        }

        fun reattach(
            receipt: PortableReceipt,
            rollback: PortableReceipt?,
            transaction: UUID,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus,
        ): StudioFontInheritanceRelease {
            val identity = receipt.identity
            val id = identity.resource
            require(receipt.owner == EffectOwner.FONT && identity.ownerToken == transaction.toString())
            require(identity.field == RECEIPT_FIELD && canonicalFontSchemeId(id) == id)
            require(receipt.id == "$transaction/$id/$RECEIPT_FIELD")
            require(receipt.status != RestoreStatus.KEPT_AFTER_RESTART)
            require(StudioNativeEvidence.readValue(receipt.lastWritten) == RawValue.Null)
            if (rollback != null) {
                require(rollback.id == StudioFontFieldReceipts.restoreId(receipt) && rollback.identity == identity)
                require(rollback.owner == receipt.owner && rollback.lastWritten == receipt.before)
                require(rollback.status == RestoreStatus.PENDING || rollback.status == receipt.status)
                StudioFontValueCodec.decode(rollback.before)
            }
            val origin = StudioNativeEvidence.readProcess(receipt.lastWritten)
            return StudioFontInheritanceRelease(null, origin, receipt, rollback, nativeDispatcher, observeSchemes)
        }
    }
}
