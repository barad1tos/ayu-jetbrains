package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontFieldCheckpoint
import dev.ayuislands.font.FontFieldRollback
import dev.ayuislands.font.FontPreferenceField
import dev.ayuislands.font.FontSchemeCensus
import dev.ayuislands.font.FontSurface
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

internal data class StudioFontFieldTarget(
    val surface: FontSurface,
    val fields: Set<FontPreferenceField>,
    val values: FontData,
)

internal data class StudioFontSchemeTarget(
    val id: UUID,
    val scheme: EditorColorsScheme,
)

/** One Apply's prepared explicit font groups on an existing native scheme. */
internal class StudioFontFieldOperation private constructor(
    private val schemeId: UUID,
    private val scheme: EditorColorsScheme,
    private val groups: List<PreparedGroup>,
    private val nativeDispatcher: CoroutineDispatcher,
    private val observeSchemes: () -> FontSchemeCensus,
) : StudioOwnerOperation {
    override val receipts: List<PortableReceipt> get() = groups.map(PreparedGroup::receipt)

    override suspend fun apply(writes: StudioNativeWrite): Boolean {
        for (group in groups) {
            val applied =
                writes.execute(nativeDispatcher) {
                    check(ownsScheme()) { "Prepared Font scheme changed before Apply" }
                    group.apply()
                }
            if (!applied) return false
        }
        return true
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            for (group in groups.asReversed()) {
                if (StudioReceiptPolicy.isTerminal(group.receipt)) continue
                if (group.checkpoint.hasAttemptedWrite &&
                    (!ownsScheme() || StudioFontFieldReceipts.isBlocked(group.receipt, blocked))
                ) {
                    group.deferRestore()
                } else {
                    group.restore()
                }
            }
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    private fun ownsScheme(): Boolean = observeSchemes().uniqueScheme(schemeId.toString()) === scheme

    private class PreparedGroup(
        val checkpoint: FontFieldCheckpoint,
        initial: PortableReceipt,
    ) {
        var receipt: PortableReceipt = initial
            private set

        fun apply() {
            checkpoint.apply()
            receipt = receipt.copy(status = RestoreStatus.OWNED)
        }

        fun deferRestore() {
            receipt = receipt.copy(status = RestoreStatus.UNAVAILABLE)
        }

        fun restore() {
            val status =
                when (checkpoint.restore()) {
                    FontFieldRollback.RESTORED, FontFieldRollback.SKIPPED -> RestoreStatus.RESTORED
                    FontFieldRollback.FOREIGN -> RestoreStatus.FOREIGN
                }
            receipt = receipt.copy(status = status)
        }
    }

    companion object {
        suspend fun capture(
            operation: UUID,
            schemeId: UUID,
            targets: List<StudioFontFieldTarget>,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus = { FontSchemeCensus(EditorColorsManager.getInstance().allSchemes) },
        ): StudioFontFieldOperation? =
            withContext(nativeDispatcher) {
                val scheme =
                    checkNotNull(observeSchemes().uniqueScheme(schemeId.toString())) { "Font scheme is unavailable" }
                val target = StudioFontSchemeTarget(schemeId, scheme)
                captureObserved(operation, target, targets, nativeDispatcher, observeSchemes)
            }

        /** Capture on the EDT after the active scheme has been resolved, including before first enrollment. */
        fun captureObserved(
            operation: UUID,
            target: StudioFontSchemeTarget,
            targets: List<StudioFontFieldTarget>,
            nativeDispatcher: CoroutineDispatcher,
            observeSchemes: () -> FontSchemeCensus,
        ): StudioFontFieldOperation? {
            if (targets.isEmpty()) return null
            require(targets.distinctBy(StudioFontFieldTarget::surface).size == targets.size)
            val origin = observeStudioProcess().getOrThrow()
            val (schemeId, scheme) = target
            val groups = targets.flatMap { prepareTarget(scheme, schemeId, operation, it, origin) }
            if (groups.isEmpty()) return null
            return StudioFontFieldOperation(schemeId, scheme, groups, nativeDispatcher, observeSchemes)
        }

        private fun prepareTarget(
            scheme: EditorColorsScheme,
            schemeId: UUID,
            operation: UUID,
            target: StudioFontFieldTarget,
            origin: StudioProcess,
        ): List<PreparedGroup> =
            FontPreferenceField.entries
                .filter { it in target.fields }
                .mapNotNull { field ->
                    val captured =
                        FontFieldCheckpoint.capture(scheme, target.surface, field, target.values)
                            ?: return@mapNotNull null
                    val receipt =
                        StudioFontFieldReceipts.prepare(schemeId, target.surface, operation, captured.change, origin)
                    PreparedGroup(captured, receipt)
                }
    }
}
