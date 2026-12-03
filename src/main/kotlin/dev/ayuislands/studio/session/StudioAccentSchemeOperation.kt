package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.options.SchemeState
import dev.ayuislands.accent.AccentEditorPalette
import dev.ayuislands.accent.AccentUiInput
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import dev.ayuislands.theme.EditorSchemeChange
import dev.ayuislands.theme.EditorSchemeOverrides
import dev.ayuislands.theme.EditorSchemeOverrides.PreparedOverride
import dev.ayuislands.theme.EditorSchemeOverrides.Recovery
import dev.ayuislands.theme.EditorSchemeOwner
import dev.ayuislands.theme.OverrideWriteResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

internal data class StudioAccentSchemeTargets(
    val active: EditorColorsScheme?,
    val registered: StudioList<EditorColorsScheme>,
)

internal class StudioAccentEditor(
    val observe: () -> StudioAccentSchemeTargets,
    ioDispatcher: CoroutineDispatcher,
    val files: StudioAccentSchemeFiles = StudioAccentSchemeFiles.ide(ioDispatcher),
)

/** Retains exact editor cells under the same Apply as the Swing defaults. */
internal class StudioAccentSchemeOperation private constructor(
    private val group: StudioAccentSchemeReceipts.Group,
    private val nativeDispatcher: CoroutineDispatcher,
    private val editor: StudioAccentEditor,
    private val live: Live?,
) : StudioOwnerOperation {
    private data class Live(
        val scheme: AbstractColorsScheme,
        val writes: List<PreparedOverride>,
    )

    private var identityReceipt = group.identity
    private val fields = group.fields.toMutableList()
    private var cleanup: AbstractColorsScheme? = null

    override val receipts: List<PortableReceipt>
        get() = StudioList(listOf(identityReceipt) + fields.map { it.receipt })

    suspend fun qualifies(): Boolean =
        withContext(nativeDispatcher) {
            isCurrent(prepared().scheme, editor.observe())
        }

    override suspend fun applyPrerequisite(writes: StudioNativeWrite): Boolean {
        if (group.enrolledByApply) {
            val target = prepared().scheme
            val recorded =
                writes.execute(nativeDispatcher) {
                    check(target.metaProperties[ACCENT_SCHEME_ID] == null) { "The Accent scheme was already enrolled" }
                    target.metaProperties.setProperty(ACCENT_SCHEME_ID, group.schemeId)
                }
            if (!recorded) return false
            saveScheme(target, emptyMap())
        }
        identityReceipt = identityReceipt.copy(status = RestoreStatus.OWNED)
        return true
    }

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        withContext(nativeDispatcher) {
            val capture = prepared()
            var changed = false
            try {
                for (index in fields.indices) {
                    val written =
                        writes.execute(nativeDispatcher) {
                            changed = true
                            applyField(capture, index)
                        }
                    if (!written) return@withContext false
                }
                saveScheme(capture.scheme, fields.associate { it.record to it.record.written })
                true
            } finally {
                if (changed) EditorSchemeChange.publish()
            }
        }

    private fun applyField(
        capture: Live,
        index: Int,
    ) {
        val record = fields[index].record
        val result = capture.writes[index].apply()
        check(result != OverrideWriteResult.SKIPPED) {
            "The prepared Accent editor cell changed: ${record.metadataKey}"
        }
        check(Recovery.observe(capture.scheme, record) == record.written) {
            "The Accent editor write did not settle: ${record.metadataKey}"
        }
        settle(index, RestoreStatus.OWNED)
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            val target = resolve(editor.observe())
            if (fields.all { StudioReceiptPolicy.isTerminal(it.receipt) }) {
                restoreIdentity(target)
                return@withContext if (StudioReceiptPolicy.isTerminal(identityReceipt)) {
                    RestoreContinuation.COMPLETE
                } else {
                    RestoreContinuation.PENDING
                }
            }
            when {
                identityReceipt.status == RestoreStatus.PENDING -> {
                    for (index in fields.indices) settle(index, RestoreStatus.RESTORED)
                }
                target != null -> restoreFields(target)
            }
            if (fields.all { StudioReceiptPolicy.isTerminal(it.receipt) }) {
                RestoreContinuation.REQUIRED
            } else {
                RestoreContinuation.PENDING
            }
        }

    override suspend fun accept() = Unit

    private suspend fun restoreFields(target: AbstractColorsScheme) {
        val observed = mutableMapOf<Recovery.Record, Recovery.Cell>()
        val settled = mutableMapOf<Int, RestoreStatus>()
        var changed = false
        try {
            for (index in fields.indices.reversed()) {
                val (receipt, record) = fields[index]
                if (StudioReceiptPolicy.isTerminal(receipt)) continue
                if (resolve(editor.observe()) !== target) return
                val before = Recovery.observe(target, record)
                settled[index] =
                    when (Recovery.restore(target, record)) {
                        Recovery.Status.RESTORED -> RestoreStatus.RESTORED
                        Recovery.Status.FOREIGN -> RestoreStatus.FOREIGN
                        Recovery.Status.OWNED -> error("The Accent editor restore did not settle")
                    }
                val after = Recovery.observe(target, record)
                observed[record] = after
                changed = changed || before != after
            }
            if (observed.isNotEmpty()) {
                saveScheme(target, observed)
                settled.forEach(::settle)
            }
        } finally {
            if (changed) EditorSchemeChange.publish()
        }
    }

    private suspend fun restoreIdentity(target: AbstractColorsScheme?) {
        if (StudioReceiptPolicy.isTerminal(identityReceipt)) return
        if (group.enrolledByApply && !removeEnrollment(target)) return
        identityReceipt = identityReceipt.copy(status = RestoreStatus.RESTORED)
    }

    private suspend fun removeEnrollment(target: AbstractColorsScheme?): Boolean {
        val saved = editor.files.find(group.schemeId)
        val registered = editor.observe()
        val enrolled = target?.takeIf { saved.size <= 1 && resolve(registered) === it }
        if (cleanup == null && enrolled != null) {
            enrolled.metaProperties.remove(ACCENT_SCHEME_ID)
            cleanup = enrolled
        }
        val ownedTarget = cleanup ?: return saved.isEmpty() && registered.matches(group.schemeId).isEmpty()
        if (registered.registered.none { it === ownedTarget } || ownedTarget.metaProperties[ACCENT_SCHEME_ID] != null) {
            return false
        }
        ownedTarget.setSaveNeeded(true)
        editor.files.save()
        check(editor.files.find(group.schemeId).isEmpty()) {
            "Could not confirm saved Accent identity removal"
        }
        cleanup = null
        return true
    }

    private suspend fun saveScheme(
        target: AbstractColorsScheme,
        expected: Map<Recovery.Record, Recovery.Cell>,
    ) {
        withContext(nativeDispatcher) {
            check(resolve(editor.observe()) === target) { "The Accent scheme changed before saving" }
            target.setSaveNeeded(true)
        }
        editor.files.save()
        val saved = editor.files.find(group.schemeId).singleOrNull()
        check(saved != null && expected.all { (record, value) -> Recovery.observe(saved, record) == value }) {
            "Could not confirm the saved Accent scheme"
        }
    }

    private fun settle(
        index: Int,
        status: RestoreStatus,
    ) {
        val field = fields[index]
        fields[index] = field.copy(receipt = field.receipt.copy(status = status))
    }

    private fun resolve(targets: StudioAccentSchemeTargets): AbstractColorsScheme? =
        targets
            .matches(group.schemeId)
            .singleOrNull()
            ?.takeIf { live == null || live.scheme === it }

    private fun isCurrent(
        scheme: AbstractColorsScheme,
        targets: StudioAccentSchemeTargets,
    ): Boolean {
        if (targets.active !== scheme) return false
        return if (!group.enrolledByApply || identityReceipt.status == RestoreStatus.OWNED) {
            resolve(targets) === scheme
        } else {
            targets.registered.any { it === scheme }
        }
    }

    private fun prepared(): Live = checkNotNull(live) { "Cannot apply during Accent editor recovery" }

    companion object {
        suspend fun capture(
            input: AccentUiInput,
            transactionId: String,
            nativeDispatcher: CoroutineDispatcher,
            editor: StudioAccentEditor,
        ): StudioAccentSchemeOperation? =
            withContext(nativeDispatcher) {
                val targets = editor.observe()
                val scheme = targets.active as? AbstractColorsScheme ?: return@withContext null
                if (scheme.schemeState == SchemeState.NON_PERSISTENT || targets.registered.none { it === scheme }) {
                    return@withContext null
                }
                val existing = scheme.metaProperties[ACCENT_SCHEME_ID]
                val schemeId = selectId(targets, scheme, existing, transactionId) ?: return@withContext null
                val planned = preparePalette(scheme, input)
                if (planned.isEmpty()) return@withContext null
                val group =
                    StudioAccentSchemeReceipts.capture(
                        transactionId,
                        schemeId,
                        enroll = existing == null,
                        records = planned.map { checkNotNull(it.recovery) },
                    )
                StudioAccentSchemeOperation(group, nativeDispatcher, editor, Live(scheme, planned))
            }

        fun reattach(
            transactionId: String,
            receipts: List<PortableReceipt>,
            nativeDispatcher: CoroutineDispatcher,
            editor: StudioAccentEditor,
        ): StudioAccentSchemeOperation {
            val group = StudioAccentSchemeReceipts.decode(transactionId, receipts)
            return StudioAccentSchemeOperation(group, nativeDispatcher, editor, live = null)
        }

        private fun preparePalette(
            scheme: AbstractColorsScheme,
            input: AccentUiInput,
        ): List<PreparedOverride> =
            buildList {
                val owner = EditorSchemeOwner.AlwaysOn
                for (key in AccentEditorPalette.colorKeys) {
                    val color =
                        if (key == AccentEditorPalette.tabUnderline && input.tabMode == GlowTabMode.OFF) {
                            input.neutral ?: input.accent
                        } else {
                            input.accent
                        }
                    add(EditorSchemeOverrides.prepareColorOverride(scheme, owner, key, color))
                }
                for ((key, value) in AccentEditorPalette.attributes(input.accent, scheme::getAttributes)) {
                    add(EditorSchemeOverrides.prepareAttributeOverride(scheme, owner, key, value))
                }
            }.filter { it.recovery?.let { record -> record.before != record.written } == true }

        private fun selectId(
            targets: StudioAccentSchemeTargets,
            scheme: AbstractColorsScheme,
            existing: Any?,
            transactionId: String,
        ): String? {
            val id = if (existing == null) transactionId else existing as? String ?: return null
            val canonical =
                try {
                    UUID.fromString(id).toString()
                } catch (_: IllegalArgumentException) {
                    return null
                }
            if (canonical != id) return null
            val matches = targets.matches(id)
            return id.takeIf { if (existing == null) matches.isEmpty() else matches.singleOrNull() === scheme }
        }

        private fun StudioAccentSchemeTargets.matches(id: String): List<AbstractColorsScheme> =
            registered.filterIsInstance<AbstractColorsScheme>().filter { it.metaProperties[ACCENT_SCHEME_ID] == id }
    }
}
