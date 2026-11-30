package dev.ayuislands.studio.session

import dev.ayuislands.font.FontData
import dev.ayuislands.font.FontFamily
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.persistence.NativeValue

/** Exact font attempt values, including raw sizes that the managed Font codec normalizes. */
internal object StudioFontValueCodec {
    private val version = RawValue.Integer(1)
    private val snapshotFields =
        setOf("version", "effective", "families", "template", "spacing", "ligatures", "regular", "bold")

    fun encode(data: FontData): NativeValue.Present =
        NativeValue.Present(
            StudioNativeEvidence.record(
                "version" to version,
                "effective" to ordered(data.effectiveFamilies.map(RawValue::Text)),
                "families" to ordered(data.families.map(::encodeFamily)),
                "template" to bits(data.templateSize),
                "spacing" to bits(data.lineSpacing),
                "ligatures" to RawValue.BooleanValue(data.ligatures),
                "regular" to nullableText(data.regularSubFamily),
                "bold" to nullableText(data.boldSubFamily),
            ),
        )

    fun decode(value: NativeValue): FontData {
        val payload = requireNotNull(value as? NativeValue.Present) { "Missing Font field snapshot" }
        val record = StudioNativeEvidence.fields(payload.value)
        require(record.keys == snapshotFields && record["version"] == version) { "Unsupported Font field snapshot" }
        return FontData(
            effectiveFamilies = list(record.getValue("effective")).map(::text),
            families = list(record.getValue("families")).map(::decodeFamily),
            templateSize = number(record.getValue("template")),
            lineSpacing = number(record.getValue("spacing")),
            ligatures = requireNotNull(record["ligatures"] as? RawValue.BooleanValue).value,
            regularSubFamily = optionalText(record.getValue("regular")),
            boldSubFamily = optionalText(record.getValue("bold")),
        )
    }

    private fun encodeFamily(family: FontFamily): RawValue =
        StudioNativeEvidence.record(
            "name" to RawValue.Text(family.name),
            "size" to (family.size?.let(::bits) ?: RawValue.Null),
        )

    private fun decodeFamily(value: RawValue): FontFamily {
        val fields = StudioNativeEvidence.fields(value)
        require(fields.keys == setOf("name", "size"))
        val size = fields.getValue("size")
        return FontFamily(text(fields.getValue("name")), if (size == RawValue.Null) null else number(size))
    }

    private fun ordered(values: List<RawValue>) = RawValue.OrderedList(StudioList(values))

    private fun bits(value: Float) = RawValue.FloatBits(value.toRawBits())

    private fun list(value: RawValue): StudioList<RawValue> = requireNotNull(value as? RawValue.OrderedList).values

    private fun number(value: RawValue): Float = Float.fromBits(requireNotNull(value as? RawValue.FloatBits).bits)

    private fun text(value: RawValue): String = requireNotNull(value as? RawValue.Text).value

    private fun optionalText(value: RawValue): String? = if (value == RawValue.Null) null else text(value)

    private fun nullableText(value: String?): RawValue = value?.let(RawValue::Text) ?: RawValue.Null
}
