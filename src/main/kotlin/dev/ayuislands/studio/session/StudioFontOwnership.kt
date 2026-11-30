package dev.ayuislands.studio.session

import dev.ayuislands.font.FontOwnershipRecord
import dev.ayuislands.font.FontSchemeIdentity
import dev.ayuislands.font.FontSurface
import dev.ayuislands.studio.model.LegacyFieldKey
import dev.ayuislands.studio.model.LegacyStore
import dev.ayuislands.studio.model.RawValue
import dev.ayuislands.studio.model.StudioList
import dev.ayuislands.studio.model.StudioRuntimeState
import java.util.UUID

internal data class StudioFontOwner(
    val scheme: UUID,
    val surface: FontSurface,
) {
    val key get() = FontSchemeIdentity.key(scheme.toString(), surface)
}

/** Updates only selected Font records in an immutable, migrated runtime snapshot. */
internal class StudioFontOwnership(
    private val runtime: StudioRuntimeState,
) {
    private val snapshots = runtime.legacy.records.single { it.key == RECORDS_KEY }
    private val schema = runtime.legacy.records.single { it.key == VERSION_KEY }
    private val entries = (snapshots.value as RawValue.OrderedMap).entries.associateBy(RawValue.Entry::key)
    private val version = (schema.value as RawValue.Integer).value

    operator fun contains(owner: StudioFontOwner): Boolean = owner.key in entries

    fun read(owner: StudioFontOwner): FontOwnershipRecord? {
        if (version !in 0..VERSION) return null
        val entry = entries[owner.key] ?: return null
        val raw = (entry.value as RawValue.Text).value
        return StudioFontOwnershipCodec.decode(raw)
    }

    /** Existing records retain their position and unchanged bodies, including unmapped legacy data. */
    fun replace(updates: Map<StudioFontOwner, FontOwnershipRecord?>): StudioRuntimeState {
        if (updates.isEmpty()) return runtime
        check(version in 0..VERSION) { "Unsupported managed Font version" }
        val edited = entries.toMutableMap()
        for ((owner, target) in updates) {
            val key = owner.key
            val existing = read(owner)
            check(existing != null || key !in entries) { "Unreadable managed Font record must be preserved" }
            if (target == null) {
                edited.remove(key)
            } else if (existing == null || !StudioFontOwnershipCodec.matches(existing, target)) {
                edited[key] = RawValue.Entry(key, RawValue.Text(StudioFontOwnershipCodec.encode(target)))
            }
        }
        if (edited == entries) return runtime
        val records =
            runtime.legacy.records.map { field ->
                when (field.key) {
                    VERSION_KEY -> field.copy(value = RawValue.Integer(VERSION))
                    RECORDS_KEY -> field.copy(value = RawValue.OrderedMap(StudioList(edited.values.toList())))
                    else -> field
                }
            }
        return runtime.copy(legacy = runtime.legacy.copy(records = StudioList(records)))
    }

    private companion object {
        const val VERSION = 3
        val VERSION_KEY = LegacyFieldKey(LegacyStore.SETTINGS, "fontOwnershipVersion")
        val RECORDS_KEY = LegacyFieldKey(LegacyStore.SETTINGS, "fontOwnershipSnapshots")
    }
}
