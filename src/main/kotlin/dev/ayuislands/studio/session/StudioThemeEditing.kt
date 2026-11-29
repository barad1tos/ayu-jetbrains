package dev.ayuislands.studio.session

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.toolbar.VariantThemeNameResolver
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.SharedIntent
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioFields
import dev.ayuislands.studio.model.StudioList

internal enum class StudioNightTheme(
    val variant: AyuVariant,
    val label: String,
) {
    MIRAGE(AyuVariant.MIRAGE, "Mirage"),
    DARK(AyuVariant.DARK, "Dark"),
}

internal sealed interface StudioThemeEdit {
    data class SyncEditorScheme(
        val selected: Boolean,
    ) : StudioThemeEdit

    data class FollowAppearance(
        val selected: Boolean,
    ) : StudioThemeEdit

    data class NightTheme(
        val theme: StudioNightTheme,
    ) : StudioThemeEdit
}

internal data class StudioThemeSettings(
    val syncEditorScheme: Boolean,
    val followAppearance: Boolean,
    val nightTheme: StudioNightTheme,
)

/** The accepted System fields remain the base for every draft edit. */
internal object StudioThemeEditing {
    fun project(
        accepted: StudioFields,
        pending: StudioList<SharedIntent>,
    ): StudioThemeSettings {
        val changed = pending.filterIsInstance<SharedIntent.Field>().associate { it.after.key to it.after.value }

        fun value(name: String): RawValue {
            val field = accepted.field(name)
            return changed[field.key] ?: field.value
        }

        return StudioThemeSettings(
            syncEditorScheme = (value(SYNC_SCHEME) as RawValue.BooleanValue).value,
            followAppearance = (value(FOLLOW_APPEARANCE) as RawValue.BooleanValue).value,
            nightTheme = nightTheme(value(NIGHT_THEME)),
        )
    }

    fun edit(
        accepted: StudioFields,
        pending: StudioList<SharedIntent>,
        edit: StudioThemeEdit,
    ): StudioList<SharedIntent> {
        val (name, value) =
            when (edit) {
                is StudioThemeEdit.SyncEditorScheme -> SYNC_SCHEME to RawValue.BooleanValue(edit.selected)
                is StudioThemeEdit.FollowAppearance -> FOLLOW_APPEARANCE to RawValue.BooleanValue(edit.selected)
                is StudioThemeEdit.NightTheme ->
                    NIGHT_THEME to rememberNightTheme(accepted.field(NIGHT_THEME).value, edit.theme)
            }
        val before = accepted.field(name)
        val other = pending.filterNot { it is SharedIntent.Field && it.before.key == before.key }
        if (value == before.value) return StudioList(other)
        val after = StudioFieldEdits.edit(before, FieldPart.Value, FieldValue.Present(value))
        return StudioList(other + SharedIntent.Field(before, after))
    }

    private fun nightTheme(value: RawValue): StudioNightTheme =
        if ((value as? RawValue.Text)?.value.orEmpty().contains(StudioNightTheme.DARK.label)) {
            StudioNightTheme.DARK
        } else {
            StudioNightTheme.MIRAGE
        }

    private fun rememberNightTheme(
        before: RawValue,
        theme: StudioNightTheme,
    ): RawValue {
        if (theme == nightTheme(before)) return before
        val name = (before as? RawValue.Text)?.value.orEmpty()
        return RawValue.Text(VariantThemeNameResolver.resolveThemeName(theme.variant, name.contains("(Islands UI)")))
    }

    private fun StudioFields.field(name: String): StudioField = records.single { it.key.name == name }

    private const val SYNC_SCHEME = "syncEditorScheme"
    private const val FOLLOW_APPEARANCE = "followSystemAppearance"
    private const val NIGHT_THEME = "lastDarkAppearanceTheme"
}
