package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.model.FieldOrigin
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SourcePresence
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.session.Submission
import dev.ayuislands.studio.session.blockedSubmission
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Records the result of an explicit font installation on the shared application writer. */
internal class StudioFontInventoryStore(
    store: StudioAppearanceStore,
    private val queue: Mutex,
    private val ioDispatcher: CoroutineDispatcher,
    private val transactionId: () -> String,
) {
    private val metadata = StudioMetadataPublisher(store)

    suspend fun recordInstalled(
        family: String,
        encodedFiles: String,
    ): Submission<StudioDocument> = update(family, encodedFiles)

    suspend fun recordRemoved(family: String): Submission<StudioDocument> = update(family, null)

    private suspend fun update(
        family: String,
        encodedFiles: String?,
    ): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = metadata.load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                val before = loaded.document
                val resources = before.auxiliary.resources.withFontRecord(family, encodedFiles)
                if (resources == before.auxiliary.resources) return@withContext Submission.Admitted(before)
                val header = before.header.copy(revision = before.header.revision + 1, transactionId = transactionId())
                val candidate = before.copy(header = header, auxiliary = before.auxiliary.copy(resources = resources))
                metadata.write(before.header.revision, candidate, StudioTarget.Global)
            }
        }
}

private fun StudioFields.withFontRecord(
    family: String,
    encodedFiles: String?,
): StudioFields = copy(records = StudioList(records.map { it.withFontRecord(family, encodedFiles) }))

private fun StudioField.withFontRecord(
    family: String,
    encodedFiles: String?,
): StudioField {
    val updated =
        when (key.name) {
            "installedFonts" -> (value as RawValue.OrderedSet).withFamily(family, present = encodedFiles != null)
            "installedFontFiles" -> (value as RawValue.OrderedMap).withFileRecord(family, encodedFiles)
            "explicitlyUninstalledFonts" ->
                (value as RawValue.OrderedSet).withFamily(family, present = encodedFiles == null)
            else -> return this
        }
    return if (updated == value) this else copy(value = updated, origin = FieldOrigin(SourcePresence.VALUE))
}

private fun RawValue.OrderedSet.withFamily(
    family: String,
    present: Boolean,
): RawValue.OrderedSet = copy(values = StudioList(if (present) (values + family).distinct() else values - family))

private fun RawValue.OrderedMap.withFileRecord(
    family: String,
    encodedFiles: String?,
): RawValue.OrderedMap {
    val files = entries.associateTo(linkedMapOf()) { it.key to it.value }
    if (encodedFiles == null) files.remove(family) else files[family] = RawValue.Text(encodedFiles)
    return RawValue.OrderedMap(StudioList(files.map { (key, value) -> RawValue.Entry(key, value) }))
}
