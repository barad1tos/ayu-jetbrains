package dev.ayuislands.studio.session

import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.projectview.RootPathBaseline
import dev.ayuislands.projectview.RootPathMetadata
import dev.ayuislands.projectview.RootPathReading
import dev.ayuislands.projectview.RootPathWrite
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.persistence.PortableReceipt
import dev.ayuislands.studio.session.StudioNativeEvidence.fields
import dev.ayuislands.studio.session.StudioNativeEvidence.readProcess
import dev.ayuislands.studio.session.StudioNativeEvidence.readValue
import dev.ayuislands.studio.session.StudioNativeEvidence.record

internal data class StudioRootPathState(
    val origin: StudioProcess,
    val before: RootPathReading,
    val beforeMetadata: RootPathMetadata,
    val plannedWrite: RootPathWrite?,
    val plannedMetadata: RootPathMetadata,
)

/** Reads and writes the existing Workspace Registry evidence without resolving a live Registry value. */
internal object StudioRootPathReceipt {
    private const val KEY = ProjectViewScrollbarManager.SHOW_URL_KEY
    private val field = WorkspaceNativeField.ROOT_PATH.name
    private val observationKeys = setOf("raw", "shown", "changed")
    private val leaseKeys = setOf("registry", "leaseActive", "leaseShown", "leaseChanged")

    fun encode(
        ownerToken: String,
        state: StudioRootPathState,
    ): PortableReceipt =
        StudioWorkspaceReceipts.create(
            NativeFieldIdentity(KEY, field, ownerToken),
            state.origin,
            lease(observation(state.before), state.beforeMetadata),
            lease(planned(state), state.plannedMetadata),
        )

    /** The expected owner token comes from the prepared transaction, independently of the receipt. */
    fun decode(
        receipt: PortableReceipt,
        expectedOwnerToken: String,
    ): StudioRootPathState {
        val identity = NativeFieldIdentity(KEY, field, expectedOwnerToken)
        require(StudioWorkspaceReceipts.matchesIdentity(receipt, identity)) {
            "Not the prepared Workspace root path receipt"
        }
        val origin = readProcess(receipt.before)
        require(readProcess(receipt.lastWritten) == origin) { "Root path receipt process provenance differs" }
        val before = readLease(readValue(receipt.before))
        val planned = readLease(readValue(receipt.lastWritten))
        val reading = readObservation(fields(before.registry))
        return StudioRootPathState(
            origin,
            reading,
            before.metadata,
            readWrite(planned.registry, reading),
            planned.metadata,
        )
    }

    private fun planned(state: StudioRootPathState): RawValue =
        when (val write = state.plannedWrite) {
            null -> observation(state.before)
            is RootPathWrite.SetVisibility -> record("setVisibility" to RawValue.BooleanValue(write.shown))
            is RootPathWrite.RestoreRaw -> record("setRaw" to RawValue.Text(write.raw))
            RootPathWrite.Reset -> record("reset" to RawValue.BooleanValue(true))
        }

    private fun observation(reading: RootPathReading): RawValue =
        record(
            "raw" to RawValue.Text(reading.raw),
            "shown" to RawValue.BooleanValue(reading.baseline.shown),
            "changed" to RawValue.BooleanValue(reading.baseline.changed),
        )

    private fun lease(
        registry: RawValue,
        metadata: RootPathMetadata,
    ): RawValue =
        record(
            "registry" to registry,
            "leaseActive" to RawValue.BooleanValue(metadata.active),
            "leaseShown" to RawValue.BooleanValue(metadata.shown),
            "leaseChanged" to RawValue.BooleanValue(metadata.changed),
        )

    private fun readLease(value: RawValue): LeaseEvidence {
        val entries = fields(value)
        require(entries.keys == leaseKeys) { "Invalid root path lease evidence" }
        return LeaseEvidence(
            entries.getValue("registry"),
            RootPathMetadata(
                entries.boolean("leaseActive"),
                entries.boolean("leaseShown"),
                entries.boolean("leaseChanged"),
            ),
        )
    }

    private fun readObservation(entries: Map<String, RawValue>): RootPathReading {
        require(entries.keys == observationKeys) { "Invalid Registry observation" }
        return RootPathReading(
            entries.text("raw"),
            RootPathBaseline(entries.boolean("shown"), entries.boolean("changed")),
        )
    }

    private fun readWrite(
        value: RawValue,
        before: RootPathReading,
    ): RootPathWrite? {
        val entries = fields(value)
        return when (entries.keys) {
            observationKeys -> {
                require(readObservation(entries) == before) { "Root path receipt changes an unmodified Registry value" }
                null
            }
            setOf("setVisibility") -> RootPathWrite.SetVisibility(entries.boolean("setVisibility"))
            setOf("setRaw") -> RootPathWrite.RestoreRaw(entries.text("setRaw"))
            setOf("reset") -> {
                require(entries.boolean("reset")) { "Invalid Registry reset intent" }
                RootPathWrite.Reset
            }
            else -> throw IllegalArgumentException("Unknown Registry write intent")
        }
    }

    private fun Map<String, RawValue>.boolean(key: String): Boolean =
        requireNotNull(this[key] as? RawValue.BooleanValue).value

    private fun Map<String, RawValue>.text(key: String): String = requireNotNull(this[key] as? RawValue.Text).value

    private data class LeaseEvidence(
        val registry: RawValue,
        val metadata: RootPathMetadata,
    )
}
