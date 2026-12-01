package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.font.FontSurface
import dev.ayuislands.font.canonicalFontSchemeId
import dev.ayuislands.font.fontFamilyWriteStates
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

/** Replaces inherited editor preferences for one explicit Apply and restores the live inheritance link on abort. */
internal class StudioFontInheritance private constructor(
    private val captured: EditorColorsScheme?,
    private val change: StudioFontModeChange,
    val origin: StudioProcess,
    private var receipt: PortableReceipt,
    private val nativeDispatcher: CoroutineDispatcher,
    private val observeSchemes: () -> FontSchemeCensus,
    private var attempted: Boolean,
) : StudioOwnerOperation {
    override val receipts: List<PortableReceipt> get() = listOf(receipt)

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        writes.execute(nativeDispatcher) {
            val scheme = requireNotNull(captured)
            check(resolveScheme() === scheme && EDITOR.captureExact(scheme) == FontSnapshot.Inherited) {
                "The inherited editor font no longer qualifies for Apply"
            }
            check(FontData.captureExact(EDITOR.preferences(scheme)) == change.inherited) {
                "The app font changed before editor Apply"
            }
            attempted = true
            EDITOR.write(scheme, change.target)
            check(EDITOR.captureExact(scheme) == change.target) { "The editor font mode did not settle" }
            receipt = receipt.copy(status = RestoreStatus.OWNED)
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            if (!StudioReceiptPolicy.isTerminal(receipt)) receipt = receipt.copy(status = restoreMode(blocked))
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    fun followedBy(fields: StudioOwnerOperation?): StudioOwnerOperation =
        if (fields == null) this else EditorAndFields(this, fields)

    private fun restoreMode(blocked: List<PortableReceipt>): RestoreStatus {
        if (!attempted) return RestoreStatus.RESTORED
        if (StudioFontFieldReceipts.isBlocked(receipt, blocked)) return receipt.status
        val scheme = resolveScheme() ?: return receipt.status
        val current = EDITOR.captureExact(scheme)
        if (current == FontSnapshot.Inherited) return RestoreStatus.RESTORED
        if (current != change.target && !matchesPartialCopy(current)) return RestoreStatus.FOREIGN
        EDITOR.write(scheme, FontSnapshot.Inherited)
        check(EDITOR.captureExact(scheme) == FontSnapshot.Inherited) { "Could not restore inherited editor fonts" }
        return RestoreStatus.RESTORED
    }

    private fun matchesPartialCopy(current: FontSnapshot): Boolean {
        if (receipt.status != RestoreStatus.PENDING || current !is FontSnapshot.Explicit) return false
        val inherited = change.inherited
        val desired = change.target.preferences
        val familySteps = fontFamilyWriteStates(inherited, desired)
        // The native snapshot copy writes families before ligatures, spacing, and the subfamilies.
        val ligatures = familySteps.last().copy(ligatures = desired.ligatures)
        val spacing = ligatures.copy(lineSpacing = desired.lineSpacing)
        val regular = spacing.copy(regularSubFamily = desired.regularSubFamily)
        return current.preferences in listOf(inherited, ligatures, spacing, regular) + familySteps
    }

    private fun resolveScheme(): EditorColorsScheme? =
        observeSchemes().uniqueScheme(receipt.identity.resource)?.takeIf { captured == null || it === captured }

    private class EditorAndFields(
        private val editor: StudioFontInheritance,
        private val fields: StudioOwnerOperation,
    ) : StudioOwnerOperation {
        override val receipts: List<PortableReceipt> get() = editor.receipts + fields.receipts

        override suspend fun apply(writes: StudioNativeWrite): Boolean = editor.apply(writes) && fields.apply(writes)

        override suspend fun prepareRestore(blocked: List<PortableReceipt>) = fields.prepareRestore(blocked)

        override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation {
            if (fields.restore(blocked) == RestoreContinuation.REQUIRED) return RestoreContinuation.REQUIRED
            return editor.restore(blocked)
        }

        override suspend fun accept() = fields.accept()
    }

    companion object {
        const val RECEIPT_FIELD = "font/EDITOR/inheritance"
        private val EDITOR = FontSurface.EDITOR

        fun capture(
            scheme: StudioFontSchemeTarget,
            operation: UUID,
            change: StudioFontModeChange,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus,
        ): StudioFontInheritance {
            val origin = observeStudioProcess().getOrThrow()
            val id = scheme.id.toString()
            val encoded = StudioFontValueCodec.encode(change.target.preferences)
            val receipt =
                PortableReceipt(
                    id = "$operation/$id/$RECEIPT_FIELD",
                    owner = EffectOwner.FONT,
                    identity = NativeFieldIdentity(id, RECEIPT_FIELD, operation.toString()),
                    before = StudioFontValueCodec.encode(change.inherited),
                    lastWritten = StudioNativeEvidence.envelope(origin, encoded.value),
                    status = RestoreStatus.PENDING,
                )
            return StudioFontInheritance(
                scheme.scheme,
                change,
                origin,
                receipt,
                nativeDispatcher,
                observeSchemes,
                attempted = false,
            )
        }

        fun reattach(
            receipt: PortableReceipt,
            operation: UUID,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus,
        ): StudioFontInheritance {
            val identity = receipt.identity
            val id = identity.resource
            require(receipt.owner == EffectOwner.FONT && identity.ownerToken == operation.toString())
            require(identity.field == RECEIPT_FIELD && canonicalFontSchemeId(id) == id)
            require(receipt.id == "$operation/$id/$RECEIPT_FIELD")
            require(receipt.status != RestoreStatus.KEPT_AFTER_RESTART)
            val inherited = StudioFontValueCodec.decode(receipt.before)
            val written = StudioNativeEvidence.readValue(receipt.lastWritten)
            val target = FontSnapshot.Explicit(StudioFontValueCodec.decode(NativeValue.Present(written)))
            val origin = StudioNativeEvidence.readProcess(receipt.lastWritten)
            return StudioFontInheritance(
                null,
                StudioFontModeChange(inherited, target),
                origin,
                receipt,
                nativeDispatcher,
                observeSchemes,
                attempted = true,
            )
        }
    }
}
