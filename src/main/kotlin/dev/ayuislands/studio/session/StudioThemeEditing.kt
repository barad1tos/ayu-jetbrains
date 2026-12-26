package dev.ayuislands.studio.session

import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.accent.toolbar.VariantThemeNameResolver
import dev.ayuislands.studio.fields.StudioFieldEdits
import dev.ayuislands.studio.model.FieldPart
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.LegacyStore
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

    data class ProjectIconAccent(
        val enabled: Boolean,
    ) : StudioThemeEdit

    data class QuickSwitcherWidget(
        val visible: Boolean,
    ) : StudioThemeEdit
}

internal data class StudioThemeSettings(
    val syncEditorScheme: Boolean,
    val followAppearance: Boolean,
    val nightTheme: StudioNightTheme,
    val projectIconAccent: Boolean,
    val quickSwitcherVisible: Boolean,
)

/** The accepted System fields remain the base for every draft edit. */
internal object StudioThemeEditing {
    fun project(
        accepted: StudioFields,
        pending: StudioList<SharedIntent>,
    ): StudioThemeSettings {
        val changed = pending.filterIsInstance<SharedIntent.Field>().associate { it.after.key to it.after.value }

        fun value(name: String): RawValue = with(accepted.field(name)) { changed[key] ?: value }

        return StudioThemeSettings(
            syncEditorScheme = (value(SYNC_SCHEME) as RawValue.BooleanValue).value,
            followAppearance = (value(FOLLOW_APPEARANCE) as RawValue.BooleanValue).value,
            nightTheme = nightTheme(value(NIGHT_THEME)),
            projectIconAccent = (value(PROJECT_ICON_ACCENT) as RawValue.BooleanValue).value,
            quickSwitcherVisible = (value(QUICK_SWITCHER) as RawValue.BooleanValue).value,
        )
    }

    fun edit(
        accepted: StudioFields,
        pending: StudioList<SharedIntent>,
        edit: StudioThemeEdit,
    ): StudioList<SharedIntent> {
        fun update(
            name: String,
            value: RawValue,
        ): StudioList<SharedIntent> {
            val before = accepted.field(name)
            val other = pending.filterNot { it is SharedIntent.Field && it.before.key == before.key }
            if (value == before.value) return StudioList(other)
            val after = StudioFieldEdits.edit(before, FieldPart.Value, FieldValue.Present(value))
            return StudioList(other + SharedIntent.Field(before, after))
        }

        return when (edit) {
            is StudioThemeEdit.SyncEditorScheme -> update(SYNC_SCHEME, RawValue.BooleanValue(edit.selected))
            is StudioThemeEdit.FollowAppearance -> update(FOLLOW_APPEARANCE, RawValue.BooleanValue(edit.selected))
            is StudioThemeEdit.NightTheme ->
                update(NIGHT_THEME, rememberNightTheme(accepted.field(NIGHT_THEME).value, edit.theme))
            is StudioThemeEdit.ProjectIconAccent -> update(PROJECT_ICON_ACCENT, RawValue.BooleanValue(edit.enabled))
            is StudioThemeEdit.QuickSwitcherWidget -> update(QUICK_SWITCHER, RawValue.BooleanValue(edit.visible))
        }
    }

    fun enablesProjectIcon(intent: SharedIntent.Field): Boolean =
        intent.after.key.source == LegacyStore.SETTINGS &&
            intent.after.key.name == PROJECT_ICON_ACCENT &&
            intent.after.value == RawValue.BooleanValue(true)

    fun rememberSelection(
        accepted: StudioFields,
        themeName: String,
    ): SharedIntent.Field? {
        val name = appearanceField(themeName) ?: return null
        val before = accepted.field(name)
        val value = FieldValue.Present(RawValue.Text(themeName))
        return SharedIntent.Field(before, StudioFieldEdits.edit(before, FieldPart.Value, value))
    }

    /** Keep one observation per appearance. The last name also identifies the live IDE theme. */
    fun observeNativeSelection(
        previous: StudioList<String>,
        themeName: String?,
    ): StudioList<String> {
        if (themeName == null) return previous
        val field = appearanceField(themeName)
        return StudioList(previous.filterNot { appearanceField(it) == field } + themeName)
    }

    fun rememberNativeSelections(
        accepted: StudioFields,
        themes: StudioList<String>,
    ): StudioFields {
        if (themes.isEmpty() || !followsAppearance(accepted)) return accepted
        val changes =
            themes
                .mapNotNull { rememberSelection(accepted, it) }
                .filter { with(it) { before.value != after.value } }
                .associate { it.after.key to it.after }
        if (changes.isEmpty()) return accepted
        val records = accepted.records.map { changes[it.key] ?: it }
        return accepted.copy(records = StudioList(records))
    }

    private fun appearanceField(themeName: String): String? =
        when (AyuVariant.fromThemeName(themeName)) {
            AyuVariant.MIRAGE, AyuVariant.DARK -> NIGHT_THEME
            AyuVariant.LIGHT -> "lastLightAppearanceTheme"
            null -> null
        }

    fun followsAppearance(accepted: StudioFields): Boolean =
        accepted.field(FOLLOW_APPEARANCE).value == RawValue.BooleanValue(true)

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
    private const val PROJECT_ICON_ACCENT = "projectIconAccentEnabled"
    private const val QUICK_SWITCHER = "quickSwitcherWidgetEnabled"
}
