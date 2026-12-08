package dev.ayuislands.studio.persistence

import com.intellij.openapi.diagnostic.logger
import dev.ayuislands.accent.rethrowIfCancelled
import dev.ayuislands.font.discoverInstalledFontFamilies
import dev.ayuislands.font.readJvmFontFamilies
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

/** Updates the font inventory through the shared application writer. */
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
    ): Submission<StudioDocument> = updateInventory { it.withFontRecord(family, encodedFiles) }

    suspend fun seedDiscoveredFonts(): Submission<StudioDocument> =
        updateInventory { document ->
            val settings = checkNotNull(StudioLegacyProjection.project(document, StudioTarget.Global)).settings
            if (settings.installedFontsSeeded) return@updateInventory document
            val families =
                discoverInstalledFontFamilies(
                    observeInstalledFamilies(),
                    settings.installedFonts,
                    settings.explicitlyUninstalledFonts,
                )
            document.recordFontDiscovery(families)
        }

    private suspend fun updateInventory(update: (StudioDocument) -> StudioDocument): Submission<StudioDocument> =
        queue.withLock {
            withContext(ioDispatcher) {
                val loaded = metadata.load()
                if (loaded !is StoreLoad.Ready) return@withContext checkNotNull(blockedSubmission(loaded))
                val before = loaded.document
                val updated = update(before)
                if (updated == before) return@withContext Submission.Admitted(before)
                val header = before.header.copy(revision = before.header.revision + 1, transactionId = transactionId())
                metadata.write(before.header.revision, updated.copy(header = header), StudioTarget.Global)
            }
        }
}

private val LOG = logger<StudioFontInventoryStore>()

private fun observeInstalledFamilies(): Set<String> =
    try {
        readJvmFontFamilies().toHashSet()
    } catch (failure: RuntimeException) {
        failure.rethrowIfCancelled()
        LOG.warn("Could not read installed fonts during Studio startup", failure)
        emptySet()
    }

private fun StudioDocument.recordFontDiscovery(families: List<String>): StudioDocument {
    val resources = auxiliary.resources
    val records =
        resources.records.map { field ->
            when (field.key.name) {
                "installedFonts" -> {
                    val installed = field.value as RawValue.OrderedSet
                    field.withValue(installed.copy(values = StudioList(installed.values + families)))
                }
                "installedFontsSeeded" -> field.withValue(RawValue.BooleanValue(true))
                else -> field
            }
        }
    return copy(auxiliary = auxiliary.copy(resources = resources.copy(records = StudioList(records))))
}

internal fun StudioDocument.removeInstalledFont(family: String): StudioDocument = withFontRecord(family, null)

private fun StudioDocument.withFontRecord(
    family: String,
    encodedFiles: String?,
): StudioDocument {
    val resources = auxiliary.resources.withFontRecord(family, encodedFiles)
    return copy(auxiliary = auxiliary.copy(resources = resources))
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
    return withValue(updated)
}

private fun StudioField.withValue(updated: RawValue): StudioField =
    if (updated == value) this else copy(value = updated, origin = FieldOrigin(SourcePresence.VALUE))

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
