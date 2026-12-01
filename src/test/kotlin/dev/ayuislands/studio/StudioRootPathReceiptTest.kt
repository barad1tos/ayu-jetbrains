package dev.ayuislands.studio

import dev.ayuislands.projectview.ProjectViewScrollbarManager
import dev.ayuislands.projectview.RootPathBaseline
import dev.ayuislands.projectview.RootPathMetadata
import dev.ayuislands.projectview.RootPathReading
import dev.ayuislands.projectview.RootPathWrite
import dev.ayuislands.studio.model.EffectOwner
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioProcess
import dev.ayuislands.studio.persistence.NativeFieldIdentity
import dev.ayuislands.studio.session.StudioNativeEvidence.envelope
import dev.ayuislands.studio.session.StudioNativeEvidence.readValue
import dev.ayuislands.studio.session.StudioNativeEvidence.record
import dev.ayuislands.studio.session.StudioRootPathReceipt
import dev.ayuislands.studio.session.StudioRootPathState
import dev.ayuislands.studio.session.StudioWorkspaceReceipts
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StudioRootPathReceiptTest {
    private val origin = StudioProcess(17, Instant.ofEpochSecond(20))
    private val before = RootPathReading("TRUE", RootPathBaseline(shown = true, changed = true))
    private val beforeMetadata = RootPathMetadata(active = true, shown = true, changed = true)
    private val plannedMetadata = RootPathMetadata(active = false, shown = false, changed = false)
    private val token = "workspace/transaction/scrollbars"
    private val identity = NativeFieldIdentity(ProjectViewScrollbarManager.SHOW_URL_KEY, "ROOT_PATH", token)
    private val originalReading =
        record(
            "raw" to RawValue.Text("TRUE"),
            "shown" to RawValue.BooleanValue(true),
            "changed" to RawValue.BooleanValue(true),
        )

    @Test
    fun `existing root path receipts preserve their exact raw baseline and reset intent`() {
        val expected = StudioRootPathState(origin, before, beforeMetadata, RootPathWrite.Reset, plannedMetadata)
        val legacy = receipt(record("reset" to RawValue.BooleanValue(true)))

        assertEquals(expected, StudioRootPathReceipt.decode(legacy, token))
        assertEquals(legacy, StudioRootPathReceipt.encode(token, expected))
    }

    @Test
    fun `root path evidence distinguishes metadata only from boolean and raw writes`() {
        val samples =
            listOf(
                null to originalReading,
                RootPathWrite.SetVisibility(false) to record("setVisibility" to RawValue.BooleanValue(false)),
                RootPathWrite.RestoreRaw("FaLsE") to record("setRaw" to RawValue.Text("FaLsE")),
            )
        for ((write, native) in samples) {
            val legacy = receipt(native)
            val expected = StudioRootPathState(origin, before, beforeMetadata, write, plannedMetadata)
            assertEquals(expected, StudioRootPathReceipt.decode(legacy, token))
            assertEquals(legacy, StudioRootPathReceipt.encode(token, expected))
        }
    }

    @Test
    fun `recovery refuses a receipt for a foreign owner key or process`() {
        val legacy = receipt(originalReading)
        val foreignReceipts =
            listOf(
                legacy.copy(owner = EffectOwner.ACCENT),
                legacy.copy(identity = identity.copy(resource = "another.registry.key")),
                legacy.copy(identity = identity.copy(field = "PROJECT_RENDERER")),
                legacy.copy(lastWritten = envelope(StudioProcess(25, Instant.EPOCH), planned(originalReading))),
            )
        for (foreign in foreignReceipts) {
            assertFailsWith<IllegalArgumentException> { StudioRootPathReceipt.decode(foreign, token) }
        }
    }

    @Test
    fun `recovery refuses a receipt with a changed owner token or ID`() {
        val legacy = receipt(originalReading)
        val other =
            StudioWorkspaceReceipts.create(
                identity.copy(ownerToken = "workspace/other"),
                origin,
                readValue(legacy.before),
                readValue(legacy.lastWritten),
            )
        val mismatches = listOf(legacy.copy(identity = other.identity), legacy.copy(id = "other-id"), other)
        for (mismatch in mismatches) {
            assertFailsWith<IllegalArgumentException> { StudioRootPathReceipt.decode(mismatch, token) }
        }
    }

    @Test
    fun `ambiguous default or changed no-op evidence cannot authorize a restore`() {
        val changedNoOp =
            record(
                "raw" to RawValue.Text("true"),
                "shown" to RawValue.BooleanValue(true),
                "changed" to RawValue.BooleanValue(true),
            )
        for (invalid in listOf(record("reset" to RawValue.BooleanValue(false)), changedNoOp)) {
            assertFailsWith<IllegalArgumentException> { StudioRootPathReceipt.decode(receipt(invalid), token) }
        }
    }

    private fun receipt(native: RawValue) =
        StudioWorkspaceReceipts.create(
            identity,
            origin,
            record(
                "registry" to originalReading,
                "leaseActive" to RawValue.BooleanValue(true),
                "leaseShown" to RawValue.BooleanValue(true),
                "leaseChanged" to RawValue.BooleanValue(true),
            ),
            planned(native),
        )

    private fun planned(native: RawValue): RawValue =
        record(
            "registry" to native,
            "leaseActive" to RawValue.BooleanValue(false),
            "leaseShown" to RawValue.BooleanValue(false),
            "leaseChanged" to RawValue.BooleanValue(false),
        )
}
