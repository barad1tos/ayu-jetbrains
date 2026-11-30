package dev.ayuislands.studio.session

import dev.ayuislands.accent.AccentHex
import dev.ayuislands.accent.AyuVariant
import dev.ayuislands.rotation.RotationAcceptanceOrigin
import dev.ayuislands.studio.model.AppearanceSnapshot
import dev.ayuislands.studio.model.DraftRecord
import dev.ayuislands.studio.model.FieldAddress
import dev.ayuislands.studio.model.FieldValue
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioField
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.SystemAccentPolicy

/** Projects manual palette choices and edits only the selected variant in the draft. */
internal object StudioAccentEditing {
    fun stored(
        appearance: AppearanceSnapshot,
        variant: AyuVariant,
    ): String? = (field(appearance, variant).value as? RawValue.Text)?.value

    fun sample(
        appearance: AppearanceSnapshot,
        variant: AyuVariant,
    ): AccentHex = AccentHex.of(stored(appearance, variant)) ?: AccentHex.unsafeOf(variant.defaultAccent)

    fun choose(
        draft: DraftRecord,
        variant: AyuVariant,
        color: AccentHex,
        retained: AccentHex? = null,
    ): DraftRecord {
        val initial = field(draft.tracking.initial, variant)
        val address = FieldAddress(initial.key)
        val chosen =
            if (matches(stored(draft.appearance, variant), color)) {
                draft
            } else {
                val originalColor = (initial.value as? RawValue.Text)?.value
                val replacement = if (matches(originalColor, color)) initial.value else RawValue.Text(color.value)
                StudioDraftPolicy.edit(
                    draft,
                    address,
                    FieldValue.Present(replacement),
                    RotationAcceptanceOrigin.LOCAL_APPEARANCE_EDIT,
                )
            }
        return reapplyWhenRetained(chosen, address, color, retained)
    }

    fun reset(
        draft: DraftRecord,
        variant: AyuVariant,
        policy: SystemAccentPolicy,
        retained: AccentHex?,
    ): DraftRecord {
        val accent = field(draft.appearance, variant)
        val address = FieldAddress(accent.key)
        val initial = field(draft.tracking.initial, variant).value
        val resetValue = if (initial == RawValue.Null) RawValue.Null else RawValue.Text("")
        val cleared =
            if (accent.value == resetValue || accent.value == RawValue.Null) {
                draft
            } else {
                StudioDraftPolicy.edit(
                    draft,
                    address,
                    FieldValue.Present(resetValue),
                    RotationAcceptanceOrigin.LOCAL_APPEARANCE_EDIT,
                )
            }
        val reset =
            if (StudioAccentPolicy.profileFollowsSystem(cleared.appearance)) {
                StudioAccentPolicy.editProfileFollow(cleared, false)
            } else {
                cleared
            }
        val held = retained?.takeUnless { StudioAccentPolicy.followsSystem(reset.appearance, policy) }
        return reapplyWhenRetained(reset, address, sample(reset.appearance, variant), held)
    }

    fun reapplies(
        appearance: AppearanceSnapshot,
        variant: AyuVariant,
        addresses: List<FieldAddress>,
    ): Boolean = FieldAddress(field(appearance, variant).key) in addresses

    private fun reapplyWhenRetained(
        draft: DraftRecord,
        address: FieldAddress,
        color: AccentHex,
        retained: AccentHex?,
    ): DraftRecord {
        val tracking = draft.tracking
        if (retained == null || retained == color || address in tracking.touched) return draft
        val reapply = if (address in tracking.reapply) tracking.reapply else StudioList(tracking.reapply + address)
        return draft.copy(
            tracking = tracking.copy(touched = StudioList(tracking.touched + address), reapply = reapply),
        )
    }

    private fun matches(
        stored: String?,
        color: AccentHex,
    ): Boolean = AccentHex.of(stored)?.value.equals(color.value, ignoreCase = true)

    private fun field(
        appearance: AppearanceSnapshot,
        variant: AyuVariant,
    ): StudioField {
        val name =
            when (variant) {
                AyuVariant.MIRAGE -> "mirageAccent"
                AyuVariant.DARK -> "darkAccent"
                AyuVariant.LIGHT -> "lightAccent"
            }
        return appearance.accent.records.single { it.key.name == name }
    }
}
