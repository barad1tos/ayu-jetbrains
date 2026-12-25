package dev.ayuislands.studio.session

import dev.ayuislands.projectview.RootPathMetadata
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioRuntimeState
import dev.ayuislands.studio.persistence.DecodeResult
import dev.ayuislands.studio.persistence.PendingJournal
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.persistence.StudioStateCodec

private val leaseActive = LegacyFieldKey(LegacyStore.SETTINGS, "hasRootPathLease")
private val baselineShown = LegacyFieldKey(LegacyStore.SETTINGS, "wasRootPathShown")
private val baselineChanged = LegacyFieldKey(LegacyStore.SETTINGS, "wasRootPathChanged")

/** Commit can replace the journal's candidate before publishing the state. The base stays unchanged. */
internal fun PendingJournal.rootPathBaseline(receipts: List<PortableReceipt>): RootPathMetadata? {
    if (receipts.none { it.identity.field == WorkspaceNativeField.ROOT_PATH.name }) return null
    val previous = base ?: return null
    val decoded = StudioStateCodec.decode(previous.toByteArray()) as? DecodeResult.Ready ?: return null
    return decoded.document.runtime.rootPathMetadata()
}

internal fun StudioRuntimeState.rootPathMetadata(): RootPathMetadata {
    val fields = legacy.records.associateBy { it.key }

    fun read(key: LegacyFieldKey): Boolean = (fields.getValue(key).value as RawValue.BooleanValue).value
    return RootPathMetadata(read(leaseActive), read(baselineShown), read(baselineChanged))
}

internal fun StudioRuntimeState.withRootPathMetadata(metadata: RootPathMetadata): StudioRuntimeState {
    val updates =
        mapOf(
            leaseActive to metadata.active,
            baselineShown to metadata.shown,
            baselineChanged to metadata.changed,
        )
    val records =
        legacy.records.map { field ->
            updates[field.key]?.let { field.copy(value = RawValue.BooleanValue(it)) } ?: field
        }
    return copy(legacy = legacy.copy(records = StudioList(records)))
}
