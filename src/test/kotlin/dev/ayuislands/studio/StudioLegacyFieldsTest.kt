package dev.ayuislands.studio

import com.intellij.openapi.util.JDOMUtil
import com.intellij.util.xmlb.XmlSerializer
import dev.ayuislands.settings.AyuIslandsState
import dev.ayuislands.settings.mappings.AccentMappingsState
import dev.ayuislands.studio.model.FieldOrigin
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.LegacyValueType
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SourcePresence
import dev.ayuislands.studio.model.StudioBytes
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFieldCatalog
import dev.ayuislands.studio.model.StudioFieldDefinition
import dev.ayuislands.studio.persistence.StudioLegacyFields
import dev.ayuislands.syntax.SyntaxIntensityBaseState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class StudioLegacyFieldsTest {
    @Test
    fun `legacy capture keeps source defaults distinct from source presence`() {
        val settings = AyuIslandsState().apply { lightAccent = "#AABBCC" }
        val key = LegacyFieldKey(LegacyStore.MAPPINGS, "languageFallbackAccent")
        val fallbackOrigin = FieldOrigin(SourcePresence.NULL, StudioBytes(byteArrayOf(32, 9)))
        val accentKey = LegacyFieldKey(LegacyStore.SETTINGS, "lightAccent")
        val accentOrigin = FieldOrigin(SourcePresence.VALUE, StudioBytes(byteArrayOf(35, 65)))
        val origins = mapOf(key to fallbackOrigin, accentKey to accentOrigin)
        val records =
            StudioLegacyFields
                .capture(settings, SyntaxIntensityBaseState(), AccentMappingsState(), origins)
                .records

        val counts = mapOf(LegacyStore.SETTINGS to 177, LegacyStore.SYNTAX to 10, LegacyStore.MAPPINGS to 10)
        assertEquals(counts, records.groupingBy { it.key.source }.eachCount())
        assertEquals(StudioField(key, RawValue.Null, fallbackOrigin), records.single { it.key == key })
        val accent = records.single { it.key == accentKey }
        assertEquals(StudioField(accentKey, RawValue.Text("#AABBCC"), accentOrigin), accent)
        with(records.single { it.key.name == "waveformLoopSeconds" }) {
            assertEquals(RawValue.FloatBits(settings.waveformLoopSeconds.toRawBits()), value)
            assertEquals(FieldOrigin(SourcePresence.ABSENT), origin)
        }
    }

    @Test
    fun `all legacy collections keep their XML options and raw entries through reload and capture`() {
        val captured =
            StudioLegacyFields.capture(
                reloadCollections<AyuIslandsState>(LegacyStore.SETTINGS),
                reloadCollections<SyntaxIntensityBaseState>(LegacyStore.SYNTAX),
                reloadCollections<AccentMappingsState>(LegacyStore.MAPPINGS),
                origins = emptyMap(),
            )
        val values = captured.records.associate { with(it) { key.name to value } }
        val maps = values.filterValues { it is RawValue.OrderedMap }
        val sets = values.filterValues { it is RawValue.OrderedSet }
        assertEquals(12, maps.size)
        assertEquals(4, sets.size)
        for (name in maps.keys) {
            val entries = assertIs<RawValue.OrderedMap>(maps.getValue(name)).entries
            val expected = mapOf("Mixed" to RawValue.Text("  $name  "), "mixed" to RawValue.Text(""))
            assertEquals(expected, entries.associate { with(it) { key to value } }, name)
        }
        for (name in sets.keys) {
            val members = assertIs<RawValue.OrderedSet>(sets.getValue(name)).values
            assertEquals(setOf(name, "Unknown Font"), members.toSet(), name)
        }
    }

    @Test
    fun `captured maps sets and floats survive later source edits`() {
        val settings = AyuIslandsState().apply { forceOverrides.addAll(listOf("z", "a")) }
        val syntax = SyntaxIntensityBaseState().apply { customOverrides.putAll(mapOf("z" to "  raw  ", "a" to "")) }
        val mappings = AccentMappingsState().apply { dominanceThreshold = -0.0f }
        val overrideOrder = syntax.customOverrides.keys.toList()
        val forceOrder = settings.forceOverrides.toList()

        val captured = StudioLegacyFields.capture(settings, syntax, mappings, origins = emptyMap())
        settings.forceOverrides.clear()
        syntax.customOverrides.clear()
        mappings.dominanceThreshold = 0.0f

        val values = captured.records.associate { with(it) { key.name to value } }
        val overrides = assertIs<RawValue.OrderedMap>(values.getValue("customOverrides"))
        assertEquals(overrideOrder, overrides.entries.map { it.key })
        val expected = mapOf("z" to RawValue.Text("  raw  "), "a" to RawValue.Text(""))
        assertEquals(expected, overrides.entries.associate { with(it) { key to value } })
        assertEquals(forceOrder, assertIs<RawValue.OrderedSet>(values.getValue("forceOverrides")).values)
        assertEquals(RawValue.FloatBits((-0.0f).toRawBits()), values.getValue("dominanceThreshold"))
    }

    private inline fun <reified T : Any> reloadCollections(store: LegacyStore): T {
        val options =
            StudioFieldCatalog.fields
                .filter { it.source == store }
                .joinToString("") { it.collectionOption() }
        val state = XmlSerializer.deserialize(JDOMUtil.load("<component>$options</component>"), T::class.java)
        val saved = JDOMUtil.writeElement(XmlSerializer.serialize(state))
        val reloaded = XmlSerializer.deserialize(JDOMUtil.load(saved), T::class.java)
        assertEquals(saved, JDOMUtil.writeElement(XmlSerializer.serialize(reloaded)), store.name)
        return reloaded
    }
}

private fun StudioFieldDefinition.collectionOption(): String {
    val content =
        when (type) {
            LegacyValueType.STRING_SET -> "<set><option value='$name'/><option value='Unknown Font'/></set>"
            LegacyValueType.STRING_MAP ->
                "<map><entry key='Mixed' value='  $name  '/><entry key='mixed' value=''/></map>"
            else -> return ""
        }
    return "<option name='$xmlName'>$content</option>"
}
