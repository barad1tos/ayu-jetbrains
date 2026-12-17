package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentElementId
import dev.ayuislands.accent.resolveTabUnderlineHeight
import dev.ayuislands.glow.GlowTabMode
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioList
import java.util.Collections

internal data class StudioElementSettings(
    val toggles: Map<AccentElementId, Boolean>,
    val tabMode: GlowTabMode,
    val underlineHeight: Int,
    val syncGlowWidth: Boolean,
    val bracketScope: Boolean,
)

/** Projects and edits the saved preferences without applying capability masks to stored values. */
internal object StudioElementEditing {
    private const val TAB_MODE = "glowTabMode"
    private const val UNDERLINE_HEIGHT = "tabUnderlineHeight"
    private const val GLOW_SYNC = "tabUnderlineGlowSync"
    private const val BRACKET_SCOPE = "bracketScopeEnabled"
    private val toggleFields =
        mapOf(
            AccentElementId.INLAY_HINTS to "inlayHints",
            AccentElementId.CARET_ROW to "caretRow",
            AccentElementId.PROGRESS_BAR to "progressBar",
            AccentElementId.SCROLLBAR to "scrollbar",
            AccentElementId.LINKS to "links",
            AccentElementId.BRACKET_MATCH to "bracketMatch",
            AccentElementId.SEARCH_RESULTS to "searchResults",
            AccentElementId.MATCHING_TAG to "matchingTag",
        )
    private val fields = toggleFields.values.toSet() + setOf(TAB_MODE, UNDERLINE_HEIGHT, GLOW_SYNC, BRACKET_SCOPE)

    val elements = StudioList(toggleFields.keys)

    fun toggles(appearance: AppearanceSnapshot): Map<AccentElementId, Boolean> =
        Collections.unmodifiableMap(toggleFields.mapValues { (_, name) -> flag(appearance, name) })

    fun settings(appearance: AppearanceSnapshot): StudioElementSettings =
        StudioElementSettings(
            toggles(appearance),
            tabMode(appearance),
            manualHeight(appearance),
            flag(appearance, GLOW_SYNC),
            flag(appearance, BRACKET_SCOPE),
        )

    fun resolveUnderlineHeight(appearance: AppearanceSnapshot): Int =
        resolveTabUnderlineHeight(tabMode(appearance), manualHeight(appearance), flag(appearance, GLOW_SYNC)) {
            val glow = StudioGlowProjection.settings(appearance)
            if (glow.enabled) glow.width.getValue(glow.style) else null
        }

    fun hasEdits(draft: DraftRecord): Boolean = draft.tracking.touched.any { it.field.name in fields }

    fun select(
        draft: DraftRecord,
        element: AccentElementId,
        enabled: Boolean,
    ): DraftRecord = edit(draft, toggleFields.getValue(element), RawValue.BooleanValue(enabled))

    fun selectTabMode(
        draft: DraftRecord,
        mode: GlowTabMode,
    ): DraftRecord = edit(draft, TAB_MODE, RawValue.Text(mode.name))

    fun setUnderlineHeight(
        draft: DraftRecord,
        height: Int,
    ): DraftRecord = edit(draft, UNDERLINE_HEIGHT, RawValue.Integer(height))

    fun syncGlowWidth(
        draft: DraftRecord,
        enabled: Boolean,
    ): DraftRecord = edit(draft, GLOW_SYNC, RawValue.BooleanValue(enabled))

    fun showBracketScope(
        draft: DraftRecord,
        enabled: Boolean,
    ): DraftRecord = edit(draft, BRACKET_SCOPE, RawValue.BooleanValue(enabled))

    private fun edit(
        draft: DraftRecord,
        name: String,
        value: RawValue,
    ): DraftRecord {
        val saved = field(draft.appearance, name)
        if (saved.value == value) return draft
        return StudioDraftPolicy.edit(draft, FieldAddress(saved.key), FieldValue.Present(value))
    }

    private fun flag(
        appearance: AppearanceSnapshot,
        name: String,
    ): Boolean = (field(appearance, name).value as RawValue.BooleanValue).value

    private fun tabMode(appearance: AppearanceSnapshot): GlowTabMode =
        GlowTabMode.fromName((field(appearance, TAB_MODE).value as? RawValue.Text)?.value.orEmpty())

    private fun manualHeight(appearance: AppearanceSnapshot): Int =
        (field(appearance, UNDERLINE_HEIGHT).value as RawValue.Integer).value

    private fun field(
        appearance: AppearanceSnapshot,
        name: String,
    ): StudioField = appearance.accent.records.single { it.key.name == name }
}
