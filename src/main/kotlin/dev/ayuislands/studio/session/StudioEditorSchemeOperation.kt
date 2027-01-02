package dev.ayuislands.studio.session

import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.impl.AbstractColorsScheme
import com.intellij.openapi.options.SchemeState
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import dev.ayuislands.theme.EditorSchemeChange
import dev.ayuislands.theme.EditorSchemeOverrides.PreparedOverride
import dev.ayuislands.theme.EditorSchemeOverrides.Recovery
import dev.ayuislands.theme.OverrideWriteResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.CoroutineContext

internal data class StudioEditorSchemeTargets(
    val active: EditorColorsScheme?,
    val registered: StudioList<EditorColorsScheme>,
)

internal class StudioEditorSchemes(
    val observe: () -> StudioEditorSchemeTargets,
    ioDispatcher: CoroutineDispatcher,
    val files: StudioEditorSchemeFiles = StudioEditorSchemeFiles.ide(ioDispatcher),
)

internal class RegisteredSchemePreparation(
    val registered: (AbstractColorsScheme) -> List<PreparedOverride>,
    val active: ((AbstractColorsScheme) -> List<PreparedOverride>)? = null,
)

/** Applies and recovers native editor cells owned by a Studio effect. */
internal class StudioEditorSchemeOperation private constructor(
    private val group: StudioEditorSchemeReceipts.Group,
    private val nativeContext: CoroutineContext,
    private val editor: StudioEditorSchemes,
    private val live: Live?,
) : StudioOwnerOperation {
    private data class Live(
        val scheme: AbstractColorsScheme,
        val writes: List<PreparedOverride>,
        val requiresActive: Boolean,
    )

    private var identityReceipt = group.identity
    private val fields = group.fields.toMutableList()
    private var cleanup: AbstractColorsScheme? = null

    override val receipts: List<PortableReceipt>
        get() = StudioList(listOf(identityReceipt) + fields.map { it.receipt })

    suspend fun qualifies(): Boolean =
        withContext(nativeContext) {
            isQualified(prepared(), editor.observe())
        }

    override suspend fun applyPrerequisite(writes: StudioNativeWrite): Boolean {
        if (group.enrolledByApply) {
            val target = prepared().scheme
            val metadataKey = group.domain.metadataKey
            val recorded =
                writes.execute(nativeContext) {
                    check(target.metaProperties[metadataKey] == null) {
                        "The ${group.domain.owner} scheme was already enrolled"
                    }
                    target.metaProperties.setProperty(metadataKey, group.schemeId)
                }
            if (!recorded) return false
            saveScheme(target, emptyMap())
        }
        identityReceipt = identityReceipt.copy(status = RestoreStatus.OWNED)
        return true
    }

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        withContext(nativeContext) {
            val capture = prepared()
            var changed = false
            try {
                for (index in fields.indices) {
                    val written =
                        writes.execute(nativeContext) {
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
        val write = capture.writes[index]
        val result = write.apply()
        check(result != OverrideWriteResult.SKIPPED) {
            "The prepared ${group.domain.owner} editor cell changed: ${record.metadataKey}"
        }
        check(write.isApplied(capture.scheme)) {
            "The ${group.domain.owner} editor write did not settle: ${record.metadataKey}"
        }
        settle(index, RestoreStatus.OWNED)
    }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeContext) {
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
                target != null -> {
                    val saved =
                        if (live == null && target.original != null) {
                            editor.files.find(group.domain, group.schemeId).singleOrNull()
                                ?: return@withContext RestoreContinuation.PENDING
                        } else {
                            null
                        }
                    restoreFields(target, saved)
                }
            }
            if (fields.all { StudioReceiptPolicy.isTerminal(it.receipt) }) {
                RestoreContinuation.REQUIRED
            } else {
                RestoreContinuation.PENDING
            }
        }

    override suspend fun accept() = Unit

    private suspend fun restoreFields(
        target: AbstractColorsScheme,
        saved: Recovery.SavedScheme?,
    ) {
        val expected = mutableMapOf<Recovery.Record, Recovery.Cell>()
        val settled = mutableMapOf<Int, RestoreStatus>()
        var changed = false
        try {
            for (index in fields.indices.reversed()) {
                val (receipt, record) = fields[index]
                if (StudioReceiptPolicy.isTerminal(receipt)) continue
                if (resolve(editor.observe()) !== target) return
                val before = Recovery.observe(target, record)
                val prepared = live?.writes?.get(index)
                val status = prepared?.restore(target) ?: Recovery.restore(target, record, saved = saved)
                val after = Recovery.observe(target, record)
                when (status) {
                    Recovery.Status.RESTORED -> {
                        // An omitted value must still resolve to the recorded baseline after saving.
                        expected[record] = record.before
                        settled[index] = RestoreStatus.RESTORED
                        changed = changed || prepared?.changesLiveAttributes == true
                    }

                    Recovery.Status.FOREIGN -> {
                        expected[record] = after
                        settled[index] = RestoreStatus.FOREIGN
                    }

                    Recovery.Status.OWNED -> error("The ${group.domain.owner} editor restore did not settle")
                }
                changed = changed || before != after
            }
            if (expected.isNotEmpty()) {
                saveScheme(target, expected)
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
        val saved = editor.files.find(group.domain, group.schemeId)
        val metadataKey = group.domain.metadataKey
        val registered = editor.observe()
        val enrolled = target?.takeIf { saved.size <= 1 && resolve(registered) === it }
        if (cleanup == null && enrolled != null) {
            enrolled.metaProperties.remove(metadataKey)
            cleanup = enrolled
        }
        val ownedTarget =
            cleanup
                ?: return saved.isEmpty() && registered.matches(group.domain, group.schemeId).isEmpty()
        if (registered.registered.none { it === ownedTarget } || ownedTarget.metaProperties[metadataKey] != null) {
            return false
        }
        ownedTarget.setSaveNeeded(true)
        editor.files.save()
        check(editor.files.find(group.domain, group.schemeId).isEmpty()) {
            "Could not confirm saved ${group.domain.owner} scheme identity removal"
        }
        cleanup = null
        return true
    }

    private suspend fun saveScheme(
        target: AbstractColorsScheme,
        expected: Map<Recovery.Record, Recovery.Cell>,
    ) {
        withContext(nativeContext) {
            check(resolve(editor.observe()) === target) { "The ${group.domain.owner} scheme changed before saving" }
            target.setSaveNeeded(true)
        }
        editor.files.save()
        val saved = editor.files.find(group.domain, group.schemeId).singleOrNull()
        withContext(nativeContext) {
            check(saved != null && expected.all { saved.matches(target, it.key, it.value) }) {
                "Could not confirm the saved ${group.domain.owner} scheme"
            }
        }
    }

    private fun settle(
        index: Int,
        status: RestoreStatus,
    ) {
        val field = fields[index]
        fields[index] = field.copy(receipt = field.receipt.copy(status = status))
    }

    private fun resolve(targets: StudioEditorSchemeTargets): AbstractColorsScheme? =
        targets
            .matches(group.domain, group.schemeId)
            .singleOrNull()
            ?.takeIf { live == null || live.scheme === it }

    private fun isQualified(
        capture: Live,
        targets: StudioEditorSchemeTargets,
    ): Boolean {
        val scheme = capture.scheme
        if (capture.requiresActive && targets.active !== scheme) return false
        return if (!group.enrolledByApply || identityReceipt.status == RestoreStatus.OWNED) {
            resolve(targets) === scheme
        } else {
            targets.registered.any { it === scheme }
        }
    }

    private fun prepared(): Live = checkNotNull(live) { "Cannot apply during ${group.domain.owner} editor recovery" }

    companion object {
        suspend fun capture(
            domain: StudioEditorSchemeDomain,
            transactionId: String,
            nativeContext: CoroutineContext,
            editor: StudioEditorSchemes,
            prepare: (AbstractColorsScheme) -> List<PreparedOverride>,
        ): StudioEditorSchemeOperation? =
            withContext(nativeContext) {
                val targets = editor.observe()
                val scheme = targets.active as? AbstractColorsScheme ?: return@withContext null
                if (scheme.schemeState == SchemeState.NON_PERSISTENT || targets.registered.none { it === scheme }) {
                    return@withContext null
                }
                val existing = scheme.metaProperties[domain.metadataKey]
                val schemeId = selectId(domain, targets, scheme, existing, transactionId) ?: return@withContext null
                val planned = changedWrites(prepare(scheme))
                if (planned.isEmpty()) return@withContext null
                val group =
                    StudioEditorSchemeReceipts.capture(
                        domain,
                        transactionId,
                        schemeId,
                        enroll = existing == null,
                        records = planned.map { checkNotNull(it.recovery) },
                    )
                val live = Live(scheme, planned, requiresActive = true)
                StudioEditorSchemeOperation(group, nativeContext, editor, live)
            }

        /** An active plan and independent registered releases are captured from the same scheme census. */
        suspend fun captureRegistered(
            domain: StudioEditorSchemeDomain,
            transactionId: String,
            nativeContext: CoroutineContext,
            editor: StudioEditorSchemes,
            preparation: RegisteredSchemePreparation,
        ): List<StudioEditorSchemeOperation> =
            withContext(nativeContext) {
                val targets = editor.observe()
                targets.registered.filterIsInstance<AbstractColorsScheme>().mapNotNull { scheme ->
                    val activePlan = preparation.active?.takeIf { targets.active === scheme }
                    val persistent = scheme.schemeState != SchemeState.NON_PERSISTENT
                    if (activePlan != null && !persistent) return@mapNotNull null
                    val planned = changedWrites((activePlan ?: preparation.registered)(scheme))
                    if (planned.isEmpty()) return@mapNotNull null
                    check(persistent) {
                        "Cannot save a registered ${domain.owner} scheme"
                    }
                    val existing = scheme.metaProperties[domain.metadataKey]
                    val enrollmentId = if (activePlan != null) transactionId else UUID.randomUUID().toString()
                    val candidateId = selectId(domain, targets, scheme, existing, enrollmentId)
                    if (activePlan != null && candidateId == null) return@mapNotNull null
                    val schemeId =
                        checkNotNull(candidateId) {
                            "The registered ${domain.owner} scheme does not have a unique identity"
                        }
                    val group =
                        StudioEditorSchemeReceipts.capture(
                            domain,
                            transactionId,
                            schemeId,
                            enroll = existing == null,
                            records = planned.map { checkNotNull(it.recovery) },
                        )
                    val live = Live(scheme, planned, requiresActive = activePlan != null)
                    StudioEditorSchemeOperation(group, nativeContext, editor, live)
                }
            }

        fun compose(operations: List<StudioEditorSchemeOperation>): StudioOwnerOperation? =
            if (operations.size <= 1) {
                operations.singleOrNull()
            } else {
                StudioOwnerOperations(operations, restoreIndependently = true)
            }

        fun reattachRegistered(
            domain: StudioEditorSchemeDomain,
            transactionId: String,
            receipts: List<PortableReceipt>,
            nativeContext: CoroutineContext,
            editor: StudioEditorSchemes,
        ): StudioOwnerOperation? {
            require(receipts.all { StudioEditorSchemeReceipts.includes(domain, it) }) {
                "Invalid ${domain.owner} scheme receipts"
            }
            val operations =
                receipts.groupBy { it.identity.resource }.values.map { fields ->
                    reattach(domain, transactionId, fields, nativeContext, editor)
                }
            return compose(operations)
        }

        fun reattach(
            domain: StudioEditorSchemeDomain,
            transactionId: String,
            receipts: List<PortableReceipt>,
            nativeContext: CoroutineContext,
            editor: StudioEditorSchemes,
        ): StudioEditorSchemeOperation {
            val group = StudioEditorSchemeReceipts.decode(domain, transactionId, receipts)
            return StudioEditorSchemeOperation(group, nativeContext, editor, live = null)
        }

        private fun changedWrites(prepared: List<PreparedOverride>): List<PreparedOverride> =
            prepared.filter { candidate ->
                candidate.recovery?.run { before != written || candidate.changesLiveAttributes } == true
            }

        private fun selectId(
            domain: StudioEditorSchemeDomain,
            targets: StudioEditorSchemeTargets,
            scheme: AbstractColorsScheme,
            existing: Any?,
            enrollmentId: String,
        ): String? {
            val id = if (existing == null) enrollmentId else existing as? String ?: return null
            val canonical =
                try {
                    UUID.fromString(id).toString()
                } catch (_: IllegalArgumentException) {
                    return null
                }
            if (canonical != id) return null
            val matches = targets.matches(domain, id)
            return id.takeIf { if (existing == null) matches.isEmpty() else matches.singleOrNull() === scheme }
        }

        private fun StudioEditorSchemeTargets.matches(
            domain: StudioEditorSchemeDomain,
            id: String,
        ): List<AbstractColorsScheme> =
            registered.filterIsInstance<AbstractColorsScheme>().filter { it.metaProperties[domain.metadataKey] == id }
    }
}
