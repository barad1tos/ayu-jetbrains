package dev.ayuislands.studio.session

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.indent.IndentPalette
import dev.ayuislands.indent.IrPalette
import dev.ayuislands.integration.IntegrationOwnership
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioPluginsToggle
import dev.ayuislands.studio.model.StudioRuntimeState

/** Computes the native palette from the selected settings without reading IDE state. */
internal fun StudioPluginsSettings.indentRainbowPalette(
    accentHex: String,
    variant: AyuVariant?,
): IrPalette? {
    if (!isEnabled(StudioPluginsToggle.INDENT_RAINBOW_INTEGRATION)) return null
    val palette =
        if (variant == null) {
            if (!isEnabled(StudioPluginsToggle.EXTERNAL_ENHANCEMENTS)) return null
            if (!isEnabled(StudioPluginsToggle.EXTERNAL_INDENT_RAINBOW)) return null
            IndentPalette.forExternalAccent(accentHex)
        } else {
            IndentPalette.forAccent(accentHex, variant)
        }
    return palette.customPalette(indentPreset, indentAlpha, isEnabled(StudioPluginsToggle.INDENT_ERRORS))
}

/** Ownership is separate from editable Plugins preferences and is published on accepted Apply. */
internal data class StudioIndentRainbowOwnership(
    val migrated: Boolean,
    val ownership: IntegrationOwnership,
    val base: IrPalette?,
    val applied: IrPalette?,
) {
    fun plan(
        current: IrPalette,
        requested: IrPalette?,
        explicitEnable: Boolean,
    ): StudioIndentRainbowPlan? {
        check(ownership != IntegrationOwnership.RECOVERY_PENDING) {
            "The existing Indent Rainbow palette needs recovery"
        }
        if (ownership == IntegrationOwnership.OWNED && applied != current) {
            return StudioIndentRainbowPlan(null, copy(migrated = true, ownership = IntegrationOwnership.SUSPENDED))
        }
        if (requested == null) {
            if (ownership != IntegrationOwnership.OWNED) return null
            val original = checkNotNull(base) { "The owned Indent Rainbow palette has no recorded baseline" }
            val cleared = StudioIndentRainbowOwnership(true, IntegrationOwnership.UNOWNED, null, null)
            return StudioIndentRainbowPlan(original, cleared)
        }
        if (!explicitEnable) {
            if (ownership == IntegrationOwnership.SUSPENDED) return null
            if (!migrated && ownership == IntegrationOwnership.UNOWNED) {
                return StudioIndentRainbowPlan(null, copy(migrated = true, ownership = IntegrationOwnership.SUSPENDED))
            }
        }
        val original = if (ownership == IntegrationOwnership.OWNED) checkNotNull(base) else current
        val updated = StudioIndentRainbowOwnership(true, IntegrationOwnership.OWNED, original, requested)
        return StudioIndentRainbowPlan(requested, updated)
    }

    fun publish(runtime: StudioRuntimeState): StudioRuntimeState {
        val updates =
            mapOf(
                "isIrOwnershipMigrated" to RawValue.BooleanValue(migrated),
                "irOwnership" to RawValue.Text(ownership.name),
                "irBaseType" to text(base?.type),
                "irBasePalette" to text(base?.palette),
                "irBaseColorCount" to RawValue.Integer(base?.colorCount ?: 0),
                "irAppliedType" to text(applied?.type),
                "irAppliedPalette" to text(applied?.palette),
                "irAppliedColorCount" to RawValue.Integer(applied?.colorCount ?: 0),
            ).mapKeys { fieldKey(it.key) }
        val records =
            runtime.legacy.records.map { field ->
                val value = updates[field.key] ?: return@map field
                if (value == field.value) field else field.copy(value = value)
            }
        return runtime.copy(legacy = runtime.legacy.copy(records = StudioList(records)))
    }

    companion object {
        fun read(runtime: StudioRuntimeState): StudioIndentRainbowOwnership {
            val values = runtime.legacy.records.associate { it.key to it.value }
            return StudioIndentRainbowOwnership(
                migrated = (values.getValue(fieldKey("isIrOwnershipMigrated")) as RawValue.BooleanValue).value,
                ownership = IntegrationOwnership.fromName(values.readText("irOwnership")),
                base = palette(values, "irBase"),
                applied = palette(values, "irApplied"),
            )
        }

        private fun palette(
            values: Map<LegacyFieldKey, RawValue>,
            prefix: String,
        ): IrPalette? {
            val type = values.readText("${prefix}Type") ?: return null
            val palette = values.readText("${prefix}Palette")
            val count = values.getValue(fieldKey("${prefix}ColorCount")) as RawValue.Integer
            return IrPalette(type, palette, count.value)
        }

        private fun Map<LegacyFieldKey, RawValue>.readText(name: String): String? =
            (getValue(fieldKey(name)) as? RawValue.Text)?.value

        private fun fieldKey(name: String): LegacyFieldKey = LegacyFieldKey(LegacyStore.SETTINGS, name)

        private fun text(value: String?): RawValue = value?.let(RawValue::Text) ?: RawValue.Null
    }
}

internal data class StudioIndentRainbowPlan(
    val palette: IrPalette?,
    val ownership: StudioIndentRainbowOwnership,
)
