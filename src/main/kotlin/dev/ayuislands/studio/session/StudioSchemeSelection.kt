package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.options.Scheme
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import dev.ayuislands.theme.AyuEditorSchemeBinder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal interface StudioSchemeHost {
    fun active(): EditorColorsScheme?

    fun find(name: String): EditorColorsScheme?

    fun select(scheme: EditorColorsScheme)
}

/** Selects the visible editor scheme through the public SDK. The owner schedules access on the EDT. */
internal class StudioIdeSchemeHost : StudioSchemeHost {
    override fun active(): EditorColorsScheme? = EditorColorsManager.getInstance().activeVisibleScheme

    override fun find(name: String): EditorColorsScheme? = EditorColorsManager.getInstance().getScheme(name)

    override fun select(scheme: EditorColorsScheme) =
        EditorColorsManager::setGlobalScheme.invoke(EditorColorsManager.getInstance(), scheme)
}

internal class StudioSchemeSelection(
    private val nativeDispatcher: CoroutineDispatcher,
    private val host: StudioSchemeHost,
) {
    suspend fun capture(
        transaction: String,
        process: StudioProcess,
        variant: AyuVariant,
        enabled: Boolean,
    ): StudioOwnerOperation? {
        if (!enabled) return null
        return withContext(nativeDispatcher) {
            val before = host.active() ?: return@withContext null
            if (!shouldSelect(before.name, variant)) return@withContext null
            if (host.find(before.name) !== before) return@withContext null
            val target = host.find(AyuEditorSchemeBinder.targetSchemeName(variant)) ?: return@withContext null
            val visible = host.visibleScheme(target) ?: return@withContext null
            val receipt = StudioSchemeSelectionReceipt.capture(transaction, process, before.name, visible.name)
            LiveSchemeSelection(nativeDispatcher, host, SchemeSelection(before, target, visible), receipt)
        }
    }

    fun reattach(
        transaction: String,
        receipt: PortableReceipt,
        currentProcess: StudioProcess?,
    ): StudioOwnerOperation? {
        val evidence = StudioSchemeSelectionReceipt.decode(transaction, receipt)
        if (!StudioReceiptPolicy.isTerminal(receipt) &&
            StudioProcessPolicy.compare(evidence.process, currentProcess) != StudioProcessRelation.DIFFERENT
        ) {
            return null
        }
        return RecoveredSchemeSelection(nativeDispatcher, host, evidence, receipt)
    }

    private fun shouldSelect(
        current: String,
        variant: AyuVariant,
    ): Boolean = AyuEditorSchemeBinder.canBindFrom(current) && !AyuEditorSchemeBinder.matchesVariant(current, variant)
}

private data class SchemeSelection(
    val before: EditorColorsScheme,
    val target: EditorColorsScheme,
    val visible: EditorColorsScheme,
)

private class LiveSchemeSelection(
    private val nativeDispatcher: CoroutineDispatcher,
    private val host: StudioSchemeHost,
    private val selection: SchemeSelection,
    private var receipt: PortableReceipt,
) : StudioOwnerOperation {
    private var attempted = false

    override val receipts: List<PortableReceipt> get() = listOf(receipt)

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        writes.execute(nativeDispatcher) {
            check(host.active() === selection.before) { "Active editor scheme changed before Apply" }
            check(
                host.find(selection.target.name) === selection.target,
            ) { "Requested editor scheme changed before Apply" }
            check(
                host.visibleScheme(selection.target) === selection.visible,
            ) { "Visible editor scheme changed before Apply" }
            attempted = true
            try {
                host.select(selection.target)
            } finally {
                if (host.active() === selection.visible) receipt = receipt.copy(status = RestoreStatus.OWNED)
            }
            check(receipt.status == RestoreStatus.OWNED) { "Platform did not select the requested editor scheme" }
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            if (!StudioReceiptPolicy.isTerminal(receipt)) receipt = receipt.copy(status = restoreSelection())
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    private fun restoreSelection(): RestoreStatus {
        val active = host.active()
        return when {
            active === selection.before -> RestoreStatus.RESTORED
            !attempted || active !== selection.visible -> RestoreStatus.FOREIGN
            receipt.status == RestoreStatus.PENDING -> RestoreStatus.UNAVAILABLE
            host.find(selection.before.name) !== selection.before -> RestoreStatus.UNAVAILABLE
            else -> host.restore(selection.before)
        }
    }
}

private class RecoveredSchemeSelection(
    private val nativeDispatcher: CoroutineDispatcher,
    private val host: StudioSchemeHost,
    private val evidence: StudioSchemeSelectionReceipt,
    private var receipt: PortableReceipt,
) : StudioOwnerOperation {
    override val receipts: List<PortableReceipt> get() = listOf(receipt)

    override suspend fun apply(writes: StudioNativeWrite): Boolean = error("Cannot reapply a recovered editor scheme")

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            if (!StudioReceiptPolicy.isTerminal(receipt)) receipt = receipt.copy(status = restoreSelection())
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    private fun restoreSelection(): RestoreStatus {
        val active = host.active() ?: return RestoreStatus.FOREIGN
        if (host.find(active.name) !== active) return RestoreStatus.FOREIGN
        return when (active.name) {
            evidence.before -> RestoreStatus.RESTORED
            evidence.selected -> {
                val previous = host.find(evidence.before) ?: return RestoreStatus.UNAVAILABLE
                host.restore(previous)
            }
            else -> RestoreStatus.FOREIGN
        }
    }
}

private fun StudioSchemeHost.visibleScheme(scheme: EditorColorsScheme): EditorColorsScheme? {
    val editable = find(Scheme.EDITABLE_COPY_PREFIX + scheme.name) ?: return scheme
    return editable.takeIf { (it as? AbstractColorsScheme)?.original === scheme }
}

private fun StudioSchemeHost.restore(scheme: EditorColorsScheme): RestoreStatus {
    select(scheme)
    return if (active() === scheme) RestoreStatus.RESTORED else RestoreStatus.UNAVAILABLE
}
