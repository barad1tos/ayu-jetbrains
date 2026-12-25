package dev.ayuislands.studio.persistence

import dev.ayuislands.studio.fields.StudioAppearanceFields
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioDocument
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFieldCatalog
import dev.ayuislands.studio.model.StudioTarget
import dev.ayuislands.studio.model.matchesLegacyType
import dev.ayuislands.studio.session.StudioTargets
import java.util.Collections

/** Immutable legacy-shaped reads for one explicitly selected Current and accepted document generation. */
internal class StudioLegacyView(
    val settings: AyuSettingsView,
    val syntax: SyntaxStateView,
    val mappings: AccentMappingsView,
)

/** Pure projection only. Publishing accepted authority remains the outer durable transaction's responsibility. */
internal object StudioLegacyProjection {
    fun project(
        document: StudioDocument,
        target: StudioTarget,
    ): StudioLegacyView? {
        val appearance = StudioTargets.current(document, target)?.appearance ?: return null
        val records = document.legacyFields(appearance)
        return StudioLegacyView(
            AyuSettingsView(
                LegacyValues(LegacyStore.SETTINGS, records),
                appearance,
                document.shared.systemAccentPolicy,
            ),
            SyntaxStateView(LegacyValues(LegacyStore.SYNTAX, records), appearance),
            mappings(document),
        )
    }

    fun mappings(document: StudioDocument): AccentMappingsView =
        AccentMappingsView(LegacyValues(LegacyStore.MAPPINGS, document.shared.mappings.records))
}

internal fun StudioDocument.legacyFields(appearance: AppearanceSnapshot): List<StudioField> =
    StudioAppearanceFields.fields(appearance) +
        listOf(
            shared.plugins,
            shared.workspace,
            shared.system,
            shared.mappings,
            auxiliary.ui,
            auxiliary.resources,
            auxiliary.legacyMarkers,
            runtime.legacy,
        ).flatMap { it.records }

/** Typed reads reuse the canonical legacy field catalog; no defaults or normalization occur here. */
internal class LegacyValues(
    source: LegacyStore,
    records: List<StudioField>,
) {
    private val values: Map<String, RawValue>

    init {
        val fields = records.filter { it.key.source == source }
        values = fields.associate { it.key.name to it.value }
        val expected =
            StudioFieldCatalog.fields
                .filter { it.source == source }
                .associate { it.name to it.type }
        require(values.size == fields.size && values.keys == expected.keys) {
            "Incomplete or duplicate legacy read fields"
        }
        require(expected.all { (name, type) -> values.getValue(name).matchesLegacyType(type) }) {
            "Invalid legacy read field values"
        }
    }

    fun text(name: String): String? =
        when (val value = values.getValue(name)) {
            RawValue.Null -> null
            else -> requireNotNull(value as? RawValue.Text).value
        }

    fun boolean(name: String): Boolean = requireNotNull(values.getValue(name) as? RawValue.BooleanValue).value

    fun integer(name: String): Int = requireNotNull(values.getValue(name) as? RawValue.Integer).value

    fun long(name: String): Long = requireNotNull(values.getValue(name) as? RawValue.LongValue).value

    fun float(name: String): Float = Float.fromBits(requireNotNull(values.getValue(name) as? RawValue.FloatBits).bits)

    fun stringMap(name: String): Map<String, String> {
        val entries = requireNotNull(values.getValue(name) as? RawValue.OrderedMap).entries
        return Collections.unmodifiableMap(
            entries.associate { (key, value) -> key to requireNotNull(value as? RawValue.Text).value },
        )
    }

    fun stringSet(name: String): Set<String> =
        Collections.unmodifiableSet(LinkedHashSet(requireNotNull(values.getValue(name) as? RawValue.OrderedSet).values))
}
