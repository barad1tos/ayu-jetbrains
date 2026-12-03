package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.FontPreferences
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontFieldChange
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.fontFamilyWriteStates
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

/** Restores recorded explicit font groups from a previous IDE process. */
internal class StudioFontRecovery private constructor(
    private val groups: List<RecoveryGroup>,
    private val nativeDispatcher: CoroutineDispatcher,
    private val observeSchemes: () -> FontSchemeCensus,
) : StudioOwnerOperation {
    override val receipts: List<PortableReceipt> get() = groups.flatMap(RecoveryGroup::receipts)

    override suspend fun apply(writes: StudioNativeWrite): Boolean = error("Cannot apply during Font recovery")

    override suspend fun prepareRestore(blocked: List<PortableReceipt>) =
        withContext(nativeDispatcher) {
            for (group in groups.asReversed()) group.prepareRestore(observeSchemes(), blocked)
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            for (group in groups.asReversed()) group.restore(observeSchemes())
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    private class RecoveryGroup(
        private var original: PortableReceipt,
        val evidence: StudioFontFieldEvidence,
        private var restoration: Restoration?,
    ) {
        private var prepared: PreparedRestore? = null

        val receipts get() = listOfNotNull(original, restoration?.receipt)

        fun prepareRestore(
            census: FontSchemeCensus,
            blocked: List<PortableReceipt>,
        ) {
            prepared = null
            if (StudioReceiptPolicy.isTerminal(original) || StudioFontFieldReceipts.isBlocked(original, blocked)) return
            val surface = evidence.surface
            val scheme = census.uniqueScheme(evidence.schemeId.toString()) ?: return
            if (!surface.isAvailable(scheme)) return
            val owner = surface.explicitOwner(scheme)
            if (owner == null) {
                settle(RestoreStatus.FOREIGN)
                return
            }
            val current = FontData.captureExact(owner)
            val field = evidence.change.field
            val rollback = FontFieldChange(field, current, evidence.change.before)
            when (classify(current)) {
                ValueMatch.BASELINE -> settle(RestoreStatus.RESTORED)
                ValueMatch.FOREIGN -> settle(RestoreStatus.FOREIGN)
                ValueMatch.OWNED -> {
                    if (restoration == null) {
                        val origin = checkNotNull(evidence.origin)
                        val receipt = StudioFontFieldReceipts.prepareRestore(original, current, origin)
                        restoration = Restoration(receipt, rollback)
                    }
                    prepared = PreparedRestore(scheme, owner, rollback)
                }
            }
        }

        fun restore(census: FontSchemeCensus) {
            val write = prepared ?: return
            prepared = null
            if (census.uniqueScheme(evidence.schemeId.toString()) !== write.scheme) return
            val restored = evidence.surface.writeField(write.scheme, write.owner, write.change)
            check(restored) { "Font restore did not settle" }
            settle(RestoreStatus.RESTORED)
        }

        private fun classify(current: FontData): ValueMatch {
            val change = evidence.change
            val field = change.field
            if (field.matches(current, change.before)) return ValueMatch.BASELINE
            val rollback = restoration?.change
            val owned =
                if (rollback != null) {
                    field.matches(current, rollback.before) || rollback.matchesWrite(current)
                } else {
                    field.matches(current, change.target) ||
                        (original.status != RestoreStatus.OWNED && change.matchesWrite(current))
                }
            return if (owned) ValueMatch.OWNED else ValueMatch.FOREIGN
        }

        private fun settle(status: RestoreStatus) {
            original = original.copy(status = status)
            restoration = restoration?.let { it.copy(receipt = it.receipt.copy(status = status)) }
        }
    }

    private enum class ValueMatch { BASELINE, FOREIGN, OWNED }

    private data class Restoration(
        val receipt: PortableReceipt,
        val change: FontFieldChange,
    )

    private data class PreparedRestore(
        val scheme: EditorColorsScheme,
        val owner: FontPreferences,
        val change: FontFieldChange,
    )

    companion object {
        fun reattach(
            operation: UUID,
            receipts: List<PortableReceipt>,
            currentProcess: StudioProcess?,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus,
        ): StudioOwnerOperation? {
            if (receipts.isEmpty()) return null
            val byId = receipts.associateBy(PortableReceipt::id)
            require(byId.size == receipts.size)
            val originals = receipts.filterNot { it.id.endsWith("/restore") }
            val enrollment = originals.firstOrNull { it.identity.field == StudioFontSchemeEnrollment.RECEIPT_FIELD }
            val editorMode = originals.firstOrNull { it.identity.field == StudioFontInheritance.RECEIPT_FIELD }
            val (releaseReceipts, originalFields) =
                originals
                    .filterNot { it === enrollment || it === editorMode }
                    .partition { it.identity.field == StudioFontInheritanceRelease.RECEIPT_FIELD }
            val fieldIds =
                (originalFields + releaseReceipts).flatMap { listOf(it.id, StudioFontFieldReceipts.restoreId(it)) }
            val expected = (fieldIds + listOfNotNull(enrollment?.id, editorMode?.id)).toSet()
            require(byId.keys.all { it in expected }) { "Font restoration receipt has no original write" }
            val schemeReceipt = enrollment ?: editorMode
            if (schemeReceipt != null) {
                require(originals.all { it.identity.resource == schemeReceipt.identity.resource })
                require(releaseReceipts.isEmpty()) { "Font enrollment and release cannot share an Apply" }
            }
            val enrollmentPending = enrollment?.status == RestoreStatus.PENDING
            val mode =
                editorMode?.let {
                    StudioFontInheritance.reattach(
                        settleUnstarted(it, enrollmentPending),
                        operation,
                        nativeDispatcher,
                        observeSchemes,
                    )
                }
            val groups =
                originalFields.map { receipt ->
                    val evidence = StudioFontFieldReceipts.decode(receipt, operation)
                    val restoration =
                        byId[StudioFontFieldReceipts.restoreId(receipt)]?.let {
                            Restoration(it, StudioFontFieldReceipts.decodeRestore(it, receipt, operation))
                        }
                    RecoveryGroup(settleUnstarted(receipt, enrollmentPending), evidence, restoration)
                }
            val enrollmentOrigin = enrollment?.let { StudioFontSchemeEnrollment.readOrigin(it, operation) }
            val releases =
                releaseReceipts.associate { receipt ->
                    val rollback = byId[StudioFontFieldReceipts.restoreId(receipt)]
                    val release =
                        StudioFontInheritanceRelease.reattach(
                            receipt,
                            rollback,
                            operation,
                            nativeDispatcher,
                            observeSchemes,
                        )
                    receipt.identity.resource to release
                }
            val origins =
                buildList {
                    groups.mapTo(this) { it.evidence.origin }
                    enrollmentOrigin?.let(::add)
                    mode?.origin?.let(::add)
                    releases.values.mapTo(this) { it.origin }
                }
            val origin = origins.distinct().singleOrNull() ?: return null
            if (StudioProcessPolicy.compare(origin, currentProcess) != StudioProcessRelation.DIFFERENT) return null
            if (releases.isNotEmpty()) {
                val resources = originals.map { it.identity.resource }.distinct()
                val groupsByScheme = groups.groupBy { it.evidence.schemeId.toString() }
                val operations =
                    resources.flatMap { resource ->
                        val fields =
                            groupsByScheme[resource]?.let { StudioFontRecovery(it, nativeDispatcher, observeSchemes) }
                        listOfNotNull(fields, releases[resource])
                    }
                return StudioOwnerOperations(operations)
            }
            val fieldRecovery = StudioFontRecovery(groups, nativeDispatcher, observeSchemes)
            val native = mode?.followedBy(fieldRecovery) ?: fieldRecovery
            return if (enrollment == null) {
                native
            } else {
                StudioFontSchemeEnrollment.reattach(enrollment, native, nativeDispatcher, observeSchemes)
            }
        }

        // Native writes cannot start before the journal acknowledges the new identity.
        private fun settleUnstarted(
            receipt: PortableReceipt,
            enrollmentPending: Boolean,
        ): PortableReceipt =
            if (enrollmentPending && receipt.status == RestoreStatus.PENDING) {
                receipt.copy(status = RestoreStatus.RESTORED)
            } else {
                receipt
            }

        private fun FontFieldChange.matchesWrite(current: FontData): Boolean =
            field == FontPreferenceField.FAMILIES &&
                fontFamilyWriteStates(before, target).any { field.matches(current, it) }
    }
}
