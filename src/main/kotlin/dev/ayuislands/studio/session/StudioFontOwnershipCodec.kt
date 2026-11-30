package dev.ayuislands.studio.session

import dev.ayuislands.font.FontOwnershipCodec
import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontOwnershipStatus
import dev.ayuislands.font.FontSnapshot
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.persistence.NativeValue
import dev.ayuislands.studio.persistence.StudioValueXml
import dev.ayuislands.studio.persistence.StudioXml
import dev.ayuislands.studio.persistence.StudioXmlNode
import java.nio.charset.CharacterCodingException
import javax.xml.stream.XMLStreamException

/** Retains exact native baselines alongside existing legacy Font records. */
internal object StudioFontOwnershipCodec {
    private const val ROOT = "studio-font-ownership"
    private const val SCHEMA = "1"

    fun encode(record: FontOwnershipRecord): String =
        StudioXml
            .write(
                StudioXmlNode(
                    ROOT,
                    mapOf("schema" to SCHEMA, "status" to record.status.name),
                    listOf(snapshot("baseline", record.baseline), snapshot("applied", record.applied)),
                ),
            ).decodeToString()

    fun decode(encoded: String): FontOwnershipRecord? =
        try {
            val root = StudioXml.parse(encoded.encodeToByteArray())
            when (root.name) {
                "font-ownership" -> FontOwnershipCodec.decode(encoded)
                ROOT -> read(root)
                else -> null
            }
        } catch (_: XMLStreamException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: NoSuchElementException) {
            null
        } catch (_: CharacterCodingException) {
            null
        }

    fun matches(
        first: FontOwnershipRecord,
        second: FontOwnershipRecord,
    ): Boolean =
        first.status == second.status &&
            snapshotValue(first.baseline) == snapshotValue(second.baseline) &&
            snapshotValue(first.applied) == snapshotValue(second.applied)

    private fun read(root: StudioXmlNode): FontOwnershipRecord {
        root.requireShape(setOf("schema", "status"), setOf("baseline", "applied"))
        require(root.attribute("schema") == SCHEMA) { "Unsupported managed Font record" }
        return FontOwnershipRecord(
            FontOwnershipStatus.valueOf(root.attribute("status")),
            readSnapshot(root.child("baseline")),
            readSnapshot(root.child("applied")),
        )
    }

    private fun snapshot(
        name: String,
        font: FontSnapshot,
    ): StudioXmlNode = StudioXmlNode(name, children = listOf(StudioValueXml.writeValue(snapshotValue(font))))

    private fun snapshotValue(font: FontSnapshot): RawValue =
        when (font) {
            FontSnapshot.Inherited -> RawValue.Null
            is FontSnapshot.Explicit -> StudioFontValueCodec.encode(font.preferences).value
        }

    private fun readSnapshot(snapshot: StudioXmlNode): FontSnapshot {
        val node = snapshot.requireShape(childNames = setOf("value")).child("value")
        return when (val value = StudioValueXml.readValue(node)) {
            RawValue.Null -> FontSnapshot.Inherited
            else -> FontSnapshot.Explicit(StudioFontValueCodec.decode(NativeValue.Present(value)))
        }
    }
}
