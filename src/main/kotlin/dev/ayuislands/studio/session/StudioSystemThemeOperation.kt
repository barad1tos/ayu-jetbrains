package dev.ayuislands.studio.session

import dev.ayuislands.AyuTheme
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.model.StudioProcessRelation
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.PreparedToken
import dev.ayuislands.studio.persistence.RestoreStatus
import dev.ayuislands.studio.persistence.StudioReceiptPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Retains the exact theme and Swing LAF identities through Apply and its rollback. */
internal class StudioSystemThemeOperation(
    private val nativeDispatcher: CoroutineDispatcher,
    private val host: StudioThemeHost,
    private val before: StudioThemeState,
    private val requested: AyuTheme,
    private var receipt: PortableReceipt,
) : StudioOwnerOperation {
    private var written: StudioThemeState? = null
    private var restored: StudioThemeState? = null

    override val receipts: List<PortableReceipt>
        get() = listOf(receipt)

    suspend fun qualifies(): Boolean = withContext(nativeDispatcher) { host.observe().matchesTheme(written ?: before) }

    override suspend fun apply(writes: StudioNativeWrite): Boolean =
        writes.execute(nativeDispatcher) {
            val current = host.observe()
            check(
                current.matchesTheme(before) && current.scheme === before.scheme,
            ) { "Native appearance changed before Apply" }
            check(requested in host.installed()) { "Requested native theme is no longer installed" }
            try {
                host.switchTo(requested)
            } finally {
                val observed = host.observe()
                if (observed.theme == requested) {
                    written = observed
                    receipt = receipt.copy(status = RestoreStatus.OWNED)
                }
            }
            val applied = checkNotNull(written) { "Platform did not select the requested theme" }
            check(applied.scheme === before.scheme) { "Platform replaced the editor scheme during Follow System" }
        }

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            if (StudioReceiptPolicy.isTerminal(receipt)) return@withContext RestoreContinuation.COMPLETE
            if (receipt.isBlockedBy(blocked)) return@withContext RestoreContinuation.PENDING
            val current = host.observe()
            val owned = restored ?: written
            val status =
                when {
                    owned == null -> unwrittenStatus(current)
                    current.matchesTheme(owned) -> restoreOwned(current)
                    else -> RestoreStatus.FOREIGN
                }
            receipt = receipt.copy(status = status)
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    private fun restoreOwned(current: StudioThemeState): RestoreStatus {
        val original = checkNotNull(before.theme)
        if (original !in host.installed()) return RestoreStatus.UNAVAILABLE
        try {
            host.switchTo(original)
        } finally {
            restored = host.observe().takeIf { it.theme == original }
        }
        val observed = restored ?: return RestoreStatus.UNAVAILABLE
        check(observed.scheme === current.scheme) { "Platform replaced the editor scheme during theme rollback" }
        return RestoreStatus.RESTORED
    }

    private fun unwrittenStatus(current: StudioThemeState): RestoreStatus =
        when {
            current.matchesTheme(before) -> RestoreStatus.RESTORED
            current.theme == requested -> RestoreStatus.UNAVAILABLE
            else -> RestoreStatus.FOREIGN
        }
}

internal class StudioSystemThemeRecovery private constructor(
    private val nativeDispatcher: CoroutineDispatcher,
    private val host: StudioThemeHost,
    private val evidence: StudioSystemThemeReceipt,
    private var receipt: PortableReceipt,
) : StudioOwnerOperation {
    override val receipts: List<PortableReceipt>
        get() = listOf(receipt)

    override suspend fun apply(writes: StudioNativeWrite): Boolean = error("Cannot reapply a recovered native theme")

    override suspend fun restore(blocked: List<PortableReceipt>): RestoreContinuation =
        withContext(nativeDispatcher) {
            if (StudioReceiptPolicy.isTerminal(receipt)) return@withContext RestoreContinuation.COMPLETE
            if (receipt.isBlockedBy(blocked)) return@withContext RestoreContinuation.PENDING
            receipt = receipt.copy(status = restoreSelection())
            RestoreContinuation.COMPLETE
        }

    override suspend fun accept() = Unit

    private fun restoreSelection(): RestoreStatus {
        val current = host.observe()
        val selected = current.theme ?: return RestoreStatus.FOREIGN
        if (selected.id != evidence.beforeId && selected.id != evidence.requestedId) return RestoreStatus.FOREIGN
        val installed = host.installed()
        val currentIdentity = installed.singleOrNull { it.id == selected.id } ?: return RestoreStatus.UNAVAILABLE
        if (currentIdentity != selected) return RestoreStatus.FOREIGN
        val original = installed.singleOrNull { it.id == evidence.beforeId } ?: return RestoreStatus.UNAVAILABLE
        if (original == selected) return RestoreStatus.RESTORED
        host.switchTo(original)
        val observed = host.observe()
        check(observed.scheme === current.scheme) { "Platform replaced the editor scheme during theme recovery" }
        return if (observed.theme == original) RestoreStatus.RESTORED else RestoreStatus.UNAVAILABLE
    }

    companion object {
        fun reattach(
            token: PreparedToken,
            receipts: List<PortableReceipt>,
            nativeDispatcher: CoroutineDispatcher,
            host: StudioThemeHost,
            currentProcess: StudioProcess?,
        ): StudioOwnerOperation? {
            val receipt = receipts.singleOrNull() ?: return null
            val evidence = StudioSystemThemeReceipt.decode(token.transactionId, receipt)
            if (!StudioReceiptPolicy.isTerminal(receipt) &&
                StudioProcessPolicy.compare(evidence.process, currentProcess) != StudioProcessRelation.DIFFERENT
            ) {
                return null
            }
            return StudioSystemThemeRecovery(nativeDispatcher, host, evidence, receipt)
        }
    }
}

internal data class StudioSystemThemeReceipt(
    val process: StudioProcess,
    val beforeId: String,
    val requestedId: String,
) {
    companion object {
        private const val RESOURCE = "ide/theme"
        private const val FIELD = "selection"

        fun capture(
            transaction: String,
            process: StudioProcess,
            beforeId: String,
            requestedId: String,
        ): PortableReceipt {
            require(beforeId.isNotBlank() && requestedId.isNotBlank() && beforeId != requestedId)
            return PortableReceipt(
                "$transaction/$RESOURCE/$FIELD",
                EffectOwner.SYSTEM,
                NativeFieldIdentity(RESOURCE, FIELD, transaction),
                StudioNativeEvidence.envelope(process, RawValue.Text(beforeId)),
                StudioNativeEvidence.envelope(process, RawValue.Text(requestedId)),
                RestoreStatus.PENDING,
            )
        }

        fun decode(
            transaction: String,
            receipt: PortableReceipt,
        ): StudioSystemThemeReceipt {
            require(
                receipt.owner == EffectOwner.SYSTEM &&
                    receipt.identity == NativeFieldIdentity(RESOURCE, FIELD, transaction),
            )
            require(receipt.id == "$transaction/$RESOURCE/$FIELD")
            val process = StudioNativeEvidence.readProcess(receipt.before)
            require(process == StudioNativeEvidence.readProcess(receipt.lastWritten))
            val before = readThemeId(receipt.before)
            val requested = readThemeId(receipt.lastWritten)
            require(before != requested)
            return StudioSystemThemeReceipt(process, before, requested)
        }

        private fun readThemeId(value: NativeValue): String =
            requireNotNull(
                StudioNativeEvidence.readValue(value) as? RawValue.Text,
            ).value.also { require(it.isNotBlank()) }
    }
}

private fun StudioThemeState.matchesTheme(other: StudioThemeState): Boolean =
    theme == other.theme && lookAndFeel === other.lookAndFeel

private fun PortableReceipt.isBlockedBy(receipts: List<PortableReceipt>): Boolean =
    receipts.any {
        it.identity.resource == identity.resource &&
            it.identity.field == identity.field &&
            !StudioReceiptPolicy.isTerminal(it)
    }
